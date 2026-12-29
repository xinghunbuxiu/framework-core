package io.framework.core.observability.web;

import io.framework.api.security.CorrelationContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Establishes one validated correlation identifier for every HTTP request. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 5)
public class CorrelationIdFilter extends OncePerRequestFilter {
    public static final String HEADER_NAME = "X-Correlation-ID";

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        final UUID correlationId;
        String supplied = request.getHeader(HEADER_NAME);
        try {
            correlationId =
                    supplied == null || supplied.isBlank()
                            ? UUID.randomUUID()
                            : UUID.fromString(supplied);
        } catch (IllegalArgumentException exception) {
            response.sendError(HttpStatus.BAD_REQUEST.value(), HEADER_NAME + " must be a UUID");
            return;
        }

        request.setAttribute(CorrelationContext.REQUEST_ATTRIBUTE, correlationId);
        response.setHeader(HEADER_NAME, correlationId.toString());
        CorrelationContext.bind(correlationId);
        try {
            filterChain.doFilter(request, response);
        } finally {
            CorrelationContext.clear();
        }
    }
}
