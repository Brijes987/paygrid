package com.paygrid.payment.risk;

import java.util.List;

public record RiskResult(int score, RiskDecision decision, List<RuleHit> hits) {
}
