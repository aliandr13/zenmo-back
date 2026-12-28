package com.github.aliandr13.zenmo.transaction.dto;

import com.github.aliandr13.zenmo.transaction.TransactionStatus;
import com.github.aliandr13.zenmo.utils.StringUtils;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Request DTO for creating or updating a transaction. Full replace: a {@code null} {@code billId} unlinks the bill.
 *
 * @param billId optional bill of the current user this expense pays: only with a negative amount, in the bill's
 *     currency
 */
public record TransactionRequest(
        @NotNull UUID accountId,
        UUID categoryId,
        @NotNull LocalDate transactionDate,
        LocalDate postDate,
        // NUMERIC(19, 2): more decimals would be rounded in the row but not in the balance update.
        @NotNull
        @Digits(integer = 17, fraction = 2, message = "must have at most 2 decimal places")
        BigDecimal amount,
        @NotBlank @Size(min = 3, max = 3) String currency,
        @Size(max = 500) String description,
        @Size(max = 200) String merchant,
        @NotNull TransactionStatus status,
        UUID billId
) {

    /**
     * Trims the currency and converts it to upper case (before validation), so it is always stored in capitals.
     */
    public TransactionRequest {
        currency = StringUtils.trimToUpperCase(currency);
    }
}
