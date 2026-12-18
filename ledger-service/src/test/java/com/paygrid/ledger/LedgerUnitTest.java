package com.paygrid.ledger;

import com.paygrid.common.PayGridException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static com.paygrid.ledger.Direction.CREDIT;
import static com.paygrid.ledger.Direction.DEBIT;
import static org.junit.jupiter.api.Assertions.*;

class LedgerUnitTest {

    private static LedgerService.EntryCommand e(Direction d, long amount, String currency) {
        return new LedgerService.EntryCommand(UUID.randomUUID(), d, amount, currency);
    }

    @Test
    void feeIsRoundedHalfUpUsingIntegerMath() {
        assertEquals(998, FeeCalculator.fee(49_900, 200));  // exactly 2%
        assertEquals(1, FeeCalculator.fee(25, 200));        // 0.5 rounds up
        assertEquals(0, FeeCalculator.fee(24, 200));        // 0.48 rounds down
        assertEquals(0, FeeCalculator.fee(1, 200));
    }

    @Test
    void normalSidesAndSignedDeltas() {
        assertEquals(DEBIT, AccountType.ASSET.normalSide());
        assertEquals(DEBIT, AccountType.EXPENSE.normalSide());
        assertEquals(CREDIT, AccountType.LIABILITY.normalSide());
        assertEquals(CREDIT, AccountType.REVENUE.normalSide());
        assertEquals(CREDIT, AccountType.EQUITY.normalSide());

        Account liability = new Account("L", "liability", AccountType.LIABILITY, "INR", false);
        assertEquals(100, liability.signedDelta(CREDIT, 100));
        assertEquals(-100, liability.signedDelta(DEBIT, 100));
        Account asset = new Account("A", "asset", AccountType.ASSET, "INR", true);
        assertEquals(100, asset.signedDelta(DEBIT, 100));
        assertEquals(-100, asset.signedDelta(CREDIT, 100));
    }

    @Test
    void balanceCannotGoNegativeUnlessAllowed() {
        Account strict = new Account("S", "strict", AccountType.LIABILITY, "INR", false);
        strict.applyDelta(50);
        PayGridException ex = assertThrows(PayGridException.class, () -> strict.applyDelta(-51));
        assertEquals("INSUFFICIENT_FUNDS", ex.code());
        strict.applyDelta(-50);
        assertEquals(0, strict.getBalance());

        Account lenient = new Account("N", "lenient", AccountType.ASSET, "INR", true);
        lenient.applyDelta(-500);
        assertEquals(-500, lenient.getBalance());
    }

    @Test
    void validationRequiresBalancedEntriesPerCurrency() {
        // balanced: fine
        assertDoesNotThrow(() -> LedgerService.validateBalanced("ref",
                List.of(e(DEBIT, 100, "INR"), e(CREDIT, 60, "INR"), e(CREDIT, 40, "INR"))));

        // unbalanced
        PayGridException unbalanced = assertThrows(PayGridException.class, () -> LedgerService.validateBalanced("ref",
                List.of(e(DEBIT, 100, "INR"), e(CREDIT, 90, "INR"))));
        assertEquals("UNBALANCED_TRANSACTION", unbalanced.code());

        // 100 INR debit cannot be "balanced" by a 100 USD credit
        assertThrows(PayGridException.class, () -> LedgerService.validateBalanced("ref",
                List.of(e(DEBIT, 100, "INR"), e(CREDIT, 100, "USD"))));

        // a single entry is never a valid transaction
        assertThrows(PayGridException.class, () -> LedgerService.validateBalanced("ref", List.of(e(DEBIT, 100, "INR"))));

        // zero / negative amounts and blank references
        assertThrows(PayGridException.class, () -> LedgerService.validateBalanced("ref",
                List.of(e(DEBIT, 0, "INR"), e(CREDIT, 0, "INR"))));
        assertThrows(PayGridException.class, () -> LedgerService.validateBalanced(" ",
                List.of(e(DEBIT, 5, "INR"), e(CREDIT, 5, "INR"))));
    }
}
