package com.paygrid.ledger;

/** Platform fee in basis points (1 bp = 0.01%), rounded half-up, integer arithmetic only. */
public final class FeeCalculator {
    private FeeCalculator() {}

    public static long fee(long amount, int bps) {
        return (Math.multiplyExact(amount, (long) bps) + 5_000L) / 10_000L;
    }
}
