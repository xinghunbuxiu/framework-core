package io.framework.core.authorization;

import static io.framework.core.jooq.Tables.FW_APP_ACTION_REQUEST_REVIEW;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Repository;

@Repository
public class AppAuthorizationReviewRepository {
    private final DSLContext dsl;

    public AppAuthorizationReviewRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public void insert(
            UUID requestRelationId,
            String decision,
            UUID reviewerHumanNodeId,
            String reason,
            UUID grantRelationId,
            OffsetDateTime reviewedAt) {
        try {
            dsl.insertInto(FW_APP_ACTION_REQUEST_REVIEW)
                    .columns(
                            FW_APP_ACTION_REQUEST_REVIEW.REQUEST_RELATION_ID,
                            FW_APP_ACTION_REQUEST_REVIEW.DECISION,
                            FW_APP_ACTION_REQUEST_REVIEW.REVIEWED_BY_HUMAN_NODE_ID,
                            FW_APP_ACTION_REQUEST_REVIEW.DECISION_REASON,
                            FW_APP_ACTION_REQUEST_REVIEW.GRANT_RELATION_ID,
                            FW_APP_ACTION_REQUEST_REVIEW.REVIEWED_AT)
                    .values(
                            requestRelationId,
                            decision,
                            reviewerHumanNodeId,
                            reason,
                            grantRelationId,
                            reviewedAt)
                    .execute();
        } catch (DuplicateKeyException exception) {
            throw new AppAuthorizationConflictException(
                    "App action request has already received a review decision", exception);
        }
    }

    public Optional<Review> find(UUID requestRelationId) {
        Record row =
                dsl.select(
                                FW_APP_ACTION_REQUEST_REVIEW.REQUEST_RELATION_ID,
                                FW_APP_ACTION_REQUEST_REVIEW.DECISION,
                                FW_APP_ACTION_REQUEST_REVIEW.REVIEWED_BY_HUMAN_NODE_ID,
                                FW_APP_ACTION_REQUEST_REVIEW.DECISION_REASON,
                                FW_APP_ACTION_REQUEST_REVIEW.GRANT_RELATION_ID,
                                FW_APP_ACTION_REQUEST_REVIEW.REVIEWED_AT)
                        .from(FW_APP_ACTION_REQUEST_REVIEW)
                        .where(
                                FW_APP_ACTION_REQUEST_REVIEW.REQUEST_RELATION_ID.eq(
                                        requestRelationId))
                        .fetchOne();
        return Optional.ofNullable(row).map(this::map);
    }

    public Optional<Review> findByGrantRelationId(UUID grantRelationId) {
        Record row =
                dsl.select(
                                FW_APP_ACTION_REQUEST_REVIEW.REQUEST_RELATION_ID,
                                FW_APP_ACTION_REQUEST_REVIEW.DECISION,
                                FW_APP_ACTION_REQUEST_REVIEW.REVIEWED_BY_HUMAN_NODE_ID,
                                FW_APP_ACTION_REQUEST_REVIEW.DECISION_REASON,
                                FW_APP_ACTION_REQUEST_REVIEW.GRANT_RELATION_ID,
                                FW_APP_ACTION_REQUEST_REVIEW.REVIEWED_AT)
                        .from(FW_APP_ACTION_REQUEST_REVIEW)
                        .where(FW_APP_ACTION_REQUEST_REVIEW.GRANT_RELATION_ID.eq(grantRelationId))
                        .fetchOne();
        return Optional.ofNullable(row).map(this::map);
    }

    private Review map(Record row) {
        return new Review(
                row.get(FW_APP_ACTION_REQUEST_REVIEW.REQUEST_RELATION_ID),
                row.get(FW_APP_ACTION_REQUEST_REVIEW.DECISION),
                row.get(FW_APP_ACTION_REQUEST_REVIEW.REVIEWED_BY_HUMAN_NODE_ID),
                row.get(FW_APP_ACTION_REQUEST_REVIEW.DECISION_REASON),
                row.get(FW_APP_ACTION_REQUEST_REVIEW.GRANT_RELATION_ID),
                row.get(FW_APP_ACTION_REQUEST_REVIEW.REVIEWED_AT));
    }

    public record Review(
            UUID requestRelationId,
            String decision,
            UUID reviewerHumanNodeId,
            String reason,
            UUID grantRelationId,
            OffsetDateTime reviewedAt) {}

    public static class AppAuthorizationConflictException extends RuntimeException {
        public AppAuthorizationConflictException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
