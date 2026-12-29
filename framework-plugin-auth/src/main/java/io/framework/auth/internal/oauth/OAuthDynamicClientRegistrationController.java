package io.framework.auth.internal.oauth;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Public RFC 7591 endpoint; bean is absent unless the deployment explicitly enables DCR. */
@RestController
@ConditionalOnProperty(
        prefix = "framework.auth.oauth.dynamic-registration",
        name = "enabled",
        havingValue = "true")
public class OAuthDynamicClientRegistrationController {
    private final OAuthDynamicClientRegistrationService registrations;

    public OAuthDynamicClientRegistrationController(
            OAuthDynamicClientRegistrationService registrations) {
        this.registrations = registrations;
    }

    @PostMapping(
            value = "/register",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<OAuthDynamicClientRegistrationDtos.RegistrationResponse> register(
            @RequestBody OAuthDynamicClientRegistrationDtos.RegistrationRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.PRAGMA, "no-cache")
                .body(registrations.register(request));
    }

    @ExceptionHandler(OAuthDynamicClientRegistrationException.class)
    public ResponseEntity<OAuthDynamicClientRegistrationDtos.ErrorResponse> registrationError(
            OAuthDynamicClientRegistrationException exception) {
        return error(exception.status(), exception.error(), exception.getMessage());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<OAuthDynamicClientRegistrationDtos.ErrorResponse> malformedJson() {
        return error(
                HttpStatus.BAD_REQUEST,
                OAuthDynamicRegistrationCodes.ERROR_INVALID_CLIENT_METADATA,
                "Registration metadata must be valid JSON");
    }

    private ResponseEntity<OAuthDynamicClientRegistrationDtos.ErrorResponse> error(
            HttpStatus status, String code, String description) {
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_JSON)
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.PRAGMA, "no-cache")
                .body(new OAuthDynamicClientRegistrationDtos.ErrorResponse(code, description));
    }
}
