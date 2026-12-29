package io.framework.core.observability.web;

import static org.assertj.core.api.Assertions.assertThat;

import io.framework.api.security.CorrelationContext;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class CorrelationIdFilterTest {
    private final CorrelationIdFilter filter = new CorrelationIdFilter();

    @AfterEach
    void clearContext() {
        assertThat(CorrelationContext.current()).isNull();
    }

    @Test
    void generatesAndReturnsCorrelationIdWhenHeaderIsAbsent() throws Exception {
        var request = new MockHttpServletRequest("GET", "/health");
        var response = new MockHttpServletResponse();
        AtomicReference<UUID> observed = new AtomicReference<>();

        filter.doFilter(
                request,
                response,
                (req, res) -> {
                    observed.set(CorrelationContext.current());
                    assertThat(req.getAttribute(CorrelationContext.REQUEST_ATTRIBUTE))
                            .isEqualTo(observed.get());
                });

        assertThat(observed.get()).isNotNull();
        assertThat(response.getHeader(CorrelationIdFilter.HEADER_NAME))
                .isEqualTo(observed.get().toString());
        assertThat(CorrelationContext.current()).isNull();
    }

    @Test
    void preservesAValidCallerCorrelationId() throws Exception {
        UUID expected = UUID.randomUUID();
        var request = new MockHttpServletRequest("POST", "/gate/invoke");
        request.addHeader(CorrelationIdFilter.HEADER_NAME, expected.toString());
        var response = new MockHttpServletResponse();

        filter.doFilter(
                request,
                response,
                (req, res) -> assertThat(CorrelationContext.current()).isEqualTo(expected));

        assertThat(response.getHeader(CorrelationIdFilter.HEADER_NAME))
                .isEqualTo(expected.toString());
        assertThat(CorrelationContext.current()).isNull();
    }

    @Test
    void rejectsMalformedCorrelationIdBeforeDispatch() throws Exception {
        var request = new MockHttpServletRequest("POST", "/gate/invoke");
        request.addHeader(CorrelationIdFilter.HEADER_NAME, "not-a-uuid");
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(400);
        assertThat(chain.getRequest()).isNull();
        assertThat(CorrelationContext.current()).isNull();
    }

    @Test
    void clearsContextWhenDownstreamThrows() {
        var request = new MockHttpServletRequest("GET", "/health");
        var response = new MockHttpServletResponse();

        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () ->
                                filter.doFilter(
                                        request,
                                        response,
                                        (req, res) -> {
                                            assertThat(CorrelationContext.current()).isNotNull();
                                            throw new jakarta.servlet.ServletException(
                                                    "test failure");
                                        }))
                .isInstanceOf(jakarta.servlet.ServletException.class);

        assertThat(CorrelationContext.current()).isNull();
    }
}
