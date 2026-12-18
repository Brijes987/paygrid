package com.paygrid.ledger;

import com.paygrid.common.PayGridException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Books a captured payment:
 *   DEBIT  platform gateway clearing   (money we are owed by the gateway)  amount
 *   CREDIT merchant payable            (money we owe the merchant)          amount - fee
 *   CREDIT platform fee revenue        (our cut)                            fee
 * The reference "payment-capture:{paymentId}" makes the booking idempotent.
 *
 * Captures above a configurable limit are refused (a compliance-style rule). In the saga this rejection
 * is what triggers the compensating refund on the payment side.
 */
@Service
public class CapturePostingService {

    private final AccountService accounts;
    private final LedgerService ledger;
    private final int feeBps;
    private final long maxCaptureAmount;

    public CapturePostingService(AccountService accounts, LedgerService ledger,
                                 @Value("${paygrid.ledger.fee-bps:200}") int feeBps,
                                 @Value("${paygrid.ledger.max-capture-amount:10000000}") long maxCaptureAmount) {
        this.accounts = accounts;
        this.ledger = ledger;
        this.feeBps = feeBps;
        this.maxCaptureAmount = maxCaptureAmount;
    }

    public LedgerService.Result postCapture(UUID paymentId, UUID merchantId, long amount, String currency) {
        return postCapture(paymentId, merchantId, amount, currency, created -> { });
    }

    /** @param inTransaction runs inside the posting transaction (used to add the outbox event atomically) */
    public LedgerService.Result postCapture(UUID paymentId, UUID merchantId, long amount, String currency,
                                            Consumer<LedgerTransaction> inTransaction) {
        if (amount > maxCaptureAmount) {
            throw new PayGridException(HttpStatus.UNPROCESSABLE_ENTITY, "CAPTURE_LIMIT_EXCEEDED",
                    "Capture of " + amount + " exceeds the limit of " + maxCaptureAmount);
        }
        long fee = FeeCalculator.fee(amount, feeBps);

        Account clearing = accounts.ensure("PLATFORM:GATEWAY_CLEARING:" + currency,
                "Gateway clearing", AccountType.ASSET, currency, true);
        Account merchant = accounts.ensure("MERCHANT:" + merchantId + ":PAYABLE:" + currency,
                "Merchant payable", AccountType.LIABILITY, currency, false);

        List<LedgerService.EntryCommand> entries = new ArrayList<>();
        entries.add(new LedgerService.EntryCommand(clearing.getId(), Direction.DEBIT, amount, currency));
        entries.add(new LedgerService.EntryCommand(merchant.getId(), Direction.CREDIT, amount - fee, currency));
        if (fee > 0) {
            Account revenue = accounts.ensure("PLATFORM:FEE_REVENUE:" + currency,
                    "Platform fee revenue", AccountType.REVENUE, currency, false);
            entries.add(new LedgerService.EntryCommand(revenue.getId(), Direction.CREDIT, fee, currency));
        }
        return ledger.post("payment-capture:" + paymentId, "Capture of payment " + paymentId, entries, inTransaction);
    }
}
