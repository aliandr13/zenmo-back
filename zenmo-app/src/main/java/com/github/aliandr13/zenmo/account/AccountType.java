package com.github.aliandr13.zenmo.account;

/**
 * Type of account.
 */
public enum AccountType {
    CHECKING,
    CASH,
    CREDIT,
    SAVINGS,
    /** An installment loan (car, home); see {@code loan.LoanPaymentService}. */
    LOAN
}
