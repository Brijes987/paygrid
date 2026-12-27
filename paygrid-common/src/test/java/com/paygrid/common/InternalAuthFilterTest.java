package com.paygrid.common;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class InternalAuthFilterTest {

    private final InternalAuthFilter filter = new InternalAuthFilter("s3cret");

    private int run(String method, String uri, String token, AtomicInteger reached, MockHttpServletResponse res)
            throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest(method, uri);
        if (token != null) req.addHeader(InternalAuthFilter.HEADER, token);
        FilterChain chain = (rq, rs) -> reached.incrementAndGet();
        filter.doFilter(req, res, chain);
        return res.getStatus();
    }

    @Test
    void correctTokenPassesThrough() throws Exception {
        AtomicInteger reached = new AtomicInteger();
        MockHttpServletResponse res = new MockHttpServletResponse();
        assertThat(run("POST", "/api/v1/payments", "s3cret", reached, res)).isEqualTo(200);
        assertThat(reached.get()).isEqualTo(1);
    }

    @Test
    void missingOrWrongTokenIsRejectedBeforeTheController() throws Exception {
        for (String bad : new String[] {null, "", "wrong", "s3cret ", "S3CRET", "s3cre"}) {
            AtomicInteger reached = new AtomicInteger();
            MockHttpServletResponse res = new MockHttpServletResponse();
            assertThat(run("GET", "/api/v1/ledger/accounts", bad, reached, res)).as("token=%s", bad).isEqualTo(401);
            assertThat(reached.get()).isZero();
            assertThat(res.getContentAsString()).contains("INTERNAL_AUTH_REQUIRED");
        }
    }

    @Test
    void healthAndMetricsStayOpen() throws Exception {
        for (String uri : new String[] {"/actuator/health", "/actuator/prometheus", "/actuator/health/liveness"}) {
            AtomicInteger reached = new AtomicInteger();
            MockHttpServletResponse res = new MockHttpServletResponse();
            assertThat(run("GET", uri, null, reached, res)).as(uri).isEqualTo(200);
            assertThat(reached.get()).isEqualTo(1);
        }
    }

    @Test
    void lookAlikePathsAreNotExempt() throws Exception {
        AtomicInteger reached = new AtomicInteger();
        MockHttpServletResponse res = new MockHttpServletResponse();
        assertThat(run("GET", "/actuatorx/secret", null, reached, res)).isEqualTo(401);
        assertThat(reached.get()).isZero();
    }
}
