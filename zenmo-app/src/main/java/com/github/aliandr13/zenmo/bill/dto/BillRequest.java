package com.github.aliandr13.zenmo.bill.dto;

import com.github.aliandr13.zenmo.account.dto.AccountRequest;
import com.github.aliandr13.zenmo.utils.StringUtils;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.UUID;

/**
 * Request DTO for creating or replacing a bill. Full replace: a {@code null} {@code accountId} clears the paying
 * account.
 *
 * @param dueDay day of month, 1–31; a day past the end of a month falls on the month's last day
 * @param accountId optional paying account of the current user, in the bill's currency and not a loan
 */
public record BillRequest(
        @NotBlank @Size(max = 200) String name,
        @NotNull @Min(1) @Max(31) Integer dueDay,
        @NotNull
        @Positive
        @Digits(integer = 17, fraction = 2, message = "must have at most 2 decimal places")
        BigDecimal expectedAmount,
        @NotNull
        @Pattern(regexp = AccountRequest.CURRENCY_PATTERN, message = AccountRequest.CURRENCY_MESSAGE)
        String currency,
        UUID accountId
) {

    /**
     * Trims the currency and converts it to upper case (before validation), so it is always stored in capitals.
     */
    public BillRequest {
        currency = StringUtils.trimToUpperCase(currency);
    }
}
