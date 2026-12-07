package com.github.aliandr13.zenmo.account.dto;

import com.github.aliandr13.zenmo.account.AccountType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

/**
 * Request DTO for a partial account update ({@code PATCH}). Every field is optional: a missing or {@code null} field
 * keeps the stored value. A field that is present is validated like on create.
 */
public record AccountPatchRequest(
        @Size(max = 200) @Pattern(regexp = "(?s).*\\S.*", message = "must not be blank") String name,
        AccountType type,
        @Size(min = 3, max = 3) String currency,
        BigDecimal creditLimit,
        BigDecimal currentBalance,
        BigDecimal statementBalance,
        @Min(1) @Max(31) Integer paymentDueDay,
        @Min(1) @Max(31) Integer closingDay
) {
}
