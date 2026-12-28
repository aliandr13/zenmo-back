package com.github.aliandr13.zenmo.account.dto;

import com.github.aliandr13.zenmo.account.AccountType;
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
import java.time.LocalDate;

/**
 * Request DTO for creating an account.
 *
 * @param currentBalance  the opening balance (default 0); ignored for a LOAN, which starts at {@code -loanAmount}
 * @param paymentDueDay   required for CREDIT, optional for LOAN, ignored for other types
 * @param loanAmount      LOAN only (required): the amount borrowed
 * @param loanStartDate   LOAN only (required): the day the loan started; payments can't be dated before it
 * @param monthlyPayment  LOAN only (optional): the regular payment
 */
public record AccountRequest(
        @NotBlank @Size(max = 200) String name,
        @NotNull AccountType type,
        @NotNull @Pattern(regexp = CURRENCY_PATTERN, message = CURRENCY_MESSAGE) String currency,
        BigDecimal creditLimit,
        BigDecimal currentBalance,
        @Min(1) @Max(31) Integer paymentDueDay,
        @Min(1) @Max(31) Integer closingDay,
        @Positive @Digits(integer = 17, fraction = 2, message = MONEY_MESSAGE) BigDecimal loanAmount,
        LocalDate loanStartDate,
        @Positive @Digits(integer = 17, fraction = 2, message = MONEY_MESSAGE) BigDecimal monthlyPayment
) {

    /** A currency is a 3-letter code (e.g. {@code USD}); shared with {@link AccountPatchRequest}. */
    public static final String CURRENCY_PATTERN = "[A-Za-z]{3}";

    /** Validation message for {@link #CURRENCY_PATTERN}. */
    public static final String CURRENCY_MESSAGE = "must be a 3-letter code";

    /** Validation message for amounts stored as {@code NUMERIC(19, 2)}. */
    public static final String MONEY_MESSAGE = "must have at most 2 decimal places";

    /**
     * Trims the currency and converts it to upper case (before validation), so it is always stored in capitals.
     */
    public AccountRequest {
        currency = StringUtils.trimToUpperCase(currency);
    }

    /**
     * An account that is not a loan (no loan fields).
     */
    public AccountRequest(String name, AccountType type, String currency, BigDecimal creditLimit,
                          BigDecimal currentBalance, Integer paymentDueDay, Integer closingDay) {
        this(name, type, currency, creditLimit, currentBalance, paymentDueDay, closingDay, null, null, null);
    }
}
