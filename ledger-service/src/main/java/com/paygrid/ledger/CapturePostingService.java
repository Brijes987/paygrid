package com.paygrid.ledger;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Books a captured payment:
 *   DEBIT  platform gateway clearing   (money we are owed by the gateway)  amount
 *   CREDIT merchant payable            (money we owe the merchant)          amount - fee
 *   CREDIT platform fee revenue        (our cut)                            fee
 * The reference "payment-capture:{paymentId}" makes the booking idempotent.
 */
@Service
public class CapturePostingService {

    private final AccountService accounts;
    private final LedgerService ledger;
    private final int feeBps;

    public CapturePostingService(AccountService accounts, LedgerService ledger,
                                 @Value("${paygrid.ledger.fee-bps:200}") int feeBps) {
        this.accounts = accounts;
        this.ledger = ledger;
        this.feeBps = feeBps;
    }

    public LedgerService.Result postCapture(UUID paymentId, UUID merchantId, long amount, String currency) {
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
        return ledger.post("payment-capture:" + paymentId, "Capture of payment " + paymentId, entries);
    }
}
