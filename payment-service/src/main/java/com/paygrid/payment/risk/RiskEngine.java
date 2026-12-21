package com.paygrid.payment.risk;

import java.util.List;
import java.util.Optional;

/**
 * Runs every rule, adds up the points and turns the total into a decision. Adding a rule means writing one small
 * class and listing it in RiskConfig; nothing else changes.
 */
public class RiskEngine {

    private final List<FraudRule> rules;
    private final RiskProperties props;

    public RiskEngine(List<FraudRule> rules, RiskProperties props) {
        this.rules = List.copyOf(rules);
        this.props = props;
    }

    public RiskResult evaluate(RiskContext ctx) {
        List<RuleHit> hits = rules.stream()
                .map(rule -> rule.evaluate(ctx))
                .flatMap(Optional::stream)
                .toList();
        int score = hits.stream().mapToInt(RuleHit::score).sum();
        RiskDecision decision = score >= props.declineScore() ? RiskDecision.DECLINE
                : score >= props.reviewScore() ? RiskDecision.REVIEW
                : RiskDecision.ALLOW;
        return new RiskResult(score, decision, hits);
    }
}
