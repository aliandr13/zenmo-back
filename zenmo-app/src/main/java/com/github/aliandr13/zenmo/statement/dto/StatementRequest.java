package com.github.aliandr13.zenmo.statement.dto;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Request DTO for creating or replacing a statement.
 *
 * @param balance amount billed at closing, positive when owed
 */
public record StatementRequest(
        @NotNull LocalDate closingDate,
        @NotNull LocalDate dueDate,
        @NotNull
        @Digits(integer = 17, fraction = 2, message = "must have at most 2 decimal places")
        BigDecimal balance
) {
}
