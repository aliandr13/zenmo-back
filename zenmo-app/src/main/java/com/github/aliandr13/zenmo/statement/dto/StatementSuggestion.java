package com.github.aliandr13.zenmo.statement.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * A prefilled statement for the user to check against the bank and save.
 *
 * @param closingDate the closing date it is for
 * @param dueDate     the first payment due date after it
 * @param balance     the card's balance at the end of the closing date (current balance without the POSTED
 *                    transactions posted after it), positive when owed
 */
public record StatementSuggestion(LocalDate closingDate, LocalDate dueDate, BigDecimal balance) {
}
