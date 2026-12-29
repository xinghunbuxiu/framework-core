package io.framework.core.plugin;

import static org.jooq.impl.DSL.currentOffsetDateTime;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.security.PublicKey;
import java.time.OffsetDateTime;
import java.util.List;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** 发布者 Ed25519 受信公钥目录（ADR-0090）。仅存公钥材料。 */
@Service
public class PluginPublisherKeyService {
    public static final String STATUS_ACTIVE = "ACTIVE";
    public static final String STATUS_REVOKED = "REVOKED";

    private static final org.jooq.Table<?> TABLE = table(name("fw_plugin_publisher_key"));
    private static final org.jooq.Field<String> KEY_ID = field(name("key_id"), String.class);
    private static final org.jooq.Field<String> DISPLAY_NAME =
            field(name("display_name"), String.class);
    private static final org.jooq.Field<String> PUBLIC_KEY =
            field(name("public_key_ed25519"), String.class);
    private static final org.jooq.Field<String> STATUS = field(name("status"), String.class);
    private static final org.jooq.Field<Long> REVISION = field(name("revision"), Long.class);
    private static final org.jooq.Field<OffsetDateTime> CREATED_AT =
            field(name("created_at"), OffsetDateTime.class);
    private static final org.jooq.Field<OffsetDateTime> UPDATED_AT =
            field(name("updated_at"), OffsetDateTime.class);
    private static final org.jooq.Field<OffsetDateTime> REVOKED_AT =
            field(name("revoked_at"), OffsetDateTime.class);

    private final DSLContext dsl;

    public PluginPublisherKeyService(DSLContext dsl) {
        this.dsl = dsl;
    }

    public record PublisherKey(
            String keyId,
            String displayName,
            String publicKeyEd25519,
            String status,
            long revision,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt,
            OffsetDateTime revokedAt) {}

    @Transactional
    public PublisherKey register(String keyId, String displayName, String publicKeyEd25519) {
        String id = requireKeyId(keyId);
        String name = requireDisplayName(displayName);
        String material = requireParsablePublicKey(publicKeyEd25519);
        if (dsl.fetchExists(dsl.selectOne().from(TABLE).where(KEY_ID.eq(id))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "publisher key already exists");
        if (dsl.fetchExists(dsl.selectOne().from(TABLE).where(PUBLIC_KEY.eq(material))))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "publisher public key already registered");
        OffsetDateTime now = OffsetDateTime.now();
        dsl.insertInto(TABLE)
                .set(KEY_ID, id)
                .set(DISPLAY_NAME, name)
                .set(PUBLIC_KEY, material)
                .set(STATUS, STATUS_ACTIVE)
                .set(REVISION, 1L)
                .set(CREATED_AT, now)
                .set(UPDATED_AT, now)
                .execute();
        return findRequired(id);
    }

    @Transactional(readOnly = true)
    public List<PublisherKey> list(int limit) {
        if (limit < 1 || limit > 200) throw new IllegalArgumentException("limit must be 1..200");
        return dsl.selectFrom(TABLE)
                .orderBy(CREATED_AT.asc(), KEY_ID.asc())
                .limit(limit)
                .fetch(this::toKey);
    }

    @Transactional
    public PublisherKey revoke(String keyId, long expectedRevision) {
        String id = requireKeyId(keyId);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        int updated =
                dsl.update(TABLE)
                        .set(STATUS, STATUS_REVOKED)
                        .set(REVOKED_AT, currentOffsetDateTime())
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .where(
                                KEY_ID.eq(id)
                                        .and(STATUS.eq(STATUS_ACTIVE))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "publisher key revision conflict");
        return findRequired(id);
    }

    @Transactional(readOnly = true)
    public List<PublicKey> listActivePublicKeys() {
        List<String> materials =
                dsl.select(PUBLIC_KEY)
                        .from(TABLE)
                        .where(STATUS.eq(STATUS_ACTIVE))
                        .fetch(PUBLIC_KEY);
        return PluginReleaseManifestSignature.parsePublicKeys(materials);
    }

    @Transactional(readOnly = true)
    public PublisherKey findRequired(String keyId) {
        String id = requireKeyId(keyId);
        PublisherKey key = dsl.selectFrom(TABLE).where(KEY_ID.eq(id)).fetchOne(this::toKey);
        if (key == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "publisher key not found");
        return key;
    }

    private PublisherKey toKey(Record row) {
        return new PublisherKey(
                row.get(KEY_ID),
                row.get(DISPLAY_NAME),
                row.get(PUBLIC_KEY),
                row.get(STATUS),
                row.get(REVISION),
                row.get(CREATED_AT),
                row.get(UPDATED_AT),
                row.get(REVOKED_AT));
    }

    static String requireParsablePublicKey(String publicKeyEd25519) {
        if (publicKeyEd25519 == null || publicKeyEd25519.isBlank())
            throw new IllegalArgumentException("publicKeyEd25519 is required");
        String material = publicKeyEd25519.trim();
        if (material.length() > 512)
            throw new IllegalArgumentException("publicKeyEd25519 is too long");
        try {
            List<PublicKey> keys =
                    PluginReleaseManifestSignature.parsePublicKeys(List.of(material));
            if (keys.isEmpty()) throw new IllegalArgumentException("publicKeyEd25519 is invalid");
        } catch (PluginScanException ex) {
            throw new IllegalArgumentException(
                    "publicKeyEd25519 is invalid: " + ex.getMessage(), ex);
        }
        return material;
    }

    private static String requireKeyId(String keyId) {
        if (keyId == null || keyId.isBlank() || keyId.length() > 64)
            throw new IllegalArgumentException("keyId is required (max 64)");
        String id = keyId.trim();
        if (!id.matches("^[a-zA-Z0-9][a-zA-Z0-9._-]{0,63}$"))
            throw new IllegalArgumentException("keyId format is invalid");
        return id;
    }

    private static String requireDisplayName(String displayName) {
        if (displayName == null || displayName.isBlank() || displayName.length() > 200)
            throw new IllegalArgumentException("displayName is required (max 200)");
        return displayName.trim();
    }
}
