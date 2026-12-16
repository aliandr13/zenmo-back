package com.github.aliandr13.zenmo.account.dto;

import com.github.aliandr13.zenmo.account.Account;
import com.github.aliandr13.zenmo.account.AccountType;
import com.github.aliandr13.zenmo.loan.LoanTotals;
import com.github.aliandr13.zenmo.statement.dto.StatementResponse;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Response DTO for an account.
 *
 * @param statementBalance  the balance of {@code lastStatement} (0 when there is none); kept for clients that don't
 *                          read {@code lastStatement} yet (iOS)
 * @param pendingTotal      sum of the account's PENDING transactions (0 when there are none); not part of
 *                          {@code currentBalance}, which only POSTED transactions change
 * @param lastStatement     the credit card's latest statement with what is left to pay; {@code null} for other
 *                          account types and for a card without statements
 * @param statementMissing  {@code true} for a credit card whose latest closed period (closing date before today) has
 *                          no statement yet; a statement closed up to 7 days early counts for it
 *                          ({@code CreditCycle.statementMissing})
 * @param loanAmount        LOAN only: the amount borrowed; {@code null} for other types (as are the fields below)
 * @param loanStartDate     LOAN only: the day the loan started
 * @param monthlyPayment    LOAN only: the regular payment, {@code null} when not set
 * @param loanPrincipalPaid LOAN only: principal of the POSTED payments so far
 * @param loanInterestPaid  LOAN only: interest of the POSTED payments so far
 */
public record AccountResponse(UUID id,
                              String name,
                              AccountType type,
                              String currency,
                              BigDecimal creditLimit,
                              BigDecimal currentBalance,
                              BigDecimal statementBalance,
                              Integer paymentDueDay,
                              Integer closingDay,
                              boolean archived,
                              Instant createdAt,
                              BigDecimal pendingTotal,
                              StatementResponse lastStatement,
                              boolean statementMissing,
                              BigDecimal loanAmount,
                              LocalDate loanStartDate,
                              BigDecimal monthlyPayment,
                              BigDecimal loanPrincipalPaid,
                              BigDecimal loanInterestPaid) {
    /**
     * Builds a response from an entity, the sum of its PENDING transactions, its statement state and, for a loan, the
     * totals of its payments ({@code null} for other types).
     */
    public static AccountResponse from(Account a, BigDecimal pendingTotal, StatementResponse lastStatement,
                                       boolean statementMissing, LoanTotals loanTotals) {
        return new AccountResponse(a.getId(), a.getName(), a.getType(),
                a.getCurrency(), a.getCreditLimit(),
                a.getCurrentBalance(), lastStatement != null ? lastStatement.balance() : BigDecimal.ZERO,
                a.getPaymentDueDay(), a.getClosingDay(),
                a.isArchived(), a.getCreatedAt(), pendingTotal, lastStatement, statementMissing,
                a.getLoanAmount(), a.getLoanStartDate(), a.getMonthlyPayment(),
                loanTotals != null ? loanTotals.principalPaid() : null,
                loanTotals != null ? loanTotals.interestPaid() : null);
    }
}
