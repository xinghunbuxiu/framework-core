package io.framework.auth.internal.service;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/auth/service")
public class ServiceTokenController {
    private final ServiceTokenService tokens;

    public ServiceTokenController(ServiceTokenService tokens) {
        this.tokens = tokens;
    }

    @PostMapping("/token")
    public io.framework.api.security.ServiceAuthentication.TokenIssue issue(
            @Valid @RequestBody TokenRequest request) {
        return tokens.issue(request.clientId(), request.clientSecret());
    }

    public record TokenRequest(@NotBlank String clientId, @NotBlank String clientSecret) {}
}
