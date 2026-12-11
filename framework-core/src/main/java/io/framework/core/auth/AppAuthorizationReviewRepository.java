package io.framework.core.auth;

import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.exception.IntegrityConstraintViolationException;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

@Repository
public class AppAuthorizationReviewRepository {
    private final DSLContext dsl;

    public AppAuthorizationReviewRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public void insert(UUID requestRelationId, String decision, UUID reviewerHumanNodeId,
                       String reason, UUID grantRelationId, OffsetDateTime reviewedAt) {
        try {
            dsl.execute("""
                INSERT INTO fw_app_action_request_review
                    (request_relation_id,decision,reviewed_by_human_node_id,
                     decision_reason,grant_relation_id,reviewed_at)
                VALUES (?,?,?,?,?,?::timestamptz)
                """, requestRelationId, decision, reviewerHumanNodeId, reason, grantRelationId, reviewedAt);
        } catch (IntegrityConstraintViolationException exception) {
            throw new AppAuthorizationConflictException(
                "App action request has already received a review decision", exception);
        }
    }

    public Optional<Review> find(UUID requestRelationId) {
        Record row = dsl.fetchOne("""
            SELECT request_relation_id,decision,reviewed_by_human_node_id,
                   decision_reason,grant_relation_id,reviewed_at
            FROM fw_app_action_request_review
            WHERE request_relation_id=?
            """, requestRelationId);
        return Optional.ofNullable(row).map(this::map);
    }

    public Optional<Review> findByGrantRelationId(UUID grantRelationId) {
        Record row = dsl.fetchOne("""
            SELECT request_relation_id,decision,reviewed_by_human_node_id,
                   decision_reason,grant_relation_id,reviewed_at
            FROM fw_app_action_request_review
            WHERE grant_relation_id=?
            """, grantRelationId);
        return Optional.ofNullable(row).map(this::map);
    }

    private Review map(Record row) {
        return new Review(
            row.get("request_relation_id", UUID.class),
            row.get("decision", String.class),
            row.get("reviewed_by_human_node_id", UUID.class),
            row.get("decision_reason", String.class),
            row.get("grant_relation_id", UUID.class),
            row.get("reviewed_at", OffsetDateTime.class));
    }

    public record Review(UUID requestRelationId, String decision, UUID reviewerHumanNodeId,
                         String reason, UUID grantRelationId, OffsetDateTime reviewedAt) {}

    public static class AppAuthorizationConflictException extends RuntimeException {
        public AppAuthorizationConflictException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
