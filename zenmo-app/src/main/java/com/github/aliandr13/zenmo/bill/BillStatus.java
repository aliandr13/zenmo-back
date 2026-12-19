package com.github.aliandr13.zenmo.bill;

/**
 * Paid state of a bill in its current cycle, computed on read (see {@link BillCycle#state}).
 */
public enum BillStatus {
    /** A linked payment is dated in the current cycle. */
    PAID,
    /** Unpaid, due today or later. */
    DUE,
    /** The cycle that just ended has no payment: unpaid past its due date. */
    OVERDUE
}
