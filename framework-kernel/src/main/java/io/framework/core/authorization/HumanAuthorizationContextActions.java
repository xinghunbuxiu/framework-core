package io.framework.core.authorization;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.node.NodeManifest;
import io.framework.api.node.SystemNodeContribution;
import io.framework.core.authorization.role.HumanAuthorizationFactsReader;
import io.framework.core.node.PlatformBootstrap;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Publishes a self-only read action; it cannot select another HUMAN or mutate policy. */
@Configuration(proxyBeanMethods = false)
public class HumanAuthorizationContextActions {
    public static final String ACTION = "auth.human.authorization-context";

    @Bean
    public SystemNodeContribution humanAuthorizationContext(
            HumanAuthorizationFactsReader reader, ObjectMapper mapper)
            throws JsonProcessingException {
        var entry =
                new NodeManifest.Entry(
                        ACTION,
                        NodeManifest.Exposure.EXTERNAL,
                        NodeManifest.Requirement.NOT_REQUIRED,
                        NodeManifest.Requirement.REQUIRED,
                        NodeManifest.Requirement.NOT_REQUIRED,
                        mapper.readTree("{\"type\":\"object\",\"additionalProperties\":false}"),
                        mapper.readTree(
                                """
                    {"type":"object","additionalProperties":false,
                     "required":["humanNodeId","platformAdministrator","roleIds"],
                     "properties":{"humanNodeId":{"type":"string","format":"uuid"},
                       "platformAdministrator":{"type":"boolean"},
                       "roleIds":{"type":"array","uniqueItems":true,
                         "items":{"type":"string","format":"uuid"}}}}
                    """));
        return new SystemNodeContribution(
                new NodeManifest("1", PlatformBootstrap.AUTH_NODE_ID, "SYS/AUTH", List.of(entry)),
                Map.of(ACTION, (input, context) -> mapper.valueToTree(reader.readCurrent(context))),
                List.of());
    }
}
