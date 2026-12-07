package com.github.aliandr13.zenmo.account.dto;

import com.github.aliandr13.zenmo.account.AccountType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

/**
 * Request DTO for a partial account update ({@code PATCH}). Every field is optional: a missing or {@code null} field
 * keeps the stored value. A field that is present is validated like on create; a name that is empty after trimming is
 * rejected by the service (like {@code @NotBlank}, which also rejects control characters such as U+001F).
 */
public record AccountPatchRequest(
        @Size(max = 200) String name,
        AccountType type,
        @Pattern(regexp = AccountRequest.CURRENCY_PATTERN, message = AccountRequest.CURRENCY_MESSAGE) String currency,
        BigDecimal creditLimit,
        BigDecimal currentBalance,
        BigDecimal statementBalance,
        @Min(1) @Max(31) Integer paymentDueDay,
        @Min(1) @Max(31) Integer closingDay
) {
}
