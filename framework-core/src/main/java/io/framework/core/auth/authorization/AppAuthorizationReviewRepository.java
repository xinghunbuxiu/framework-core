package io.framework.core.auth.authorization;

import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import static io.framework.core.auth.authorization.AuthorizationAuthTables.REVIEW;
import static io.framework.core.auth.authorization.AuthorizationAuthTables.REVIEW_DECISION;
import static io.framework.core.auth.authorization.AuthorizationAuthTables.REVIEW_DECISION_REASON;
import static io.framework.core.auth.authorization.AuthorizationAuthTables.REVIEW_GRANT_RELATION_ID;
import static io.framework.core.auth.authorization.AuthorizationAuthTables.REVIEW_REQUEST_RELATION_ID;
import static io.framework.core.auth.authorization.AuthorizationAuthTables.REVIEW_REVIEWED_AT;
import static io.framework.core.auth.authorization.AuthorizationAuthTables.REVIEW_REVIEWED_BY_HUMAN_NODE_ID;

@Repository
public class AppAuthorizationReviewRepository {
    private final DSLContext dsl;

    public AppAuthorizationReviewRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public void insert(UUID requestRelationId, String decision, UUID reviewerHumanNodeId,
                       String reason, UUID grantRelationId, OffsetDateTime reviewedAt) {
        try {
            dsl.insertInto(REVIEW)
                .columns(REVIEW_REQUEST_RELATION_ID, REVIEW_DECISION, REVIEW_REVIEWED_BY_HUMAN_NODE_ID,
                    REVIEW_DECISION_REASON, REVIEW_GRANT_RELATION_ID, REVIEW_REVIEWED_AT)
                .values(requestRelationId, decision, reviewerHumanNodeId, reason, grantRelationId, reviewedAt)
                .execute();
        } catch (DuplicateKeyException exception) {
            throw new AppAuthorizationConflictException(
                "App action request has already received a review decision", exception);
        }
    }

    public Optional<Review> find(UUID requestRelationId) {
        Record row = dsl.select(
                REVIEW_REQUEST_RELATION_ID, REVIEW_DECISION, REVIEW_REVIEWED_BY_HUMAN_NODE_ID,
                REVIEW_DECISION_REASON, REVIEW_GRANT_RELATION_ID, REVIEW_REVIEWED_AT)
            .from(REVIEW)
            .where(REVIEW_REQUEST_RELATION_ID.eq(requestRelationId))
            .fetchOne();
        return Optional.ofNullable(row).map(this::map);
    }

    public Optional<Review> findByGrantRelationId(UUID grantRelationId) {
        Record row = dsl.select(
                REVIEW_REQUEST_RELATION_ID, REVIEW_DECISION, REVIEW_REVIEWED_BY_HUMAN_NODE_ID,
                REVIEW_DECISION_REASON, REVIEW_GRANT_RELATION_ID, REVIEW_REVIEWED_AT)
            .from(REVIEW)
            .where(REVIEW_GRANT_RELATION_ID.eq(grantRelationId))
            .fetchOne();
        return Optional.ofNullable(row).map(this::map);
    }

    private Review map(Record row) {
        return new Review(
            row.get(REVIEW_REQUEST_RELATION_ID),
            row.get(REVIEW_DECISION),
            row.get(REVIEW_REVIEWED_BY_HUMAN_NODE_ID),
            row.get(REVIEW_DECISION_REASON),
            row.get(REVIEW_GRANT_RELATION_ID),
            row.get(REVIEW_REVIEWED_AT));
    }

    public record Review(UUID requestRelationId, String decision, UUID reviewerHumanNodeId,
                         String reason, UUID grantRelationId, OffsetDateTime reviewedAt) {}

    public static class AppAuthorizationConflictException extends RuntimeException {
        public AppAuthorizationConflictException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
