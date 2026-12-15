package io.framework.core.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.node.NodeHandler;
import io.framework.api.node.NodeManifest;
import io.framework.core.auth.authorization.AppAuthorizationService;
import io.framework.core.auth.role.AuthRoleService;
import io.framework.core.auth.audit.AuthorizationDecisionAuditRepository;
import io.framework.core.auth.audit.AuthorizationDecisionAuditService;
import io.framework.core.auth.authorization.PlatformAdministratorGuard;
import io.framework.core.auth.oauth.OAuthClientService;
import io.framework.core.auth.oauth.OAuthClientDtos;
import io.framework.core.auth.human.HumanIdentityService;
import io.framework.core.auth.service.ServiceCredentialService;
import io.framework.core.gate.GateRegistry;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@Component
public class AuthNodeRegistrar {
    private static final String SUBMIT = "auth.app-action-request.submit";
    private static final String REVIEW = "auth.app-action-request.review";
    private static final String REVOKE = "auth.app-action-grant.revoke";
    private static final String GET_REVIEW = "auth.app-action-request.get-review";
    private static final String APP_SUSPEND = "auth.app.suspend";
    private static final String APP_RESUME = "auth.app.resume";
    private static final String AUDIT_READ_HUMAN = "auth.audit.read-human";
    private static final String AUDIT_READ_APP = "auth.audit.read-app";
    private static final String ROLE_CREATE = "auth.role.create";
    private static final String ROLE_ASSIGN = "auth.role.membership.assign";
    private static final String ROLE_GRANT = "auth.role.action.grant";
    private static final String ROLE_MEMBERSHIP_REVOKE = "auth.role.membership.revoke";
    private static final String ROLE_ACTION_REVOKE = "auth.role.action.revoke";
    private static final String ROLE_MEMBERSHIP_GET = "auth.role.membership.get";
    private static final String ROLE_ACTION_GET = "auth.role.action.get";
    private static final String SERVICE_CREDENTIAL_CREATE = "auth.service-credential.create";
    private static final String SERVICE_CREDENTIAL_ROTATE = "auth.service-credential.rotate";
    private static final String SERVICE_CREDENTIAL_SUSPEND = "auth.service-credential.suspend";
    private static final String SERVICE_CREDENTIAL_RESUME = "auth.service-credential.resume";
    private static final String SERVICE_CREDENTIAL_REVOKE = "auth.service-credential.revoke";
    private static final String SERVICE_CREDENTIAL_GET = "auth.service-credential.get";
    private static final String OAUTH_CLIENT_CREATE = "auth.oauth-client.create";
    private static final String OAUTH_CLIENT_LIST = "auth.oauth-client.list";
    private static final String OAUTH_CLIENT_ROTATE = "auth.oauth-client.rotate-secret";
    private static final String OAUTH_CLIENT_REVOKE = "auth.oauth-client.revoke";
    private static final String HUMAN_PASSWORD_CHANGE = "auth.human.password.change";

    private final GateRegistry gate;
    private final NodeAvailability availability;
    private final NodeRelationService relations;
    private final AppAuthorizationService authorization;
    private final AppLifecycleService appLifecycle;
    private final AuthRoleService roles;
    private final AuthorizationDecisionAuditService audit;
    private final ServiceCredentialService serviceCredentials;
    private final OAuthClientService oauthClients;
    private final PlatformAdministratorGuard administrators;
    private final HumanIdentityService humanIdentities;
    private final ObjectMapper mapper;

