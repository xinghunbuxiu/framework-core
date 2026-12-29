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

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 通过预留的 Authorization Node 暴露鉴权与身份管理 Gate Action。
 * Handler 入参经 record 的 {@code treeToValue} 映射，禁止离散字段名字面量读取。
 */
@Component
public class AuthNodeRegistrar {
    private static final String SUBMIT = "auth.app-action-request.submit";
    private static final String SUBMIT_PACK = "auth.app-action-request.submit-pack";
    private static final String LIST_PENDING = "auth.app-action-request.list-pending";
    private static final String REVIEW = "auth.app-action-request.review";
    private static final String REVIEW_BATCH = "auth.app-action-request.review-batch";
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
            entry(SUBMIT_PACK, NodeManifest.Requirement.REQUIRED, NodeManifest.Requirement.NOT_REQUIRED,
                NodeManifest.Requirement.NOT_REQUIRED,
                """
                {"type":"object","additionalProperties":false,
                 "required":["packId","manifestVersion"],
                 "properties":{"packId":{"type":"string","minLength":1},
                               "manifestVersion":{"type":"string","minLength":1}}}
                """),
            entry(LIST_PENDING, NodeManifest.Requirement.NOT_REQUIRED, NodeManifest.Requirement.REQUIRED,
                NodeManifest.Requirement.REQUIRED,
                """
                {"type":"object","additionalProperties":false,
                 "required":["appNodeId","page","size"],
                 "properties":{"appNodeId":{"type":"string","format":"uuid"},
                               "page":{"type":"integer","minimum":0},
                               "size":{"type":"integer","minimum":1,"maximum":200}}}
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
            entry(REVIEW_BATCH, NodeManifest.Requirement.NOT_REQUIRED, NodeManifest.Requirement.REQUIRED,
                NodeManifest.Requirement.REQUIRED,
                """
                {"type":"object","additionalProperties":false,
                 "required":["requestRelationIds","decision"],
                 "properties":{"requestRelationIds":{"type":"array","minItems":1,"maxItems":200,
                               "items":{"type":"string","format":"uuid"}},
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
                "{\"type\":\"object\",\"additionalProperties\":false}",
                // Client Service 返回列表，Gate 的声明必须与真实结果一致，否则读取完成后仍被判 400。
                "{\"type\":\"array\",\"items\":{\"type\":\"object\"}}"),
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
            Map.entry(SUBMIT, (NodeHandler) (input, context) -> {
                SubmitRequest request = read(input, SubmitRequest.class);
                return mapper.valueToTree(authorization.submitRequest(
                    request.actionId(), request.manifestVersion(), context));
            }),
            Map.entry(SUBMIT_PACK, (NodeHandler) (input, context) -> {
                SubmitPackRequest request = read(input, SubmitPackRequest.class);
                return mapper.valueToTree(authorization.submitPack(
                    request.packId(), request.manifestVersion(), context));
            }),
            Map.entry(LIST_PENDING, (NodeHandler) (input, context) -> {
                ListPendingRequest request = read(input, ListPendingRequest.class);
                return mapper.valueToTree(authorization.listPending(
                    request.appNodeId(), request.page(), request.size(), context));
            }),
            Map.entry(REVIEW, (NodeHandler) (input, context) -> {
                ReviewRequest request = read(input, ReviewRequest.class);
                return mapper.valueToTree(authorization.review(
                    request.requestRelationId(),
                    AppAuthorizationService.Decision.require(request.decision()),
                    request.reason(), context));
            }),
            Map.entry(REVIEW_BATCH, (NodeHandler) (input, context) -> {
                ReviewBatchRequest request = read(input, ReviewBatchRequest.class);
                return mapper.valueToTree(authorization.reviewBatch(
                    request.requestRelationIds(),
                    AppAuthorizationService.Decision.require(request.decision()),
                    request.reason(), context));
            }),
            Map.entry(REVOKE, (NodeHandler) (input, context) -> {
                RevokeGrantRequest request = read(input, RevokeGrantRequest.class);
                return mapper.valueToTree(authorization.revokeGrant(
                    request.grantRelationId(), request.expectedRevision(), context));
            }),
            Map.entry(GET_REVIEW, (NodeHandler) (input, context) -> {
                GetReviewRequest request = read(input, GetReviewRequest.class);
                return mapper.valueToTree(authorization.findReview(
                    request.requestRelationId(), context));
            }),
            Map.entry(APP_SUSPEND, (NodeHandler) (input, context) -> {
                AppSuspendRequest request = read(input, AppSuspendRequest.class);
                return mapper.valueToTree(appLifecycle.suspend(
                    request.appNodeId(), request.reason(), context));
            }),
            Map.entry(APP_RESUME, (NodeHandler) (input, context) -> {
                AppResumeRequest request = read(input, AppResumeRequest.class);
                return mapper.valueToTree(appLifecycle.resume(
                    request.suspensionRelationId(), request.expectedRevision(), context));
            }),
            Map.entry(AUDIT_READ_HUMAN, (NodeHandler) (input, context) -> {
                AuditReadRequest request = read(input, AuditReadRequest.class);
                return mapper.valueToTree(audit.readHuman(
                    request.toFilter(), request.page(), request.size(), context));
            }),
            Map.entry(AUDIT_READ_APP, (NodeHandler) (input, context) -> {
                AuditReadRequest request = read(input, AuditReadRequest.class);
                return mapper.valueToTree(audit.readApp(
                    request.toFilter(), request.page(), request.size(), context));
            }),
            Map.entry(ROLE_CREATE, (NodeHandler) (input, context) -> {
                RoleCreateRequest request = read(input, RoleCreateRequest.class);
                return mapper.valueToTree(roles.createRole(
                    request.name(), request.description(), context));
            }),
            Map.entry(ROLE_ASSIGN, (NodeHandler) (input, context) -> {
                RoleAssignRequest request = read(input, RoleAssignRequest.class);
                return mapper.valueToTree(roles.assignRole(
                    request.humanNodeId(), request.roleNodeId(), context, request.validUntil()));
            }),
            Map.entry(ROLE_GRANT, (NodeHandler) (input, context) -> {
                RoleGrantRequest request = read(input, RoleGrantRequest.class);
                return mapper.valueToTree(roles.grantAction(
                    request.roleNodeId(), request.action(), context, request.validUntil()));
            }),
            Map.entry(ROLE_MEMBERSHIP_REVOKE, (NodeHandler) (input, context) -> {
                MembershipRevisionRequest request = read(input, MembershipRevisionRequest.class);
                return mapper.valueToTree(roles.revokeMembership(
                    request.membershipId(), request.expectedRevision(), context));
            }),
            Map.entry(ROLE_ACTION_REVOKE, (NodeHandler) (input, context) -> {
                PermissionRevisionRequest request = read(input, PermissionRevisionRequest.class);
                return mapper.valueToTree(roles.revokeAction(
                    request.permissionId(), request.expectedRevision(), context));
            }),
            Map.entry(ROLE_MEMBERSHIP_GET, (NodeHandler) (input, context) -> {
                MembershipIdRequest request = read(input, MembershipIdRequest.class);
                return mapper.valueToTree(roles.getMembership(request.membershipId(), context));
            }),
            Map.entry(ROLE_ACTION_GET, (NodeHandler) (input, context) -> {
                PermissionIdRequest request = read(input, PermissionIdRequest.class);
                return mapper.valueToTree(roles.getPermission(request.permissionId(), context));
            }),
            Map.entry(SERVICE_CREDENTIAL_CREATE, (NodeHandler) (input, context) -> {
                ServiceCredentialCreateRequest request = read(input, ServiceCredentialCreateRequest.class);
                return mapper.valueToTree(serviceCredentials.create(context,
                    request.instanceNodeId(), request.identityNodeId(), request.expiresAt()));
            }),
            Map.entry(SERVICE_CREDENTIAL_ROTATE, (NodeHandler) (input, context) -> {
                CredentialRevisionRequest request = read(input, CredentialRevisionRequest.class);
                return mapper.valueToTree(serviceCredentials.rotate(context,
                    request.credentialId(), request.expectedRevision()));
            }),
            Map.entry(SERVICE_CREDENTIAL_SUSPEND, (NodeHandler) (input, context) -> {
                CredentialRevisionRequest request = read(input, CredentialRevisionRequest.class);
                return mapper.valueToTree(serviceCredentials.suspend(context,
                    request.credentialId(), request.expectedRevision()));
            }),
            Map.entry(SERVICE_CREDENTIAL_RESUME, (NodeHandler) (input, context) -> {
                CredentialRevisionRequest request = read(input, CredentialRevisionRequest.class);
                return mapper.valueToTree(serviceCredentials.resume(context,
                    request.credentialId(), request.expectedRevision()));
            }),
            Map.entry(SERVICE_CREDENTIAL_REVOKE, (NodeHandler) (input, context) -> {
                CredentialRevisionRequest request = read(input, CredentialRevisionRequest.class);
                return mapper.valueToTree(serviceCredentials.revoke(context,
                    request.credentialId(), request.expectedRevision()));
            }),
            Map.entry(SERVICE_CREDENTIAL_GET, (NodeHandler) (input, context) -> {
                administrators.requireHumanAdministrator(context);
                CredentialIdRequest request = read(input, CredentialIdRequest.class);
                return mapper.valueToTree(serviceCredentials.get(request.credentialId()));
            }),
            Map.entry(OAUTH_CLIENT_CREATE, (NodeHandler) (input, context) ->
                mapper.valueToTree(oauthClients.create(context,
                    read(input, OAuthClientDtos.CreateRequest.class)))),
            Map.entry(OAUTH_CLIENT_LIST, (NodeHandler) (input, context) ->
                mapper.valueToTree(oauthClients.list(context))),
            Map.entry(OAUTH_CLIENT_ROTATE, (NodeHandler) (input, context) -> {
                ClientRevisionRequest request = read(input, ClientRevisionRequest.class);
                return mapper.valueToTree(oauthClients.rotateSecret(context,
                    request.clientRecordId(), request.expectedRevision()));
            }),
            Map.entry(OAUTH_CLIENT_REVOKE, (NodeHandler) (input, context) -> {
                ClientRevisionRequest request = read(input, ClientRevisionRequest.class);
                return mapper.valueToTree(oauthClients.revoke(context,
                    request.clientRecordId(), request.expectedRevision()));
            }),
            Map.entry(HUMAN_PASSWORD_CHANGE, (NodeHandler) (input, context) -> {
                PasswordChangeRequest request = read(input, PasswordChangeRequest.class);
                humanIdentities.changePassword(context, request.currentPassword(), request.newPassword());
                return mapper.valueToTree(new PasswordChangeResponse("PASSWORD_CHANGED"));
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
        return List.of(LIST_PENDING, REVIEW, REVIEW_BATCH, REVOKE, GET_REVIEW, APP_SUSPEND, APP_RESUME,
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

    /** 将 Gate 入参 JsonNode 映射为强类型 record。 */
    private <T> T read(JsonNode input, Class<T> type) {
        try {
            return mapper.treeToValue(input, type);
        } catch (Exception exception) {
            throw new IllegalArgumentException("Invalid input for " + type.getSimpleName(), exception);
        }
    }

    private record SubmitRequest(String actionId, String manifestVersion) {}

    private record SubmitPackRequest(String packId, String manifestVersion) {}

    private record ListPendingRequest(UUID appNodeId, int page, int size) {}

    private record ReviewRequest(UUID requestRelationId, String decision, String reason) {}

    private record ReviewBatchRequest(List<UUID> requestRelationIds, String decision, String reason) {}

    private record RevokeGrantRequest(UUID grantRelationId, long expectedRevision) {}

    private record GetReviewRequest(UUID requestRelationId) {}

    private record AppSuspendRequest(UUID appNodeId, String reason) {}

    private record AppResumeRequest(UUID suspensionRelationId, long expectedRevision) {}

    /** 审计分页查询入参；过滤条件经 {@link #toFilter()} 转为仓储过滤器。 */
    private record AuditReadRequest(
        UUID targetNodeId,
        String actionId,
        String decision,
        String reasonCode,
        OffsetDateTime evaluatedFrom,
        OffsetDateTime evaluatedUntil,
        UUID correlationId,
        int page,
        int size
    ) {
        AuthorizationDecisionAuditRepository.AuditFilter toFilter() {
            return new AuthorizationDecisionAuditRepository.AuditFilter(
                targetNodeId, actionId, decision, reasonCode,
                evaluatedFrom, evaluatedUntil, correlationId);
        }
    }

    private record RoleCreateRequest(String name, String description) {}

    private record RoleAssignRequest(UUID humanNodeId, UUID roleNodeId, OffsetDateTime validUntil) {}

    private record RoleGrantRequest(UUID roleNodeId, String action, OffsetDateTime validUntil) {}

    private record MembershipRevisionRequest(UUID membershipId, long expectedRevision) {}

    private record PermissionRevisionRequest(UUID permissionId, long expectedRevision) {}

    private record MembershipIdRequest(UUID membershipId) {}

    private record PermissionIdRequest(UUID permissionId) {}

    private record ServiceCredentialCreateRequest(
        UUID instanceNodeId, UUID identityNodeId, OffsetDateTime expiresAt) {}

    private record CredentialRevisionRequest(UUID credentialId, long expectedRevision) {}

    private record CredentialIdRequest(UUID credentialId) {}

    private record ClientRevisionRequest(UUID clientRecordId, long expectedRevision) {}

    private record PasswordChangeRequest(String currentPassword, String newPassword) {}

    private record PasswordChangeResponse(String status) {}
}
