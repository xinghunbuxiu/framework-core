package io.framework.core.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.node.NodeManifest;
import io.framework.core.gate.GateRegistry;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Explicit, post-registration migration of staged V13 role permissions.
 * This service is intentionally not an ApplicationRunner: Gate must already
 * contain the authoritative Node Manifest registrations before resolution.
 */
@Service
public class AuthRolePermissionMigrationService {
    private final DSLContext dsl;
    private final ObjectMapper objectMapper;
    private final GateRegistry gate;
    private final NodeRelationService relations;
    private final TransactionTemplate transactions;
    private final Clock clock;

    public AuthRolePermissionMigrationService(
        DSLContext dsl, ObjectMapper objectMapper, GateRegistry gate,
        NodeRelationService relations, PlatformTransactionManager transactionManager, Clock clock
    ) {
        this.dsl = dsl;
        this.objectMapper = objectMapper;
        this.gate = gate;
        this.relations = relations;
        this.transactions = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    public MigrationResult migratePending(int limit) {
        if (limit < 1) throw new IllegalArgumentException("Migration batch limit must be positive");
        List<LegacyPermission> pending = dsl.fetch("""
            SELECT legacy_id,legacy_record
            FROM fw_auth_legacy_authorization_migration
            WHERE record_type='ROLE_PERMISSION' AND migration_status='PENDING'
            ORDER BY captured_at,legacy_id
            LIMIT ?
            """, limit).stream().map(row -> new LegacyPermission(
                row.get("legacy_id", UUID.class),
                readRecord(row.get("legacy_record", String.class))
            )).toList();

        int converted = 0;
        int rejected = 0;
        int waiting = 0;
        for (LegacyPermission legacy : pending) {
            Outcome outcome = migrateOne(legacy);
            switch (outcome) {
                case CONVERTED -> converted++;
                case REJECTED -> rejected++;
                case WAITING -> waiting++;
            }
        }
        return new MigrationResult(pending.size(), converted, waiting, rejected);
    }

    private Outcome migrateOne(LegacyPermission legacy) {
        JsonNode record = legacy.record();
        String actionId = text(record, "action");
        if (actionId == null) {
            reject(legacy.id(), "Legacy permission has no action identifier");
            return Outcome.REJECTED;
        }
        GateRegistry.RegisteredEntry entry = gate.find(actionId);
        if (entry == null) {
            defer(legacy.id(), "Action is not currently registered in Gate: " + actionId);
            return Outcome.WAITING;
        }
        if (entry.declaration().humanAuthentication() != NodeManifest.Requirement.REQUIRED
            || entry.declaration().authorization() != NodeManifest.Requirement.REQUIRED) {
            reject(legacy.id(),
                "Registered action does not require both HUMAN authentication and Framework authorization");
            return Outcome.REJECTED;
        }

        try {
            Boolean committed = transactions.execute(status -> {
                Record statusRow = dsl.fetchOne("""
                    SELECT migration_status
                    FROM fw_auth_legacy_authorization_migration
                    WHERE record_type='ROLE_PERMISSION' AND legacy_id=?
                    FOR UPDATE
                    """, legacy.id());
                String migrationStatus = statusRow == null
                    ? null : statusRow.get("migration_status", String.class);
                if (!"PENDING".equals(migrationStatus))
                    throw new MigrationDeferredException("Legacy permission is no longer pending");
                GateRegistry.RegisteredEntry current = gate.find(actionId);
                if (current == null || !current.nodeId().equals(entry.nodeId())
                    || !current.declaration().equals(entry.declaration())) {
                    throw new MigrationDeferredException("Gate registration changed during migration");
                }
                NodeRelationDtos.RelationView relation = relations.importLegacyRoleActionGrant(
                    legacy.id(),
                    uuid(record, "role_node_id"),
                    current.nodeId(),
                    actionId,
                    uuid(record, "granted_by_human_identity_node_id"),
                    requiredText(record, "status"),
                    positiveLong(record, "revision"),
                    timestamp(record, "valid_from"),
                    optionalTimestamp(record, "valid_until"),
                    timestamp(record, "created_at"),
                    timestamp(record, "updated_at"),
                    OffsetDateTime.now(clock)
                );
                if (!relation.id().equals(legacy.id()))
                    throw new IllegalStateException("Imported relation ID differs from legacy permission ID");
                int changed = dsl.execute("""
                    UPDATE fw_auth_legacy_authorization_migration
                    SET migration_status='CONVERTED',converted_relation_id=?,last_error=NULL,
                        updated_at=CURRENT_TIMESTAMP
                    WHERE record_type='ROLE_PERMISSION' AND legacy_id=?
                      AND migration_status='PENDING'
                    """, relation.id(), legacy.id());
                if (changed != 1) throw new IllegalStateException("Legacy permission staging state changed");
                return Boolean.TRUE;
            });
            return Boolean.TRUE.equals(committed) ? Outcome.CONVERTED : Outcome.WAITING;
        } catch (MigrationDeferredException exception) {
            defer(legacy.id(), exception.getMessage());
            return Outcome.WAITING;
        } catch (RuntimeException exception) {
            defer(legacy.id(), exception.getMessage() == null
                ? exception.getClass().getSimpleName() : exception.getMessage());
            return Outcome.WAITING;
        }
    }

    private void defer(UUID id, String reason) {
        dsl.execute("""
            UPDATE fw_auth_legacy_authorization_migration
            SET last_error=?,updated_at=CURRENT_TIMESTAMP
            WHERE record_type='ROLE_PERMISSION' AND legacy_id=? AND migration_status='PENDING'
            """, reason, id);
    }

    private void reject(UUID id, String reason) {
        dsl.execute("""
            UPDATE fw_auth_legacy_authorization_migration
            SET migration_status='REJECTED',last_error=?,updated_at=CURRENT_TIMESTAMP
            WHERE record_type='ROLE_PERMISSION' AND legacy_id=? AND migration_status='PENDING'
            """, reason, id);
    }

    private JsonNode readRecord(String json) {
        try {
            return objectMapper.readTree(json);
        } catch (java.io.IOException exception) {
            throw new IllegalStateException("Staged legacy authorization record contains invalid JSON", exception);
        }
    }

    private String text(JsonNode record, String field) {
        JsonNode value = record.get(field);
        return value != null && value.isTextual() && !value.asText().isBlank() ? value.asText() : null;
    }

    private String requiredText(JsonNode record, String field) {
        String value = text(record, field);
        if (value == null) throw new IllegalArgumentException("Legacy field is required: " + field);
        return value;
    }

    private UUID uuid(JsonNode record, String field) {
        return UUID.fromString(requiredText(record, field));
    }

    private long positiveLong(JsonNode record, String field) {
        JsonNode value = record.get(field);
        if (value == null || !value.canConvertToLong() || value.longValue() < 1)
            throw new IllegalArgumentException("Legacy field must be a positive integer: " + field);
        return value.longValue();
    }

    private OffsetDateTime timestamp(JsonNode record, String field) {
        return OffsetDateTime.parse(requiredText(record, field));
    }

    private OffsetDateTime optionalTimestamp(JsonNode record, String field) {
        String value = text(record, field);
        return value == null ? null : OffsetDateTime.parse(value);
    }

    private enum Outcome { CONVERTED, WAITING, REJECTED }

    private record LegacyPermission(UUID id, JsonNode record) {}

    private static final class MigrationDeferredException extends RuntimeException {
        private MigrationDeferredException(String message) { super(message); }
    }

    public record MigrationResult(int examined, int converted, int waiting, int rejected) {}
}