    public AuthNodeRegistrar(GateRegistry gate, NodeAvailability availability,
                             NodeRelationService relations, AppAuthorizationService authorization,
                             AppLifecycleService appLifecycle, AuthRoleService roles,
                             AuthorizationDecisionAuditService audit,
                             ServiceCredentialService serviceCredentials, OAuthClientService oauthClients,
                             PlatformAdministratorGuard administrators, HumanIdentityService humanIdentities,
                             ObjectMapper mapper) {
        this.gate = gate;
        this.availability = availability;
        this.relations = relations;
        this.authorization = authorization;
        this.appLifecycle = appLifecycle;
        this.roles = roles;
        this.audit = audit;
        this.serviceCredentials = serviceCredentials;
        this.oauthClients = oauthClients;
        this.administrators = administrators;
        this.humanIdentities = humanIdentities;
        this.mapper = mapper;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void register() {
        if (!availability.isActive(PlatformBootstrap.AUTH_NODE_ID))
            throw new IllegalStateException("Framework Authorization Node must be active before Gate registration");
        List<NodeManifest.Entry> entries = List.of(
            entry(SUBMIT, NodeManifest.Requirement.REQUIRED, NodeManifest.Requirement.NOT_REQUIRED,
                NodeManifest.Requirement.NOT_REQUIRED,
                """
                {"type":"object","additionalProperties":false,
                 "required":["actionId","manifestVersion"],
                 "properties":{"actionId":{"type":"string","minLength":1},
                               "manifestVersion":{"type":"string","minLength":1}}}
                """),
            entry(REVIEW, NodeManifest.Requirement.NOT_REQUIRED, NodeManifest.Requirement.REQUIRED,
                NodeManifest.Requirement.REQUIRED,
                """
                {"type":"object","additionalProperties":false,
                 "required":["requestRelationId","decision"],
                 "properties":{"requestRelationId":{"type":"string","format":"uuid"},
                               "decision":{"type":"string","enum":["APPROVED","REJECTED"]},
                               "reason":{"type":"string","maxLength":1000}}}
                """),
            entry(REVOKE, NodeManifest.Requirement.NOT_REQUIRED, NodeManifest.Requirement.REQUIRED,
                NodeManifest.Requirement.REQUIRED,
                """
                {"type":"object","additionalProperties":false,
                 "required":["grantRelationId","expectedRevision"],
                 "properties":{"grantRelationId":{"type":"string","format":"uuid"},
                               "expectedRevision":{"type":"integer","minimum":1}}}
                """),
            entry(GET_REVIEW, NodeManifest.Requirement.NOT_REQUIRED, NodeManifest.Requirement.REQUIRED,
                NodeManifest.Requirement.REQUIRED,
                """
                {"type":"object","additionalProperties":false,
                 "required":["requestRelationId"],
                 "properties":{"requestRelationId":{"type":"string","format":"uuid"}}}
                """),
            entry(APP_SUSPEND, NodeManifest.Requirement.NOT_REQUIRED, NodeManifest.Requirement.REQUIRED,
                NodeManifest.Requirement.REQUIRED,
                """
                {"type":"object","additionalProperties":false,
                 "required":["appNodeId","reason"],
                 "properties":{"appNodeId":{"type":"string","format":"uuid"},
                               "reason":{"type":"string","minLength":1,"maxLength":1000}}}
                """),
            entry(APP_RESUME, NodeManifest.Requirement.NOT_REQUIRED, NodeManifest.Requirement.REQUIRED,
                NodeManifest.Requirement.REQUIRED,
                """
                {"type":"object","additionalProperties":false,
                 "required":["suspensionRelationId","expectedRevision"],
                 "properties":{"suspensionRelationId":{"type":"string","format":"uuid"},
                               "expectedRevision":{"type":"integer","minimum":1}}}
                """),
            entry(AUDIT_READ_HUMAN, NodeManifest.Requirement.NOT_REQUIRED,
                NodeManifest.Requirement.REQUIRED, NodeManifest.Requirement.NOT_REQUIRED, auditReadInputSchema()),
            entry(AUDIT_READ_APP, NodeManifest.Requirement.REQUIRED,
                NodeManifest.Requirement.NOT_REQUIRED, NodeManifest.Requirement.NOT_REQUIRED, auditReadInputSchema()),
            entry(ROLE_CREATE, NodeManifest.Requirement.NOT_REQUIRED, NodeManifest.Requirement.REQUIRED,
                NodeManifest.Requirement.REQUIRED,
                """
                {"type":"object","additionalProperties":false,
                 "required":["name"],
                 "properties":{"name":{"type":"string","minLength":1,"maxLength":200},
                               "description":{"type":"string"}}}
                """, "{\"type\":\"string\",\"format\":\"uuid\"}"),
            entry(ROLE_ASSIGN, NodeManifest.Requirement.NOT_REQUIRED, NodeManifest.Requirement.REQUIRED,
                NodeManifest.Requirement.REQUIRED,
                """
                {"type":"object","additionalProperties":false,
                 "required":["humanNodeId","roleNodeId"],
                 "properties":{"humanNodeId":{"type":"string","format":"uuid"},
                               "roleNodeId":{"type":"string","format":"uuid"},
                               "validUntil":{"type":"string","format":"date-time"}}}
                """),
            entry(ROLE_GRANT, NodeManifest.Requirement.NOT_REQUIRED, NodeManifest.Requirement.REQUIRED,
                NodeManifest.Requirement.REQUIRED,
                """
                {"type":"object","additionalProperties":false,
                 "required":["roleNodeId","action"],
                 "properties":{"roleNodeId":{"type":"string","format":"uuid"},
                               "action":{"type":"string","minLength":1},
                               "validUntil":{"type":"string","format":"date-time"}}}
                """),
            entry(ROLE_MEMBERSHIP_REVOKE, NodeManifest.Requirement.NOT_REQUIRED, NodeManifest.Requirement.REQUIRED,
                NodeManifest.Requirement.REQUIRED,
                """
                {"type":"object","additionalProperties":false,
                 "required":["membershipId","expectedRevision"],
                 "properties":{"membershipId":{"type":"string","format":"uuid"},
                               "expectedRevision":{"type":"integer","minimum":1}}}
                """),
            entry(ROLE_ACTION_REVOKE, NodeManifest.Requirement.NOT_REQUIRED, NodeManifest.Requirement.REQUIRED,
                NodeManifest.Requirement.REQUIRED,
                """
                {"type":"object","additionalProperties":false,
                 "required":["permissionId","expectedRevision"],
                 "properties":{"permissionId":{"type":"string","format":"uuid"},
                               "expectedRevision":{"type":"integer","minimum":1}}}
                """),
            entry(ROLE_MEMBERSHIP_GET, NodeManifest.Requirement.NOT_REQUIRED, NodeManifest.Requirement.REQUIRED,
                NodeManifest.Requirement.REQUIRED,
                """
                {"type":"object","additionalProperties":false,
                 "required":["membershipId"],
                 "properties":{"membershipId":{"type":"string","format":"uuid"}}}
                """),
            entry(ROLE_ACTION_GET, NodeManifest.Requirement.NOT_REQUIRED, NodeManifest.Requirement.REQUIRED,
                NodeManifest.Requirement.REQUIRED,
                """
                {"type":"object","additionalProperties":false,
                 "required":["permissionId"],
                 "properties":{"permissionId":{"type":"string","format":"uuid"}}}
                """),
            entry(SERVICE_CREDENTIAL_CREATE, NodeManifest.Requirement.NOT_REQUIRED,
                NodeManifest.Requirement.REQUIRED, NodeManifest.Requirement.REQUIRED,
                """
                {"type":"object","additionalProperties":false,
                 "required":["instanceNodeId","identityNodeId"],
                 "properties":{"instanceNodeId":{"type":"string","format":"uuid"},
                               "identityNodeId":{"type":"string","format":"uuid"},
                               "expiresAt":{"type":"string","format":"date-time"}}}
                """),
            entry(SERVICE_CREDENTIAL_ROTATE, NodeManifest.Requirement.NOT_REQUIRED,
                NodeManifest.Requirement.REQUIRED, NodeManifest.Requirement.REQUIRED,
                """
                {"type":"object","additionalProperties":false,
                 "required":["credentialId","expectedRevision"],
                 "properties":{"credentialId":{"type":"string","format":"uuid"},
                               "expectedRevision":{"type":"integer","minimum":1}}}
                """),
            entry(SERVICE_CREDENTIAL_SUSPEND, NodeManifest.Requirement.NOT_REQUIRED,
                NodeManifest.Requirement.REQUIRED, NodeManifest.Requirement.REQUIRED,
                """
                {"type":"object","additionalProperties":false,
                 "required":["credentialId","expectedRevision"],
                 "properties":{"credentialId":{"type":"string","format":"uuid"},
                               "expectedRevision":{"type":"integer","minimum":1}}}
                """),
            entry(SERVICE_CREDENTIAL_RESUME, NodeManifest.Requirement.NOT_REQUIRED,
                NodeManifest.Requirement.REQUIRED, NodeManifest.Requirement.REQUIRED,
                """
                {"type":"object","additionalProperties":false,
                 "required":["credentialId","expectedRevision"],
                 "properties":{"credentialId":{"type":"string","format":"uuid"},
                               "expectedRevision":{"type":"integer","minimum":1}}}
                """),
            entry(SERVICE_CREDENTIAL_REVOKE, NodeManifest.Requirement.NOT_REQUIRED,
                NodeManifest.Requirement.REQUIRED, NodeManifest.Requirement.REQUIRED,
                """
                {"type":"object","additionalProperties":false,
                 "required":["credentialId","expectedRevision"],
                 "properties":{"credentialId":{"type":"string","format":"uuid"},
                               "expectedRevision":{"type":"integer","minimum":1}}}
                """),
            entry(SERVICE_CREDENTIAL_GET, NodeManifest.Requirement.NOT_REQUIRED,
                NodeManifest.Requirement.REQUIRED, NodeManifest.Requirement.REQUIRED,
                """
                {"type":"object","additionalProperties":false,
                 "required":["credentialId"],
                 "properties":{"credentialId":{"type":"string","format":"uuid"}}}
                """),
            entry(OAUTH_CLIENT_CREATE, NodeManifest.Requirement.NOT_REQUIRED,
                NodeManifest.Requirement.REQUIRED, NodeManifest.Requirement.REQUIRED,
                """
                {"type":"object","additionalProperties":false,
                 "required":["clientName","clientType","redirectUris","allowedScopes","allowedResources"],
                 "properties":{
                   "clientName":{"type":"string","minLength":1,"maxLength":200},
                   "clientType":{"type":"string","enum":["PUBLIC","CONFIDENTIAL"]},
                   "redirectUris":{"type":"array","minItems":1,"maxItems":50,"items":{"type":"string","minLength":1}},
                   "allowedScopes":{"type":"array","minItems":1,"maxItems":50,"items":{"type":"string","minLength":1}},
                   "allowedResources":{"type":"array","minItems":1,"maxItems":50,"items":{"type":"string","minLength":1}}}}
                """),
            entry(OAUTH_CLIENT_LIST, NodeManifest.Requirement.NOT_REQUIRED,
                NodeManifest.Requirement.REQUIRED, NodeManifest.Requirement.REQUIRED,
                "{\"type\":\"object\",\"additionalProperties\":false}"),
            entry(OAUTH_CLIENT_ROTATE, NodeManifest.Requirement.NOT_REQUIRED,
                NodeManifest.Requirement.REQUIRED, NodeManifest.Requirement.REQUIRED,
                """
                {"type":"object","additionalProperties":false,
                 "required":["clientRecordId","expectedRevision"],
                 "properties":{"clientRecordId":{"type":"string","format":"uuid"},
                               "expectedRevision":{"type":"integer","minimum":1}}}
                """),
            entry(OAUTH_CLIENT_REVOKE, NodeManifest.Requirement.NOT_REQUIRED,
                NodeManifest.Requirement.REQUIRED, NodeManifest.Requirement.REQUIRED,
                """
                {"type":"object","additionalProperties":false,
                 "required":["clientRecordId","expectedRevision"],
                 "properties":{"clientRecordId":{"type":"string","format":"uuid"},
                               "expectedRevision":{"type":"integer","minimum":1}}}
                """)
,
            entry(HUMAN_PASSWORD_CHANGE, NodeManifest.Requirement.NOT_REQUIRED,
                NodeManifest.Requirement.REQUIRED, NodeManifest.Requirement.NOT_REQUIRED,
                """
                {"type":"object","additionalProperties":false,
                 "required":["currentPassword","newPassword"],
                 "properties":{
                   "currentPassword":{"type":"string","minLength":1,"maxLength":256},
                   "newPassword":{"type":"string","minLength":10,"maxLength":256}}}
                """)
        );
        Map<String, NodeHandler> handlers = Map.ofEntries(
            Map.entry(SUBMIT, (NodeHandler) (input, context) -> mapper.valueToTree(authorization.submitRequest(
                requiredText(input, "actionId"), requiredText(input, "manifestVersion"), context))),
            Map.entry(REVIEW, (NodeHandler) (input, context) -> mapper.valueToTree(authorization.review(
                requiredUuid(input, "requestRelationId"),
                AppAuthorizationService.Decision.valueOf(requiredText(input, "decision")),
                optionalText(input, "reason"), context))),
            Map.entry(REVOKE, (NodeHandler) (input, context) -> mapper.valueToTree(authorization.revokeGrant(
                requiredUuid(input, "grantRelationId"), requiredLong(input, "expectedRevision"), context))),
            Map.entry(GET_REVIEW, (NodeHandler) (input, context) -> mapper.valueToTree(authorization.findReview(
                requiredUuid(input, "requestRelationId"), context))),
            Map.entry(APP_SUSPEND, (NodeHandler) (input, context) -> mapper.valueToTree(appLifecycle.suspend(
                requiredUuid(input, "appNodeId"), requiredText(input, "reason"), context))),
            Map.entry(APP_RESUME, (NodeHandler) (input, context) -> mapper.valueToTree(appLifecycle.resume(
                requiredUuid(input, "suspensionRelationId"), requiredLong(input, "expectedRevision"), context))),
            Map.entry(AUDIT_READ_HUMAN, (NodeHandler) (input, context) -> mapper.valueToTree(
                audit.readHuman(auditFilter(input), requiredInt(input, "page"), requiredInt(input, "size"), context))),
            Map.entry(AUDIT_READ_APP, (NodeHandler) (input, context) -> mapper.valueToTree(
                audit.readApp(auditFilter(input), requiredInt(input, "page"), requiredInt(input, "size"), context))),
            Map.entry(ROLE_CREATE, (NodeHandler) (input, context) -> mapper.valueToTree(roles.createRole(
                requiredText(input, "name"), optionalText(input, "description"), context))),
            Map.entry(ROLE_ASSIGN, (NodeHandler) (input, context) -> mapper.valueToTree(roles.assignRole(
                requiredUuid(input, "humanNodeId"), requiredUuid(input, "roleNodeId"), context,
                optionalTimestamp(input, "validUntil")))),
            Map.entry(ROLE_GRANT, (NodeHandler) (input, context) -> mapper.valueToTree(roles.grantAction(
                requiredUuid(input, "roleNodeId"), requiredText(input, "action"), context,
                optionalTimestamp(input, "validUntil")))),
            Map.entry(ROLE_MEMBERSHIP_REVOKE, (NodeHandler) (input, context) -> mapper.valueToTree(
                roles.revokeMembership(requiredUuid(input, "membershipId"),
                    requiredLong(input, "expectedRevision"), context))),
            Map.entry(ROLE_ACTION_REVOKE, (NodeHandler) (input, context) -> mapper.valueToTree(
                roles.revokeAction(requiredUuid(input, "permissionId"),
                    requiredLong(input, "expectedRevision"), context))),
            Map.entry(ROLE_MEMBERSHIP_GET, (NodeHandler) (input, context) -> mapper.valueToTree(
                roles.getMembership(requiredUuid(input, "membershipId"), context))),
            Map.entry(ROLE_ACTION_GET, (NodeHandler) (input, context) -> mapper.valueToTree(
                roles.getPermission(requiredUuid(input, "permissionId"), context))),
            Map.entry(SERVICE_CREDENTIAL_CREATE, (NodeHandler) (input, context) ->
                mapper.valueToTree(serviceCredentials.create(context,
                    requiredUuid(input, "instanceNodeId"), requiredUuid(input, "identityNodeId"),
                    optionalTimestamp(input, "expiresAt")))),
            Map.entry(SERVICE_CREDENTIAL_ROTATE, (NodeHandler) (input, context) ->
                mapper.valueToTree(serviceCredentials.rotate(context,
                    requiredUuid(input, "credentialId"), requiredLong(input, "expectedRevision")))),
            Map.entry(SERVICE_CREDENTIAL_SUSPEND, (NodeHandler) (input, context) ->
                mapper.valueToTree(serviceCredentials.suspend(context,
                    requiredUuid(input, "credentialId"), requiredLong(input, "expectedRevision")))),
            Map.entry(SERVICE_CREDENTIAL_RESUME, (NodeHandler) (input, context) ->
                mapper.valueToTree(serviceCredentials.resume(context,
                    requiredUuid(input, "credentialId"), requiredLong(input, "expectedRevision")))),
            Map.entry(SERVICE_CREDENTIAL_REVOKE, (NodeHandler) (input, context) ->
                mapper.valueToTree(serviceCredentials.revoke(context,
                    requiredUuid(input, "credentialId"), requiredLong(input, "expectedRevision")))),
            Map.entry(SERVICE_CREDENTIAL_GET, (NodeHandler) (input, context) -> {
                administrators.requireHumanAdministrator(context);
                return mapper.valueToTree(serviceCredentials.get(requiredUuid(input, "credentialId")));
            }),
            Map.entry(OAUTH_CLIENT_CREATE, (NodeHandler) (input, context) ->
                mapper.valueToTree(oauthClients.create(context, new OAuthClientDtos.CreateRequest(
                    requiredText(input, "clientName"), requiredText(input, "clientType"),
                    textList(input, "redirectUris"), textList(input, "allowedScopes"),
                    textList(input, "allowedResources"))))),
            Map.entry(OAUTH_CLIENT_LIST, (NodeHandler) (input, context) ->
                mapper.valueToTree(oauthClients.list(context))),
            Map.entry(OAUTH_CLIENT_ROTATE, (NodeHandler) (input, context) ->
                mapper.valueToTree(oauthClients.rotateSecret(context,
                    requiredUuid(input, "clientRecordId"), requiredLong(input, "expectedRevision")))),
            Map.entry(OAUTH_CLIENT_REVOKE, (NodeHandler) (input, context) ->
                mapper.valueToTree(oauthClients.revoke(context,
                    requiredUuid(input, "clientRecordId"), requiredLong(input, "expectedRevision"))))
,
            Map.entry(HUMAN_PASSWORD_CHANGE, (NodeHandler) (input, context) -> {
                humanIdentities.changePassword(context,
                    requiredText(input, "currentPassword"), requiredText(input, "newPassword"));
                return mapper.createObjectNode().put("status", "PASSWORD_CHANGED");
            })
        );
        gate.register(new NodeManifest("1", PlatformBootstrap.AUTH_NODE_ID, "SYS/AUTH", entries), handlers);
        try {
            for (String action : administrativeActionIds())
                relations.ensurePlatformAdministratorActionGrant(action);
        } catch (RuntimeException exception) {
            gate.unregister(PlatformBootstrap.AUTH_NODE_ID);
            throw new IllegalStateException("Could not provision reserved Auth administration grants", exception);
        }
    }

    static List<String> administrativeActionIds() {
        return List.of(REVIEW, REVOKE, GET_REVIEW, APP_SUSPEND, APP_RESUME,
            ROLE_CREATE, ROLE_ASSIGN, ROLE_GRANT,
            ROLE_MEMBERSHIP_REVOKE, ROLE_ACTION_REVOKE, ROLE_MEMBERSHIP_GET, ROLE_ACTION_GET,
            SERVICE_CREDENTIAL_CREATE, SERVICE_CREDENTIAL_ROTATE, SERVICE_CREDENTIAL_SUSPEND,
            SERVICE_CREDENTIAL_RESUME, SERVICE_CREDENTIAL_REVOKE, SERVICE_CREDENTIAL_GET,
            OAUTH_CLIENT_CREATE, OAUTH_CLIENT_LIST, OAUTH_CLIENT_ROTATE, OAUTH_CLIENT_REVOKE);
    }

    private NodeManifest.Entry entry(String action, NodeManifest.Requirement client,
                                     NodeManifest.Requirement human, NodeManifest.Requirement authorization,
                                     String inputSchema) {
        return entry(action, client, human, authorization, inputSchema, "{\"type\":\"object\"}");
    }

    private NodeManifest.Entry entry(String action, NodeManifest.Requirement client,
                                     NodeManifest.Requirement human, NodeManifest.Requirement authorization,
                                     String inputSchema, String outputSchema) {
        return new NodeManifest.Entry(action, NodeManifest.Exposure.EXTERNAL,
            client, human, authorization, schema(inputSchema), schema(outputSchema));
    }

    private JsonNode schema(String value) {
        try { return mapper.readTree(value); }
        catch (Exception exception) { throw new IllegalStateException("Invalid built-in Auth Manifest schema", exception); }
    }

    private String requiredText(JsonNode input, String field) {
        JsonNode value = input.get(field);
        if (value == null || !value.isTextual() || value.asText().isBlank())
            throw new IllegalArgumentException(field + " is required");
        return value.asText();
    }

    private String optionalText(JsonNode input, String field) {
        JsonNode value = input.get(field);
        return value == null || value.isNull() ? null : requiredText(input, field);
    }

    private UUID requiredUuid(JsonNode input, String field) {
        try { return UUID.fromString(requiredText(input, field)); }
        catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException(field + " must be a UUID", exception);
        }
    }

