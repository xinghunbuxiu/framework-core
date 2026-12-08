package io.framework.core.gate;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/gate")
public class GateInvocationController {
    private final GateDispatcher dispatcher;

    public GateInvocationController(GateDispatcher dispatcher) {
        this.dispatcher = dispatcher;
    }

    @PostMapping(value = "/invoke", consumes = MediaType.APPLICATION_JSON_VALUE,
        produces = MediaType.APPLICATION_JSON_VALUE)
    public JsonNode invoke(
        @RequestHeader(value = "Authorization", required = false) String authorization,
        @Valid @RequestBody InvocationBody body
    ) {
        return dispatcher.dispatch(new InvocationRequest(body.action(), body.input(), authorization));
    }

    public record InvocationBody(@NotBlank String action, JsonNode input) {}
}
