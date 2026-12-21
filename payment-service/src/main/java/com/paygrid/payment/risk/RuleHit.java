package com.paygrid.payment.risk;

/** One rule that fired: a stable code, how many points it adds, and a human-readable detail. */
public record RuleHit(String code, int score, String detail) {
}
