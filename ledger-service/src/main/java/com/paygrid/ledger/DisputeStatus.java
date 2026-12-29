package com.paygrid.ledger;

/** NEEDS_RESPONSE: the merchant may send evidence. UNDER_REVIEW: evidence is in. WON / LOST: closed. */
public enum DisputeStatus {
    NEEDS_RESPONSE, UNDER_REVIEW, WON, LOST;

    public boolean isOpen() { return this == NEEDS_RESPONSE || this == UNDER_REVIEW; }
}
