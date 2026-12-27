package com.paygrid.settlement;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param minPayout    a merchant owed less than this (minor units) is left for a later settlement
 * @param devEndpoints enables the fake bank-statement generator used for demos
 * @param internalToken shared secret sent to the ledger as X-Internal-Token; empty = not sent
 */
@ConfigurationProperties(prefix = "paygrid.settlement")
public record SettlementProperties(
        @DefaultValue("http://localhost:8083") String ledgerUrl,
        @DefaultValue("./data") String dataDir,
        @DefaultValue("100") long minPayout,
        @DefaultValue("1000") long retryBackoffMs,
        @DefaultValue("false") boolean devEndpoints,
        @DefaultValue("") String internalToken) {
}
