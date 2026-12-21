package com.paygrid.settlement;

/**
 * PENDING  created, money not yet moved in the ledger
 * BOOKED   the ledger has moved the money out of the merchant's payable account
 * SENT     included in a payout file handed to the bank
 * SETTLED  the bank statement confirmed it (set by reconciliation)
 * FAILED   the ledger refused it for good (for example: not enough funds)
 */
public enum PayoutStatus {
    PENDING, BOOKED, SENT, SETTLED, FAILED
}
