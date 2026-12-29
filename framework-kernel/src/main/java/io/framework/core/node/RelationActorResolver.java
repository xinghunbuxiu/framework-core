package io.framework.core.node;

import io.framework.api.security.AuthenticatedContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

@Component
public class RelationActorResolver {
    public RelationActor resolve(AuthenticatedContext context) {
        if (context == null)
            throw unauthorized("Authenticated context is required");

        boolean human = context.humanNodeId() != null;
        boolean service = context.serviceNodeId() != null;
        if (human == service)
            throw unauthorized("Exactly one authenticated principal is required");

        if (human) {
            return new RelationActor("HUMAN", context.humanNodeId(),
                context.humanNodeId(), null, null);
        }

        if (context.clientId() == null || context.clientId().isBlank())
            throw unauthorized("Authenticated SERVICE client identity is missing");

        UUID appNodeId = attributeUuid(context, "appNodeId");
        UUID instanceNodeId = attributeUuid(context, "instanceNodeId");
        return new RelationActor("SERVICE", context.serviceNodeId(),
            appNodeId, context.clientId(), instanceNodeId);
    }

    private UUID attributeUuid(AuthenticatedContext context, String key) {
        Object value = context.attributes().get(key);
        if (!(value instanceof String text) || text.isBlank())
            throw unauthorized("Authenticated SERVICE context is missing " + key);
        try {
            return UUID.fromString(text);
        } catch (IllegalArgumentException exception) {
            throw unauthorized("Authenticated SERVICE context contains an invalid " + key);
        }
    }

    private ResponseStatusException unauthorized(String message) {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, message);
    }

    public record RelationActor(
        String kind,
        UUID actorNodeId,
        UUID declarerNodeId,
        String clientId,
        UUID instanceNodeId
    ) {}
}
