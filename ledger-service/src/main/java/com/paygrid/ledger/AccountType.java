package com.paygrid.ledger;

/**
 * Each account type has a "normal side": the side that increases its balance.
 * Assets and expenses grow with debits; liabilities, revenue and equity grow with credits.
 */
public enum AccountType {
    ASSET(Direction.DEBIT),
    EXPENSE(Direction.DEBIT),
    LIABILITY(Direction.CREDIT),
    REVENUE(Direction.CREDIT),
    EQUITY(Direction.CREDIT);

    private final Direction normalSide;

    AccountType(Direction normalSide) { this.normalSide = normalSide; }

    public Direction normalSide() { return normalSide; }
}
