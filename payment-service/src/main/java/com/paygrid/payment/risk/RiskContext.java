package com.paygrid.payment.risk;

import java.util.UUID;

/** Everything the rules may look at. Built from the database by RiskService; plain data so rules are unit-testable. */
public record RiskContext(UUID merchantId, long amount, String currency,
                          int createdLastMinute, int historySize, double historyAverage) {
}
