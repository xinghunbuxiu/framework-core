package io.framework.auth.internal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.node.NodeHandler;
import io.framework.api.node.NodeManifest;
import io.framework.api.node.PlatformNodes;
import io.framework.api.node.SystemNodeContribution;
import io.framework.auth.internal.human.HumanIdentityService;
import io.framework.auth.internal.oauth.OAuthClientDtos;
import io.framework.auth.internal.oauth.OAuthClientService;
import io.framework.auth.internal.service.ServiceCredentialService;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Authentication-owned management actions; the platform aggregates them with authorization
 * declarations.
 */
@Configuration(proxyBeanMethods = false)
public class AuthenticationActions {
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

    private final ServiceCredentialService serviceCredentials;
    private final OAuthClientService oauthClients;
    private final HumanIdentityService humanIdentities;
    private final ObjectMapper mapper;
    private final io.framework.api.security.PlatformAdministration administrators;

    public AuthenticationActions(
            ServiceCredentialService serviceCredentials,
            OAuthClientService oauthClients,
            HumanIdentityService humanIdentities,
            ObjectMapper mapper,
            io.framework.api.security.PlatformAdministration administrators) {
        this.serviceCredentials = serviceCredentials;
        this.oauthClients = oauthClients;
        this.humanIdentities = humanIdentities;
        this.mapper = mapper;
        this.administrators = administrators;
    }

