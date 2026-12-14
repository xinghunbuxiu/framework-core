package io.framework.core.auth.human;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/auth/human")
public class HumanTokenController {
    private final HumanIdentityService identities;
    private final HumanTokenService tokens;

    public HumanTokenController(HumanIdentityService identities, HumanTokenService tokens) {
        this.identities = identities;
        this.tokens = tokens;
    }

    @PostMapping("/login")
    public HumanTokenService.TokenIssue login(@Valid @RequestBody LoginRequest request) {
        return tokens.issue(identities.authenticatePassword(request.identifier(), request.password()));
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
        tokens.revokeSession((String) context.attributes().get("sessionId"));
    }

    public record LoginRequest(@NotBlank String identifier, @NotBlank String password) {}
    public record RefreshRequest(@NotBlank String refreshToken) {}
}