    private java.time.OffsetDateTime optionalTimestamp(JsonNode input, String field) {
        String value = optionalText(input, field);
        return value == null ? null : java.time.OffsetDateTime.parse(value);
    }

    private List<String> textList(JsonNode input, String field) {
        JsonNode values = input.get(field);
        if (values == null || !values.isArray())
            throw new IllegalArgumentException(field + " must be an array");
        List<String> result = new java.util.ArrayList<>();
        for (JsonNode value : values) {
            if (!value.isTextual() || value.asText().isBlank())
                throw new IllegalArgumentException(field + " must contain non-empty strings");
            result.add(value.asText());
        }
        return List.copyOf(result);
    }

    private String auditReadInputSchema() {
        return """
            {"type":"object","additionalProperties":false,
             "required":["page","size"],
             "properties":{
               "page":{"type":"integer","minimum":0},
               "size":{"type":"integer","minimum":1,"maximum":100},
               "targetNodeId":{"type":"string","format":"uuid"},
               "actionId":{"type":"string","minLength":1},
               "decision":{"type":"string","enum":["ALLOW","DENY"]},
               "reasonCode":{"type":"string","minLength":1},
               "evaluatedFrom":{"type":"string","format":"date-time"},
               "evaluatedUntil":{"type":"string","format":"date-time"},
               "correlationId":{"type":"string","format":"uuid"}
             }}
            """;
    }

