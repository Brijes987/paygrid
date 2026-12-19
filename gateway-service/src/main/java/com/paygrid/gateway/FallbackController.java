package com.paygrid.gateway;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Map;

/** Answer used when a circuit is open or a service is unreachable. The caller can safely retry with the same Idempotency-Key. */
@RestController
public class FallbackController {

    @RequestMapping("/fallback/{service}")
    public ResponseEntity<Map<String, Object>> fallback(@PathVariable String service) {
        return ResponseEntity.status(503).body(Map.of(
                "code", "UPSTREAM_UNAVAILABLE",
                "message", service + " is temporarily unavailable. Retry shortly with the same Idempotency-Key.",
                "timestamp", Instant.now().toString()));
    }
}
