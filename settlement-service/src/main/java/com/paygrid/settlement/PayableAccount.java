package com.paygrid.settlement;

import java.util.UUID;

/** A merchant the ledger says we owe money to, as returned by GET /api/v1/ledger/accounts/payable. */
public record PayableAccount(UUID accountId, UUID merchantId, String currency, long balance) {
}
