package com.github.aliandr13.zenmo.loan.dto;

import com.github.aliandr13.zenmo.transaction.TransactionStatus;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Request DTO for creating or replacing a loan payment. The principal is {@code total - interest}.
 *
 * @param paymentDate        the day the payment was made (transaction date of all its parts)
 * @param postDate           required when {@code status} is POSTED (a payment takes a few business days to process)
 * @param total              the amount paid
 * @param interest           the part of {@code total} that was interest; between 0 and {@code total}
 * @param fromAccountId      the account the payment was made from (a transfer to the loan); {@code null} for a payment
 *                           already reflected in that account, e.g. one made before the loan was tracked here
 * @param interestCategoryId optional category of the interest transaction (spending reports)
 */
public record LoanPaymentRequest(
        @NotNull LocalDate paymentDate,
        LocalDate postDate,
        @NotNull TransactionStatus status,
        @NotNull @Positive
        @Digits(integer = 17, fraction = 2, message = "must have at most 2 decimal places")
        BigDecimal total,
        @NotNull @PositiveOrZero
        @Digits(integer = 17, fraction = 2, message = "must have at most 2 decimal places")
        BigDecimal interest,
        UUID fromAccountId,
        UUID interestCategoryId
) {
}
