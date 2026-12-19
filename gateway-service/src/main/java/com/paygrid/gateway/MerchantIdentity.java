package com.paygrid.gateway;

import java.util.UUID;

/** What the gateway needs to know about the caller, as returned by merchant-service. */
public record MerchantIdentity(UUID id, String name, String status, int rateLimitPerSec) {
    public boolean active() { return "ACTIVE".equals(status); }
}
