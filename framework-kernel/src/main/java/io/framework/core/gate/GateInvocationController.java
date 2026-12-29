package io.framework.core.gate;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/gate")
public class GateInvocationController {
    private final GateDispatcher dispatcher;

    public GateInvocationController(GateDispatcher dispatcher) {
        this.dispatcher = dispatcher;
    }

    @PostMapping(
            value = "/invoke",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public JsonNode invoke(
            @RequestHeader(value = "Authorization", required = false) String serviceAuthorization,
            @RequestHeader(value = "X-Human-Authorization", required = false)
                    String humanAuthorization,
            @RequestHeader(value = "X-Delegated-Human-Authorization", required = false)
                    String delegatedHumanAssertion,
            @RequestHeader(value = "X-Correlation-ID", required = false)
                    String requestedCorrelationId,
            @Valid @RequestBody InvocationBody body,
            HttpServletResponse response) {
        UUID correlationId = correlationId(requestedCorrelationId);
        response.setHeader("X-Correlation-ID", correlationId.toString());
        return dispatcher.dispatch(
                new InvocationRequest(
                        body.action(),
                        body.input(),
                        serviceAuthorization,
                        humanAuthorization,
                        delegatedHumanAssertion,
                        correlationId));
    }

    private UUID correlationId(String requested) {
        if (requested == null) return UUID.randomUUID();
        try {
            return UUID.fromString(requested);
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "X-Correlation-ID must be a UUID", exception);
        }
    }

    public record InvocationBody(@NotBlank String action, JsonNode input) {}
}
