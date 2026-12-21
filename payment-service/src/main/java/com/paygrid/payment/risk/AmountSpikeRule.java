package com.paygrid.payment.risk;

import java.util.Optional;

/** A payment far larger than what this merchant normally processes. Needs some history to mean anything. */
public class AmountSpikeRule implements FraudRule {

    public static final String CODE = "AMOUNT_SPIKE";
    public static final int SCORE = 35;

    private final RiskProperties props;

    public AmountSpikeRule(RiskProperties props) {
        this.props = props;
    }

    @Override
    public Optional<RuleHit> evaluate(RiskContext ctx) {
        if (ctx.historySize() < props.spikeMinHistory() || ctx.historyAverage() <= 0) {
            return Optional.empty();
        }
        if (ctx.amount() > props.spikeMultiplier() * ctx.historyAverage()) {
            return Optional.of(new RuleHit(CODE, SCORE,
                    "amount " + ctx.amount() + " is more than " + props.spikeMultiplier()
                            + "x the recent average " + Math.round(ctx.historyAverage())));
        }
        return Optional.empty();
    }
}
