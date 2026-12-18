package com.paygrid.common.events;

import java.util.UUID;

/** Published by ledger-service after it booked a captured payment. */
public record LedgerPostedEvent(UUID paymentId, UUID merchantId, UUID ledgerTransactionId) {}
