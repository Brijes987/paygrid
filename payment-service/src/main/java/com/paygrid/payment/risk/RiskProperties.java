package com.paygrid.payment.risk;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Fraud rule thresholds. Amounts are minor units.
 *
 * @param highAmount         a single payment at or above this is suspicious
 * @param maxCreatedPerMinute this many payments created by one merchant within a minute is suspicious
 * @param spikeMultiplier    a payment this many times the merchant's recent average is suspicious
 * @param spikeMinHistory    the spike rule stays silent until the merchant has this many earlier payments
 * @param reviewScore        total score at or above this: allowed, but flagged REVIEW
 * @param declineScore       total score at or above this: authorization is declined
 */
@ConfigurationProperties(prefix = "paygrid.risk")
public record RiskProperties(
        @DefaultValue("5000000") long highAmount,
        @DefaultValue("30") int maxCreatedPerMinute,
        @DefaultValue("10") double spikeMultiplier,
        @DefaultValue("5") int spikeMinHistory,
        @DefaultValue("40") int reviewScore,
        @DefaultValue("70") int declineScore) {
}
