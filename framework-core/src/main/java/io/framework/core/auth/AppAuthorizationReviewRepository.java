package io.framework.core.auth;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

@Repository
public class AppAuthorizationReviewRepository {
    private final JdbcTemplate jdbc;

    public AppAuthorizationReviewRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(UUID requestRelationId, String decision, UUID reviewerHumanNodeId,
                       String reason, UUID grantRelationId, OffsetDateTime reviewedAt) {
        try {
            jdbc.update("""
                INSERT INTO fw_app_action_request_review
                    (request_relation_id,decision,reviewed_by_human_node_id,
                     decision_reason,grant_relation_id,reviewed_at)
                VALUES (?,?,?,?,?,?)
                """, requestRelationId, decision, reviewerHumanNodeId, reason, grantRelationId, reviewedAt);
        } catch (DuplicateKeyException exception) {
            throw new AppAuthorizationConflictException(
                "App action request has already received a review decision", exception);
        }
    }

    public Optional<Review> find(UUID requestRelationId) {
        return jdbc.query("""
            SELECT request_relation_id,decision,reviewed_by_human_node_id,
                   decision_reason,grant_relation_id,reviewed_at
            FROM fw_app_action_request_review
            WHERE request_relation_id=?
            """, (rs, row) -> new Review(
                rs.getObject("request_relation_id", UUID.class),
                rs.getString("decision"),
                rs.getObject("reviewed_by_human_node_id", UUID.class),
                rs.getString("decision_reason"),
                rs.getObject("grant_relation_id", UUID.class),
                rs.getObject("reviewed_at", OffsetDateTime.class)
            ), requestRelationId).stream().findFirst();
    }

    public Optional<Review> findByGrantRelationId(UUID grantRelationId) {
        return jdbc.query("""
            SELECT request_relation_id,decision,reviewed_by_human_node_id,
                   decision_reason,grant_relation_id,reviewed_at
            FROM fw_app_action_request_review
            WHERE grant_relation_id=?
            """, (rs, row) -> new Review(
                rs.getObject("request_relation_id", UUID.class),
                rs.getString("decision"),
                rs.getObject("reviewed_by_human_node_id", UUID.class),
                rs.getString("decision_reason"),
                rs.getObject("grant_relation_id", UUID.class),
                rs.getObject("reviewed_at", OffsetDateTime.class)
            ), grantRelationId).stream().findFirst();
    }

    public record Review(UUID requestRelationId, String decision, UUID reviewerHumanNodeId,
                         String reason, UUID grantRelationId, OffsetDateTime reviewedAt) {}

    public static class AppAuthorizationConflictException extends RuntimeException {
        public AppAuthorizationConflictException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
