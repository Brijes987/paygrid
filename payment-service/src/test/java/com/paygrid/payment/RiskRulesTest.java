package com.paygrid.payment;

import com.paygrid.payment.risk.*;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Pure unit tests: no Spring, no database. The rules only look at the RiskContext they are given. */
class RiskRulesTest {

    private final RiskProperties props = new RiskProperties(5_000_000, 30, 10, 5, 40, 70);
    private final RiskEngine engine = new RiskEngine(List.of(
            new HighAmountRule(props), new VelocityRule(props), new AmountSpikeRule(props)), props);

    private RiskContext ctx(long amount, int createdLastMinute, int historySize, double historyAverage) {
        return new RiskContext(UUID.randomUUID(), amount, "INR", createdLastMinute, historySize, historyAverage);
    }

    private static List<String> codes(RiskResult r) {
        return r.hits().stream().map(RuleHit::code).toList();
    }

    @Test
    void anOrdinaryPaymentIsAllowedWithNoHits() {
        RiskResult r = engine.evaluate(ctx(49_900, 1, 10, 50_000));
        assertEquals(RiskDecision.ALLOW, r.decision());
        assertEquals(0, r.score());
        assertTrue(r.hits().isEmpty());
    }

    @Test
    void highAmountAloneIsFlaggedButNotDeclined() {
        RiskResult r = engine.evaluate(ctx(6_000_000, 1, 0, 0));
        assertEquals(RiskDecision.REVIEW, r.decision());
        assertEquals(40, r.score());
        assertEquals(List.of("HIGH_AMOUNT"), codes(r));
    }

    @Test
    void theHighAmountThresholdIsInclusive() {
        assertTrue(new HighAmountRule(props).evaluate(ctx(5_000_000, 1, 0, 0)).isPresent());
        assertTrue(new HighAmountRule(props).evaluate(ctx(4_999_999, 1, 0, 0)).isEmpty());
    }

    @Test
    void aBurstOfPaymentsIsFlaggedAsVelocity() {
        assertTrue(new VelocityRule(props).evaluate(ctx(100, 29, 0, 0)).isEmpty());
        RiskResult r = engine.evaluate(ctx(100, 30, 0, 0));
        assertEquals(RiskDecision.REVIEW, r.decision());
        assertEquals(List.of("VELOCITY"), codes(r));
    }

    @Test
    void theSpikeRuleStaysSilentWithoutEnoughHistory() {
        assertTrue(new AmountSpikeRule(props).evaluate(ctx(1_000_000, 1, 4, 1_000)).isEmpty());
        assertTrue(new AmountSpikeRule(props).evaluate(ctx(1_000_000, 1, 5, 1_000)).isPresent());
        assertTrue(new AmountSpikeRule(props).evaluate(ctx(10_000, 1, 5, 1_000)).isEmpty(), "exactly 10x is not above 10x");
    }

    @Test
    void spikeAloneIsBelowTheReviewThreshold() {
        RiskResult r = engine.evaluate(ctx(1_000_000, 1, 8, 1_000));
        assertEquals(RiskDecision.ALLOW, r.decision());
        assertEquals(35, r.score());
        assertEquals(List.of("AMOUNT_SPIKE"), codes(r));
    }

    @Test
    void highAmountPlusSpikeIsDeclined() {
        RiskResult r = engine.evaluate(ctx(6_000_000, 1, 6, 1_000));
        assertEquals(RiskDecision.DECLINE, r.decision());
        assertEquals(75, r.score());
        assertEquals(List.of("HIGH_AMOUNT", "AMOUNT_SPIKE"), codes(r));
    }

    @Test
    void velocityPlusHighAmountIsDeclined() {
        RiskResult r = engine.evaluate(ctx(6_000_000, 40, 0, 0));
        assertEquals(RiskDecision.DECLINE, r.decision());
        assertEquals(100, r.score());
    }
}
