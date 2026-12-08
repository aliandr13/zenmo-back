package com.github.aliandr13.zenmo.statement.dto;

import com.github.aliandr13.zenmo.statement.PaidStatement;
import com.github.aliandr13.zenmo.statement.Statement;
import com.github.aliandr13.zenmo.statement.StatementStatus;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Response DTO for a statement.
 *
 * @param balance   amount billed at closing, positive when owed
 * @param paid      credits paid against the statement (see {@link PaidStatement})
 * @param remaining what is left to pay: {@code balance - paid}, never below 0
 * @param status    payment status on the day of the request
 */
public record StatementResponse(UUID id,
                                UUID accountId,
                                LocalDate closingDate,
                                LocalDate dueDate,
                                BigDecimal balance,
                                BigDecimal paid,
                                BigDecimal remaining,
                                StatementStatus status) {

    /**
     * Builds a response from a statement and its paid credits, with the status as of {@code today}.
     */
    public static StatementResponse from(PaidStatement ps, LocalDate today) {
        Statement s = ps.statement();
        BigDecimal remaining = s.getBalance().subtract(ps.paid()).max(BigDecimal.ZERO);
        return new StatementResponse(s.getId(), s.getAccountId(), s.getClosingDate(), s.getDueDate(), s.getBalance(),
                ps.paid(), remaining, status(remaining, ps.paid(), s.getDueDate(), today));
    }

    static StatementStatus status(BigDecimal remaining, BigDecimal paid, LocalDate dueDate, LocalDate today) {
        if (remaining.signum() <= 0) {
            return StatementStatus.PAID;
        }
        if (today.isAfter(dueDate)) {
            return StatementStatus.OVERDUE;
        }
        return paid.signum() > 0 ? StatementStatus.PARTIAL : StatementStatus.DUE;
    }
}