    @Bean
    public SystemNodeContribution authenticationGateContribution() {
        List<NodeManifest.Entry> entries =
                List.of(
                        entry(
                                SERVICE_CREDENTIAL_CREATE,
                                NodeManifest.Requirement.NOT_REQUIRED,
                                NodeManifest.Requirement.REQUIRED,
                                NodeManifest.Requirement.REQUIRED,
                                """
                {"type":"object","additionalProperties":false,
                 "required":["instanceNodeId","identityNodeId"],
                 "properties":{"instanceNodeId":{"type":"string","format":"uuid"},
                               "identityNodeId":{"type":"string","format":"uuid"},
                               "expiresAt":{"type":"string","format":"date-time"}}}
                """),
                        entry(
                                SERVICE_CREDENTIAL_ROTATE,
                                NodeManifest.Requirement.NOT_REQUIRED,
                                NodeManifest.Requirement.REQUIRED,
                                NodeManifest.Requirement.REQUIRED,
                                """
                {"type":"object","additionalProperties":false,
                 "required":["credentialId","expectedRevision"],
                 "properties":{"credentialId":{"type":"string","format":"uuid"},
                               "expectedRevision":{"type":"integer","minimum":1}}}
                """),
                        entry(
                                SERVICE_CREDENTIAL_SUSPEND,
                                NodeManifest.Requirement.NOT_REQUIRED,
                                NodeManifest.Requirement.REQUIRED,
                                NodeManifest.Requirement.REQUIRED,
                                """
                {"type":"object","additionalProperties":false,
                 "required":["credentialId","expectedRevision"],
                 "properties":{"credentialId":{"type":"string","format":"uuid"},
                               "expectedRevision":{"type":"integer","minimum":1}}}
                """),
                        entry(
                                SERVICE_CREDENTIAL_RESUME,
                                NodeManifest.Requirement.NOT_REQUIRED,
                                NodeManifest.Requirement.REQUIRED,
                                NodeManifest.Requirement.REQUIRED,
                                """
                {"type":"object","additionalProperties":false,
                 "required":["credentialId","expectedRevision"],
                 "properties":{"credentialId":{"type":"string","format":"uuid"},
                               "expectedRevision":{"type":"integer","minimum":1}}}
                """),
                        entry(
                                SERVICE_CREDENTIAL_REVOKE,
                                NodeManifest.Requirement.NOT_REQUIRED,
                                NodeManifest.Requirement.REQUIRED,
                                NodeManifest.Requirement.REQUIRED,
                                """
                {"type":"object","additionalProperties":false,
                 "required":["credentialId","expectedRevision"],
                 "properties":{"credentialId":{"type":"string","format":"uuid"},
                               "expectedRevision":{"type":"integer","minimum":1}}}
                """),
                        entry(
                                SERVICE_CREDENTIAL_GET,
                                NodeManifest.Requirement.NOT_REQUIRED,
                                NodeManifest.Requirement.REQUIRED,
                                NodeManifest.Requirement.REQUIRED,
                                """
                {"type":"object","additionalProperties":false,
                 "required":["credentialId"],
                 "properties":{"credentialId":{"type":"string","format":"uuid"}}}
                """),
                        entry(
                                OAUTH_CLIENT_CREATE,
                                NodeManifest.Requirement.NOT_REQUIRED,
                                NodeManifest.Requirement.REQUIRED,
                                NodeManifest.Requirement.REQUIRED,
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
                        entry(
                                OAUTH_CLIENT_LIST,
                                NodeManifest.Requirement.NOT_REQUIRED,
                                NodeManifest.Requirement.REQUIRED,
                                NodeManifest.Requirement.REQUIRED,
                                "{\"type\":\"object\",\"additionalProperties\":false}",
                                // Client Service 返回列表，Gate 的声明必须与真实结果一致，否则读取完成后仍被判 400。
                                "{\"type\":\"array\",\"items\":{\"type\":\"object\"}}"),
                        entry(
                                OAUTH_CLIENT_ROTATE,
                                NodeManifest.Requirement.NOT_REQUIRED,
                                NodeManifest.Requirement.REQUIRED,
                                NodeManifest.Requirement.REQUIRED,
                                """
                {"type":"object","additionalProperties":false,
                 "required":["clientRecordId","expectedRevision"],
                 "properties":{"clientRecordId":{"type":"string","format":"uuid"},
                               "expectedRevision":{"type":"integer","minimum":1}}}
                """),
                        entry(
                                OAUTH_CLIENT_REVOKE,
                                NodeManifest.Requirement.NOT_REQUIRED,
                                NodeManifest.Requirement.REQUIRED,
                                NodeManifest.Requirement.REQUIRED,
                                """
                {"type":"object","additionalProperties":false,
                 "required":["clientRecordId","expectedRevision"],
                 "properties":{"clientRecordId":{"type":"string","format":"uuid"},
                               "expectedRevision":{"type":"integer","minimum":1}}}
                """),
                        entry(
                                HUMAN_PASSWORD_CHANGE,
                                NodeManifest.Requirement.NOT_REQUIRED,
                                NodeManifest.Requirement.REQUIRED,
                                NodeManifest.Requirement.NOT_REQUIRED,
                                """
                {"type":"object","additionalProperties":false,
                 "required":["currentPassword","newPassword"],
                 "properties":{
                   "currentPassword":{"type":"string","minLength":1,"maxLength":256},
                   "newPassword":{"type":"string","minLength":10,"maxLength":256}}}
                """));
        Map<String, NodeHandler> handlers =
                Map.ofEntries(
                        Map.entry(
                                SERVICE_CREDENTIAL_CREATE,
                                (NodeHandler)
                                        (input, context) -> {
                                            ServiceCredentialCreateRequest request =
                                                    read(
                                                            input,
                                                            ServiceCredentialCreateRequest.class);
                                            return mapper.valueToTree(
                                                    serviceCredentials.create(
                                                            context,
                                                            request.instanceNodeId(),
                                                            request.identityNodeId(),
                                                            request.expiresAt()));
                                        }),
                        Map.entry(
                                SERVICE_CREDENTIAL_ROTATE,
                                (NodeHandler)
                                        (input, context) -> {
                                            CredentialRevisionRequest request =
                                                    read(input, CredentialRevisionRequest.class);
                                            return mapper.valueToTree(
                                                    serviceCredentials.rotate(
                                                            context,
                                                            request.credentialId(),
                                                            request.expectedRevision()));
                                        }),
                        Map.entry(
                                SERVICE_CREDENTIAL_SUSPEND,
                                (NodeHandler)
                                        (input, context) -> {
                                            CredentialRevisionRequest request =
                                                    read(input, CredentialRevisionRequest.class);
                                            return mapper.valueToTree(
                                                    serviceCredentials.suspend(
                                                            context,
                                                            request.credentialId(),
                                                            request.expectedRevision()));
                                        }),
                        Map.entry(
                                SERVICE_CREDENTIAL_RESUME,
                                (NodeHandler)
                                        (input, context) -> {
                                            CredentialRevisionRequest request =
                                                    read(input, CredentialRevisionRequest.class);
                                            return mapper.valueToTree(
                                                    serviceCredentials.resume(
                                                            context,
                                                            request.credentialId(),
                                                            request.expectedRevision()));
                                        }),
                        Map.entry(
                                SERVICE_CREDENTIAL_REVOKE,
                                (NodeHandler)
                                        (input, context) -> {
                                            CredentialRevisionRequest request =
                                                    read(input, CredentialRevisionRequest.class);
                                            return mapper.valueToTree(
                                                    serviceCredentials.revoke(
                                                            context,
                                                            request.credentialId(),
                                                            request.expectedRevision()));
                                        }),
                        Map.entry(
                                SERVICE_CREDENTIAL_GET,
                                (NodeHandler)
                                        (input, context) -> {
                                            administrators.requireHumanAdministrator(context);
                                            CredentialIdRequest request =
                                                    read(input, CredentialIdRequest.class);
                                            return mapper.valueToTree(
                                                    serviceCredentials.get(request.credentialId()));
                                        }),
                        Map.entry(
                                OAUTH_CLIENT_CREATE,
                                (NodeHandler)
                                        (input, context) ->
                                                mapper.valueToTree(
                                                        oauthClients.create(
                                                                context,
                                                                read(
                                                                        input,
                                                                        OAuthClientDtos
                                                                                .CreateRequest
                                                                                .class)))),
                        Map.entry(
                                OAUTH_CLIENT_LIST,
                                (NodeHandler)
                                        (input, context) ->
                                                mapper.valueToTree(oauthClients.list(context))),
                        Map.entry(
                                OAUTH_CLIENT_ROTATE,
                                (NodeHandler)
                                        (input, context) -> {
                                            ClientRevisionRequest request =
                                                    read(input, ClientRevisionRequest.class);
                                            return mapper.valueToTree(
                                                    oauthClients.rotateSecret(
                                                            context,
                                                            request.clientRecordId(),
                                                            request.expectedRevision()));
                                        }),
                        Map.entry(
                                OAUTH_CLIENT_REVOKE,
                                (NodeHandler)
                                        (input, context) -> {
                                            ClientRevisionRequest request =
                                                    read(input, ClientRevisionRequest.class);
                                            return mapper.valueToTree(
                                                    oauthClients.revoke(
                                                            context,
                                                            request.clientRecordId(),
                                                            request.expectedRevision()));
                                        }),
                        Map.entry(
                                HUMAN_PASSWORD_CHANGE,
                                (NodeHandler)
                                        (input, context) -> {
                                            PasswordChangeRequest request =
                                                    read(input, PasswordChangeRequest.class);
                                            humanIdentities.changePassword(
                                                    context,
                                                    request.currentPassword(),
                                                    request.newPassword());
                                            return mapper.valueToTree(
                                                    new PasswordChangeResponse("PASSWORD_CHANGED"));
                                        }));
        return new SystemNodeContribution(
                new NodeManifest("1", PlatformNodes.AUTH_NODE_ID, "SYS/AUTH", entries),
                handlers,
                List.of(
                        SERVICE_CREDENTIAL_CREATE,
                        SERVICE_CREDENTIAL_ROTATE,
                        SERVICE_CREDENTIAL_SUSPEND,
                        SERVICE_CREDENTIAL_RESUME,
                        SERVICE_CREDENTIAL_REVOKE,
                        SERVICE_CREDENTIAL_GET,
                        OAUTH_CLIENT_CREATE,
                        OAUTH_CLIENT_LIST,
                        OAUTH_CLIENT_ROTATE,
                        OAUTH_CLIENT_REVOKE));
    }

    private NodeManifest.Entry entry(
            String action,
            NodeManifest.Requirement client,
            NodeManifest.Requirement human,
            NodeManifest.Requirement authorization,
            String inputSchema) {
        return entry(action, client, human, authorization, inputSchema, "{\"type\":\"object\"}");
    }

    private NodeManifest.Entry entry(
            String action,
            NodeManifest.Requirement client,
            NodeManifest.Requirement human,
            NodeManifest.Requirement authorization,
            String inputSchema,
            String outputSchema) {
        return new NodeManifest.Entry(
                action,
                NodeManifest.Exposure.EXTERNAL,
                client,
                human,
                authorization,
                schema(inputSchema),
                schema(outputSchema));
    }

    private JsonNode schema(String value) {
        try {
            return mapper.readTree(value);
        } catch (Exception exception) {
            throw new IllegalStateException("Invalid built-in Auth Manifest schema", exception);
        }
    }

    private <T> T read(JsonNode input, Class<T> type) {
        try {
            return mapper.treeToValue(input, type);
        } catch (Exception exception) {
            throw new IllegalArgumentException(
                    "Invalid input for " + type.getSimpleName(), exception);
        }
    }

    private record ServiceCredentialCreateRequest(
            UUID instanceNodeId, UUID identityNodeId, OffsetDateTime expiresAt) {}

    private record CredentialRevisionRequest(UUID credentialId, long expectedRevision) {}

    private record CredentialIdRequest(UUID credentialId) {}

    private record ClientRevisionRequest(UUID clientRecordId, long expectedRevision) {}

    private record PasswordChangeRequest(String currentPassword, String newPassword) {}

    private record PasswordChangeResponse(String status) {}
}