    private AuthorizationDecisionAuditRepository.AuditFilter auditFilter(JsonNode input) {
        return new AuthorizationDecisionAuditRepository.AuditFilter(
            optionalUuid(input, "targetNodeId"),
            optionalText(input, "actionId"),
            optionalText(input, "decision"),
            optionalText(input, "reasonCode"),
            optionalTimestamp(input, "evaluatedFrom"),
            optionalTimestamp(input, "evaluatedUntil"),
            optionalUuid(input, "correlationId"));
    }

    private UUID optionalUuid(JsonNode input, String field) {
        JsonNode value = input.get(field);
        if (value == null || value.isNull()) return null;
        if (!value.isTextual()) throw new IllegalArgumentException(field + " must be a UUID");
        try { return UUID.fromString(value.asText()); }
        catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException(field + " must be a UUID", exception);
        }
    }

    private int requiredInt(JsonNode input, String field) {
        JsonNode value = input.get(field);
        if (value == null || !value.isIntegralNumber() || !value.canConvertToInt())
            throw new IllegalArgumentException(field + " must be an integer");
        int result = value.intValue();
        if (result < 0 || ("size".equals(field) && result == 0))
            throw new IllegalArgumentException(field + " is outside its permitted range");
        if ("size".equals(field) && result > AuthorizationDecisionAuditRepository.MAX_PAGE_SIZE)
            throw new IllegalArgumentException(field + " exceeds the maximum page size");
        return result;
    }

    private long requiredLong(JsonNode input, String field) {
        JsonNode value = input.get(field);
        if (value == null || !value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < 1)
            throw new IllegalArgumentException(field + " must be a positive integer");
        return value.longValue();
    }
}
