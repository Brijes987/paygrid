package com.paygrid.settlement;

/**
 * MATCHED            the bank paid exactly what we sent
 * AMOUNT_MISMATCH    the bank paid a different amount (or currency) than we sent
 * MISSING_IN_BANK    we sent a payout that is not on the statement (still in transit, or lost)
 * UNKNOWN_IN_BANK    the statement shows a transfer we have no payout for: money left the bank that we never ordered
 * DUPLICATE_IN_BANK  the bank paid the same payout more than once
 */
public enum ItemType {
    MATCHED, AMOUNT_MISMATCH, MISSING_IN_BANK, UNKNOWN_IN_BANK, DUPLICATE_IN_BANK
}
