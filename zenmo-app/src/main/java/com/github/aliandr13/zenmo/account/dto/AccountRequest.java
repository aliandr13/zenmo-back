package com.github.aliandr13.zenmo.account.dto;

import com.github.aliandr13.zenmo.account.AccountType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

/**
 * Request DTO for creating or updating an account.
 */
public record AccountRequest(
        @NotBlank @Size(max = 200) String name,
        @NotNull AccountType type,
        @NotNull @Pattern(regexp = CURRENCY_PATTERN, message = CURRENCY_MESSAGE) String currency,
        BigDecimal creditLimit,
        BigDecimal currentBalance,
        BigDecimal statementBalance,
        @Min(1) @Max(31) Integer paymentDueDay,
        @Min(1) @Max(31) Integer closingDay
) {

    /** A currency is a 3-letter code (e.g. {@code USD}); shared with {@link AccountPatchRequest}. */
    public static final String CURRENCY_PATTERN = "[A-Za-z]{3}";

    /** Validation message for {@link #CURRENCY_PATTERN}. */
    public static final String CURRENCY_MESSAGE = "must be a 3-letter code";
}
