package com.github.aliandr13.zenmo.statement;

/**
 * Payment status of a statement, derived from its balance, the credits paid against it and its due date.
 */
public enum StatementStatus {
    /** Nothing left to pay (also a statement with a zero or credit balance). */
    PAID,
    /** Something was paid, the rest is not due yet. */
    PARTIAL,
    /** Nothing paid yet, not due yet. */
    DUE,
    /** The due date has passed and something is left to pay. */
    OVERDUE
}
