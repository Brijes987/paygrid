package com.paygrid.payment.risk;

import java.util.Optional;

/** One independent check. Returns a hit when the payment looks suspicious on this particular dimension. */
public interface FraudRule {
    Optional<RuleHit> evaluate(RiskContext ctx);
}
