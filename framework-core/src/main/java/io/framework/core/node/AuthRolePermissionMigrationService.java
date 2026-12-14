package io.framework.core.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.node.NodeManifest;
import io.framework.core.gate.GateRegistry;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.jooq.Record;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static io.framework.core.jooq.Tables.FW_AUTH_LEGACY_AUTHORIZATION_MIGRATION;
import static org.jooq.impl.DSL.currentOffsetDateTime;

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
        List<LegacyPermission> pending = dsl.select(FW_AUTH_LEGACY_AUTHORIZATION_MIGRATION.LEGACY_ID, FW_AUTH_LEGACY_AUTHORIZATION_MIGRATION.LEGACY_RECORD)
            .from(FW_AUTH_LEGACY_AUTHORIZATION_MIGRATION)
            .where(FW_AUTH_LEGACY_AUTHORIZATION_MIGRATION.RECORD_TYPE.eq(NodeCodes.LEGACY_ROLE_PERMISSION)
                .and(FW_AUTH_LEGACY_AUTHORIZATION_MIGRATION.MIGRATION_STATUS.eq(LegacyMigrationStatus.PENDING.code())))
            .orderBy(FW_AUTH_LEGACY_AUTHORIZATION_MIGRATION.CAPTURED_AT, FW_AUTH_LEGACY_AUTHORIZATION_MIGRATION.LEGACY_ID)
            .limit(limit)
            .fetch(row -> new LegacyPermission(
                row.get(FW_AUTH_LEGACY_AUTHORIZATION_MIGRATION.LEGACY_ID),
                readRecord(row.get(FW_AUTH_LEGACY_AUTHORIZATION_MIGRATION.LEGACY_RECORD))
            ));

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
                Record statusRow = dsl.select(FW_AUTH_LEGACY_AUTHORIZATION_MIGRATION.MIGRATION_STATUS)
                    .from(FW_AUTH_LEGACY_AUTHORIZATION_MIGRATION)
                    .where(FW_AUTH_LEGACY_AUTHORIZATION_MIGRATION.RECORD_TYPE.eq(NodeCodes.LEGACY_ROLE_PERMISSION)
                        .and(FW_AUTH_LEGACY_AUTHORIZATION_MIGRATION.LEGACY_ID.eq(legacy.id())))
                    .forUpdate()
                    .fetchOne();
                String migrationStatus = statusRow == null
                    ? null : statusRow.get(FW_AUTH_LEGACY_AUTHORIZATION_MIGRATION.MIGRATION_STATUS);
                if (!LegacyMigrationStatus.PENDING.matches(migrationStatus))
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
                    optionalTimestamp(record, "revoked_at"),
                    timestamp(record, "created_at"),
                    timestamp(record, "updated_at"),
                    OffsetDateTime.now(clock)
                );
                if (!relation.id().equals(legacy.id()))
                    throw new IllegalStateException("Imported relation ID differs from legacy permission ID");
                int changed = dsl.update(FW_AUTH_LEGACY_AUTHORIZATION_MIGRATION)
                    .set(FW_AUTH_LEGACY_AUTHORIZATION_MIGRATION.MIGRATION_STATUS, LegacyMigrationStatus.CONVERTED.code())
                    .set(FW_AUTH_LEGACY_AUTHORIZATION_MIGRATION.CONVERTED_RELATION_ID, relation.id())
                    .setNull(FW_AUTH_LEGACY_AUTHORIZATION_MIGRATION.LAST_ERROR)
                    .set(FW_AUTH_LEGACY_AUTHORIZATION_MIGRATION.UPDATED_AT, currentOffsetDateTime())
                    .where(FW_AUTH_LEGACY_AUTHORIZATION_MIGRATION.RECORD_TYPE.eq(NodeCodes.LEGACY_ROLE_PERMISSION)
                        .and(FW_AUTH_LEGACY_AUTHORIZATION_MIGRATION.LEGACY_ID.eq(legacy.id()))
                        .and(FW_AUTH_LEGACY_AUTHORIZATION_MIGRATION.MIGRATION_STATUS.eq(LegacyMigrationStatus.PENDING.code())))
                    .execute();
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
        dsl.update(FW_AUTH_LEGACY_AUTHORIZATION_MIGRATION)
            .set(FW_AUTH_LEGACY_AUTHORIZATION_MIGRATION.LAST_ERROR, reason)
            .set(FW_AUTH_LEGACY_AUTHORIZATION_MIGRATION.UPDATED_AT, currentOffsetDateTime())
            .where(FW_AUTH_LEGACY_AUTHORIZATION_MIGRATION.RECORD_TYPE.eq(NodeCodes.LEGACY_ROLE_PERMISSION)
                .and(FW_AUTH_LEGACY_AUTHORIZATION_MIGRATION.LEGACY_ID.eq(id))
                .and(FW_AUTH_LEGACY_AUTHORIZATION_MIGRATION.MIGRATION_STATUS.eq(LegacyMigrationStatus.PENDING.code())))
            .execute();
    }

    private void reject(UUID id, String reason) {
        dsl.update(FW_AUTH_LEGACY_AUTHORIZATION_MIGRATION)
            .set(FW_AUTH_LEGACY_AUTHORIZATION_MIGRATION.MIGRATION_STATUS, LegacyMigrationStatus.REJECTED.code())
            .set(FW_AUTH_LEGACY_AUTHORIZATION_MIGRATION.LAST_ERROR, reason)
            .set(FW_AUTH_LEGACY_AUTHORIZATION_MIGRATION.UPDATED_AT, currentOffsetDateTime())
            .where(FW_AUTH_LEGACY_AUTHORIZATION_MIGRATION.RECORD_TYPE.eq(NodeCodes.LEGACY_ROLE_PERMISSION)
                .and(FW_AUTH_LEGACY_AUTHORIZATION_MIGRATION.LEGACY_ID.eq(id))
                .and(FW_AUTH_LEGACY_AUTHORIZATION_MIGRATION.MIGRATION_STATUS.eq(LegacyMigrationStatus.PENDING.code())))
            .execute();
    }

    private JsonNode readRecord(JSONB json) {
        try {
            return objectMapper.readTree(json == null ? "null" : json.data());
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
