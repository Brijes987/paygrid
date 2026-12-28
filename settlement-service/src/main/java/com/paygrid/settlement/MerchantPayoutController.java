package com.paygrid.settlement;

import com.paygrid.common.PayGridException;
import org.springframework.data.domain.PageRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;

/**
 * What a merchant sees of its own payouts. Routed through the gateway, which sets X-Merchant-Id from the API key, so a
 * merchant can only ever read its own rows (every query below is filtered by that id). The finance-team API in
 * SettlementController is a different, internal thing.
 */
@RestController
@RequestMapping("/api/v1/payouts")
public class MerchantPayoutController {

    /** No ledger transaction id and no merchant id: the merchant knows who it is, and the ledger is internal. */
    public record MyPayout(UUID id, String currency, LocalDate settlementDate, long amount, PayoutStatus status,
                           String failureReason, Instant sentAt, Instant settledAt) {
        static MyPayout of(Payout p) {
            return new MyPayout(p.getId(), p.getCurrency(), p.getSettlementDate(), p.getAmount(), p.getStatus(),
                    p.getFailureReason(), p.getSentAt(), p.getSettledAt());
        }
    }

    /**
     * payableBalance: owed to the merchant right now, not yet in a payout. Null if the ledger could not be asked
     * (the rest of the answer is still correct). inTransit: payouts created, booked or sent but not yet confirmed
     * by the bank. paidOut: confirmed by the bank statement.
     */
    public record Summary(String currency, Long payableBalance, long inTransit, long paidOut, long minimumPayout) {}

    private static final EnumSet<PayoutStatus> IN_TRANSIT = EnumSet.of(PayoutStatus.PENDING, PayoutStatus.BOOKED, PayoutStatus.SENT);
    private static final EnumSet<PayoutStatus> PAID = EnumSet.of(PayoutStatus.SETTLED);

    private final PayoutRepository payouts;
    private final LedgerClient ledger;
    private final SettlementProperties props;

    public MerchantPayoutController(PayoutRepository payouts, LedgerClient ledger, SettlementProperties props) {
        this.payouts = payouts;
        this.ledger = ledger;
        this.props = props;
    }

    @GetMapping
    public List<MyPayout> list(@RequestHeader("X-Merchant-Id") UUID merchantId,
                               @RequestParam(required = false) PayoutStatus status,
                               @RequestParam(defaultValue = "20") int size) {
        if (size < 1 || size > 100) {
            throw PayGridException.badRequest("INVALID_SIZE", "size must be between 1 and 100");
        }
        PageRequest page = PageRequest.of(0, size);
        List<Payout> rows = status == null
                ? payouts.findByMerchantIdOrderByCreatedAtDesc(merchantId, page)
                : payouts.findByMerchantIdAndStatusOrderByCreatedAtDesc(merchantId, status, page);
        return rows.stream().map(MyPayout::of).toList();
    }

    @GetMapping("/summary")
    public Summary summary(@RequestHeader("X-Merchant-Id") UUID merchantId,
                           @RequestParam(defaultValue = "INR") String currency) {
        if (!List.of("INR", "USD", "EUR").contains(currency)) {
            throw PayGridException.badRequest("INVALID_CURRENCY", "Currency must be INR, USD or EUR");
        }
        Long balance;
        try {
            balance = ledger.payableBalance(merchantId, currency);
        } catch (LedgerUnavailableException e) {
            balance = null;
        }
        return new Summary(currency, balance, payouts.sumAmount(merchantId, currency, IN_TRANSIT),
                payouts.sumAmount(merchantId, currency, PAID), props.minPayout());
    }
}
