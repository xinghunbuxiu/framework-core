package io.framework.auth.internal.human;

import io.framework.api.auth.HumanLoginMethod;
import io.framework.api.auth.HumanPrincipal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Discovers explicitly deployed login methods; no provider-name branches or credential fallback.
 */
@Component
public final class HumanLoginMethods {
    private final Map<String, HumanLoginMethod> methods;

    public HumanLoginMethods(List<HumanLoginMethod> providers) {
        Map<String, HumanLoginMethod> index = new LinkedHashMap<>();
        for (HumanLoginMethod provider : providers) {
            String id = provider.methodId();
            if (id == null || !id.matches("[a-z][a-z0-9-]{0,63}"))
                throw new IllegalArgumentException("Invalid login method ID");
            if (index.putIfAbsent(id, provider) != null)
                throw new IllegalArgumentException("Duplicate login method ID: " + id);
        }
        methods = Map.copyOf(index);
    }

    public HumanPrincipal authenticate(String method, HumanLoginMethod.Attempt attempt) {
        if (attempt == null
                || attempt.identifier() == null
                || attempt.identifier().isBlank()
                || attempt.identifier().length() > 254
                || attempt.proof() == null
                || attempt.proof().isBlank()
                || attempt.proof().length() > 8192)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Login attempt is invalid");
        HumanLoginMethod provider = methods.get(method);
        if (provider == null)
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED, "Login method is unavailable");
        HumanPrincipal principal = provider.authenticate(attempt);
        if (principal == null
                || principal.humanIdentityNodeId() == null
                || principal.credentialId() == null)
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED, "Login did not verify a current identity");
        return principal;
    }
}
