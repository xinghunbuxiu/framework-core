package io.framework.core.auth.human;

import io.framework.core.observability.RuntimeEventRecorder;
import io.framework.core.observability.context.CorrelationContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/auth/human")
public class HumanTokenController {
    private final HumanIdentityService identities;
    private final HumanTokenService tokens;
    @Autowired(required = false)
    private RuntimeEventRecorder runtimeEvents;

    public HumanTokenController(HumanIdentityService identities, HumanTokenService tokens) {
        this.identities = identities;
        this.tokens = tokens;
    }

    @PostMapping("/login")
    public HumanTokenService.TokenIssue login(@Valid @RequestBody LoginRequest request) {
        HumanCredentialDtos.HumanPrincipal principal;
        try {
            principal = identities.authenticatePassword(request.identifier(), request.password());
        } catch (ResponseStatusException exception) {
            emitLogin(RuntimeEventRecorder.Outcome.REJECTED, "LOGIN_FAILED",
                null, exception.getStatusCode().value());
            throw exception;
        }
        HumanTokenService.TokenIssue issued = tokens.issue(principal);
        emitLogin(RuntimeEventRecorder.Outcome.SUCCEEDED, "LOGIN_OK",
            principal.humanIdentityNodeId(), HttpStatus.OK.value());
        return issued;
    }

    @PostMapping("/refresh")
    public HumanTokenService.TokenIssue refresh(@Valid @RequestBody RefreshRequest request) {
        return tokens.refresh(request.refreshToken());
    }

    @PostMapping("/logout")
    public void logout(@RequestHeader(value = "Authorization", required = false) String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ")) {
            throw new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.UNAUTHORIZED, "HUMAN bearer token is required");
        }
        var context = tokens.validate(authorization);
        tokens.revokeSession(context);
    }

    private void emitLogin(RuntimeEventRecorder.Outcome outcome, String reasonCode,
                           java.util.UUID humanNodeId, Integer httpStatus) {
        if (runtimeEvents == null) return;
        runtimeEvents.recordAuthEvent(CorrelationContext.current(), "AUTH", "HUMAN_LOGIN",
            outcome, reasonCode, humanNodeId, null, httpStatus);
    }

    public record LoginRequest(@NotBlank String identifier, @NotBlank String password) {}
    public record RefreshRequest(@NotBlank String refreshToken) {}
}
