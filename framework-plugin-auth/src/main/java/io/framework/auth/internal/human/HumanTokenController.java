package io.framework.auth.internal.human;

import io.framework.api.security.AuthenticationEvents;
import io.framework.api.security.CorrelationContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/auth/human")
public class HumanTokenController {
    private final HumanInteractiveLoginService interactiveLogin;
    private final HumanTokenService tokens;
    private final HumanLoginCaptchaService loginCaptcha;

    @Autowired(required = false)
    private AuthenticationEvents runtimeEvents;

    public HumanTokenController(
            HumanInteractiveLoginService interactiveLogin,
            HumanTokenService tokens,
            HumanLoginCaptchaService loginCaptcha) {
        this.interactiveLogin = interactiveLogin;
        this.tokens = tokens;
        this.loginCaptcha = loginCaptcha;
    }

    @PostMapping("/captcha")
    public ResponseEntity<HumanLoginCaptchaService.Challenge> captcha() {
        return ResponseEntity.ok()
                .cacheControl(org.springframework.http.CacheControl.noStore())
                .body(loginCaptcha.issue());
    }

    @PostMapping("/login")
    public HumanTokenService.TokenIssue login(@Valid @RequestBody LoginRequest request) {
        io.framework.api.auth.HumanPrincipal principal;
        try {
            principal =
                    interactiveLogin.authenticate(
                            request.identifier(),
                            request.password(),
                            request.captchaChallengeId(),
                            request.captchaAnswer());
        } catch (ResponseStatusException exception) {
            emitLogin(
                    AuthenticationEvents.Outcome.REJECTED,
                    "LOGIN_FAILED",
                    null,
                    exception.getStatusCode().value());
            throw exception;
        }
        HumanTokenService.TokenIssue issued = tokens.issue(principal);
        emitLogin(
                AuthenticationEvents.Outcome.SUCCEEDED,
                "LOGIN_OK",
                principal.humanIdentityNodeId(),
                HttpStatus.OK.value());
        return issued;
    }

    @PostMapping("/login/{method}")
    public HumanTokenService.TokenIssue loginMethod(
            @org.springframework.web.bind.annotation.PathVariable String method,
            @Valid @RequestBody MethodLoginRequest request) {
        io.framework.api.auth.HumanPrincipal principal;
        try {
            principal =
                    interactiveLogin.authenticate(
                            method,
                            new io.framework.api.auth.HumanLoginMethod.Attempt(
                                    request.identifier(), request.proof()),
                            request.captchaChallengeId(),
                            request.captchaAnswer());
        } catch (ResponseStatusException rejected) {
            emitLogin(
                    AuthenticationEvents.Outcome.REJECTED,
                    "LOGIN_FAILED",
                    null,
                    rejected.getStatusCode().value());
            throw rejected;
        }
        var issued = tokens.issue(principal);
        emitLogin(
                AuthenticationEvents.Outcome.SUCCEEDED,
                "LOGIN_OK",
                principal.humanIdentityNodeId(),
                HttpStatus.OK.value());
        return issued;
    }

    @PostMapping("/refresh")
    public HumanTokenService.TokenIssue refresh(@Valid @RequestBody RefreshRequest request) {
        return tokens.refresh(request.refreshToken());
    }

    @PostMapping("/logout")
    public void logout(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        var context = tokens.validate(requireHumanBearer(authorization));
        tokens.revokeSession(context);
    }

    /** Strict self-session read for Apps; it never grants access to business resources. */
    @GetMapping("/session")
    public ResponseEntity<HumanTokenService.HumanSessionInfo> session(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(tokens.currentSession(requireHumanBearer(authorization)));
    }

    private String requireHumanBearer(String authorization) {
        if (authorization == null
                || !authorization.startsWith("Bearer ")
                || authorization.substring(7).isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED, "HUMAN bearer token is required");
        }
        return authorization;
    }

    private void emitLogin(
            AuthenticationEvents.Outcome outcome,
            String reasonCode,
            java.util.UUID humanNodeId,
            Integer httpStatus) {
        if (runtimeEvents == null) return;
        runtimeEvents.recordAuthEvent(
                CorrelationContext.current(),
                "AUTH",
                "HUMAN_LOGIN",
                outcome,
                reasonCode,
                humanNodeId,
                null,
                httpStatus);
    }

    public record LoginRequest(
            @NotBlank String identifier,
            @NotBlank String password,
            @NotBlank String captchaChallengeId,
            @NotBlank String captchaAnswer) {}

    public record RefreshRequest(@NotBlank String refreshToken) {}

    public record MethodLoginRequest(
            @NotBlank String identifier,
            @NotBlank String proof,
            @NotBlank String captchaChallengeId,
            @NotBlank String captchaAnswer) {}
}
