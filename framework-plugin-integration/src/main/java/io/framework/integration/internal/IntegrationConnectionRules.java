package io.framework.integration.internal;

import io.framework.api.app.AppScope;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Locale;
import java.util.regex.Pattern;

/** Integration Connection、Webhook 与 Sync Catalog 的输入边界规则。 */
final class IntegrationConnectionRules {
    private static final String PARENT_PATH_SEGMENT = "..";
    private static final Pattern CONNECTION_ID =
        Pattern.compile("^[a-z][a-z0-9]*([.][a-z][a-z0-9_-]*)+$");
    private static final Pattern CONNECTOR_ID =
        Pattern.compile("^[a-z][a-z0-9]*([.][a-z][a-z0-9_-]*)*$");
    private static final Pattern EVENT_ID = Pattern.compile("^[A-Za-z0-9_.:-]{1,64}$");
    private static final Pattern JOB_ID = Pattern.compile("^[A-Za-z0-9_.:-]{1,64}$");
    private static final Pattern RESOURCE_TYPE =
        Pattern.compile("^[A-Za-z0-9][A-Za-z0-9_.:-]{0,127}$");

    private IntegrationConnectionRules() {}

    static String normalizeConfigJson(String configJson) {
        if (configJson == null || configJson.isBlank())
            return "{}";
        String json = configJson.trim();
        if (!json.startsWith("{") || !json.endsWith("}"))
            throw badRequest("configJson must be a JSON object");
        if (json.length() > 8_192)
            throw badRequest("configJson is too large");
        return json;
    }

    static String requireConnectionId(String connectionId) {
        if (connectionId == null || connectionId.isBlank())
            throw badRequest("connectionId is required");
        String id = connectionId.trim();
        if (!CONNECTION_ID.matcher(id).matches())
            throw badRequest("connectionId is invalid");
        return id;
    }

    static String requireConnectorId(String connectorId) {
        if (connectorId == null || connectorId.isBlank())
            throw badRequest("connectorId is required");
        String id = connectorId.trim().toLowerCase(Locale.ROOT);
        if (!CONNECTOR_ID.matcher(id).matches())
            throw badRequest("connectorId is invalid");
        return id;
    }

    static String requireDisplayName(String displayName) {
        if (displayName == null || displayName.isBlank())
            throw badRequest("displayName is required");
        String name = displayName.trim();
        if (name.length() > 200)
            throw badRequest("displayName is too long");
        return name;
    }

    /** ADR-0167: AppScope 绑定时强制本 App；未绑定须显式 owner。 */
    static String requireOwnerAppCode(String ownerAppCode) {
        try {
            return AppScope.resolveOwnerAppCode(ownerAppCode);
        } catch (AppScope.AppScopeRequiredException | AppScope.AppScopeMismatchException exception) {
            throw badRequest(exception.getMessage());
        }
    }

    static String resolveOwnerFilter(String ownerAppCode) {
        if (AppScope.isBound())
            return requireOwnerAppCode(ownerAppCode);
        if (ownerAppCode == null || ownerAppCode.isBlank())
            return null;
        return ownerAppCode.trim();
    }

    static String requireEventId(String eventId) {
        if (eventId == null || eventId.isBlank() || !EVENT_ID.matcher(eventId.trim()).matches())
            throw badRequest("eventId is invalid");
        return eventId.trim();
    }

    static String requireJobId(String jobId) {
        if (jobId == null || jobId.isBlank() || !JOB_ID.matcher(jobId.trim()).matches())
            throw badRequest("jobId is invalid");
        return jobId.trim();
    }

    static String requireDirection(String direction) {
        if (direction == null || direction.isBlank())
            throw badRequest("direction is required");
        String value = direction.trim().toUpperCase(Locale.ROOT);
        if (!IntegrationConnectionCodes.SYNC_DIRECTION_INBOUND.equals(value)
            && !IntegrationConnectionCodes.SYNC_DIRECTION_OUTBOUND.equals(value))
            throw badRequest("direction must be INBOUND or OUTBOUND");
        return value;
    }

    static String requireResourceType(String resourceType) {
        if (resourceType == null || resourceType.isBlank()
            || !RESOURCE_TYPE.matcher(resourceType.trim()).matches())
            throw badRequest("resourceType is invalid");
        return resourceType.trim();
    }

    static String requireHttpMethod(String method) {
        if (method == null || method.isBlank())
            throw badRequest("method is required");
        String value = method.trim().toUpperCase(Locale.ROOT);
        if (!IntegrationConnectionCodes.SYNC_HTTP_GET.equals(value)
            && !IntegrationConnectionCodes.SYNC_HTTP_POST.equals(value)
            && !IntegrationConnectionCodes.SYNC_HTTP_PUT.equals(value)
            && !IntegrationConnectionCodes.SYNC_HTTP_PATCH.equals(value)
            && !IntegrationConnectionCodes.SYNC_HTTP_DELETE.equals(value))
            throw badRequest("method must be GET, POST, PUT, PATCH, or DELETE");
        return value;
    }

    static String requireHttpPath(String path) {
        if (path == null || path.isBlank())
            throw badRequest("path is required");
        String value = path.trim();
        if (!value.startsWith("/"))
            throw badRequest("path must start with /");
        if (value.contains("://") || value.startsWith("//"))
            throw badRequest("path must not include a scheme or authority");
        if (value.length() > 512)
            throw badRequest("path is too long");
        for (String segment : value.split("/")) {
            if (PARENT_PATH_SEGMENT.equals(segment))
                throw badRequest("path must not contain .. segments");
        }
        return value;
    }

    static String requireJsonObject(String value, String field) {
        if (value == null || value.isBlank())
            throw badRequest(field + " is required");
        String json = value.trim();
        if (!json.startsWith("{") || !json.endsWith("}"))
            throw badRequest(field + " must be a JSON object");
        return json;
    }

    static String requireResponseObject(String value) {
        return requireJsonObject(value, "responseJson");
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
