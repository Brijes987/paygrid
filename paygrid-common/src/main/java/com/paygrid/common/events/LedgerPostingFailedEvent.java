package com.paygrid.common.events;

import java.util.UUID;

/** Published by ledger-service when it permanently rejects a capture. Triggers the compensating refund. */
public record LedgerPostingFailedEvent(UUID paymentId, UUID merchantId, String reason) {}
