package io.framework.core.auth.service;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/auth/service")
public class ServiceTokenController {
    private final ServiceTokenService tokens;
    public ServiceTokenController(ServiceTokenService tokens) { this.tokens = tokens; }

    @PostMapping("/token")
    public ServiceTokenService.TokenIssue issue(@Valid @RequestBody TokenRequest request) {
        return tokens.issue(request.clientId(), request.clientSecret());
    }

    public record TokenRequest(@NotBlank String clientId, @NotBlank String clientSecret) {}
}
