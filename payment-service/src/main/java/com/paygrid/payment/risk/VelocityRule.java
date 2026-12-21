package com.paygrid.payment.risk;

import java.util.Optional;

/** Too many payments from one merchant in the last minute: card testing, or a runaway script. */
public class VelocityRule implements FraudRule {

    public static final String CODE = "VELOCITY";
    public static final int SCORE = 60;

    private final RiskProperties props;

    public VelocityRule(RiskProperties props) {
        this.props = props;
    }

    @Override
    public Optional<RuleHit> evaluate(RiskContext ctx) {
        if (ctx.createdLastMinute() >= props.maxCreatedPerMinute()) {
            return Optional.of(new RuleHit(CODE, SCORE,
                    ctx.createdLastMinute() + " payments created in the last minute"));
        }
        return Optional.empty();
    }
}
