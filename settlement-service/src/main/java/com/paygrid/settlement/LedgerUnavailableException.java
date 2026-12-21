package com.paygrid.settlement;

/** The ledger could not be reached or failed (5xx, timeout). Temporary: the batch step retries, then leaves the payout for the next run. */
public class LedgerUnavailableException extends RuntimeException {
    public LedgerUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
