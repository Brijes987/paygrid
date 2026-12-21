package com.paygrid.payment.risk;

import java.util.Optional;

public class HighAmountRule implements FraudRule {

    public static final String CODE = "HIGH_AMOUNT";
    public static final int SCORE = 40;

    private final RiskProperties props;

    public HighAmountRule(RiskProperties props) {
        this.props = props;
    }

    @Override
    public Optional<RuleHit> evaluate(RiskContext ctx) {
        if (ctx.amount() >= props.highAmount()) {
            return Optional.of(new RuleHit(CODE, SCORE,
                    "amount " + ctx.amount() + " is at or above " + props.highAmount()));
        }
        return Optional.empty();
    }
}
