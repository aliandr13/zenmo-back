package com.github.aliandr13.zenmo.loan.dto;

import com.github.aliandr13.zenmo.loan.LoanPayment;
import com.github.aliandr13.zenmo.transaction.TransactionStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One row of a loan's payment history.
 *
 * @param principal   {@code total - interest}
 * @param remaining   the loan amount minus the principal of this and all earlier payments (pending ones included)
 * @param paidPercent the principal of this and all earlier payments as a percentage of the loan amount (2 decimals)
 * @param incomplete  {@code true} when the payment was made from an account that was deleted since: it can be
 *                    deleted, not edited
 */
public record LoanPaymentResponse(
        UUID id,
        UUID accountId,
        LocalDate paymentDate,
        LocalDate postDate,
        TransactionStatus status,
        BigDecimal total,
        BigDecimal interest,
        BigDecimal principal,
        BigDecimal remaining,
        BigDecimal paidPercent,
        UUID fromAccountId,
        UUID transferId,
        UUID interestCategoryId,
        boolean incomplete,
        Instant createdAt
) {
    /**
     * Builds a history row from a payment (read by the history query) and the running figures.
     */
    public static LoanPaymentResponse from(LoanPayment p, BigDecimal remaining, BigDecimal paidPercent) {
        return new LoanPaymentResponse(p.getId(), p.getAccountId(), p.getPaymentDate(), p.getPostDate(),
                p.getStatus(), p.getTotal(), p.getInterest(), p.principal(), remaining, paidPercent,
                p.getFromAccountId(), p.getTransferId(), p.getInterestCategoryId(),
                p.getTransferId() != null && p.getFromAccountId() == null, p.getCreatedAt());
    }
}
