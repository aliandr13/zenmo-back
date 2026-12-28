package com.github.aliandr13.zenmo.account.dto;

import com.github.aliandr13.zenmo.account.AccountType;
import com.github.aliandr13.zenmo.utils.StringUtils;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;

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
        @Min(1) @Max(31) Integer paymentDueDay,
        @Min(1) @Max(31) Integer closingDay,
        @Positive @Digits(integer = 17, fraction = 2, message = AccountRequest.MONEY_MESSAGE) BigDecimal loanAmount,
        LocalDate loanStartDate,
        @Positive @Digits(integer = 17, fraction = 2, message = AccountRequest.MONEY_MESSAGE)
        BigDecimal monthlyPayment
) {

    /**
     * Trims the currency and converts it to upper case (before validation), so it is always stored in capitals.
     */
    public AccountPatchRequest {
        currency = StringUtils.trimToUpperCase(currency);
    }

    /**
     * A patch without loan fields.
     */
    public AccountPatchRequest(String name, AccountType type, String currency, BigDecimal creditLimit,
                               BigDecimal currentBalance, Integer paymentDueDay, Integer closingDay) {
        this(name, type, currency, creditLimit, currentBalance, paymentDueDay, closingDay, null, null, null);
    }
}
