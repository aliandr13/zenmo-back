package com.github.aliandr13.zenmo.loan;

import java.math.BigDecimal;

/**
 * Sums of the POSTED payments of one loan.
 *
 * @param principalPaid sum of {@code total - interest}
 * @param interestPaid  sum of {@code interest}
 */
public record LoanTotals(BigDecimal principalPaid, BigDecimal interestPaid) {

    /** A loan without posted payments. */
    public static final LoanTotals NONE = new LoanTotals(BigDecimal.ZERO, BigDecimal.ZERO);
}
