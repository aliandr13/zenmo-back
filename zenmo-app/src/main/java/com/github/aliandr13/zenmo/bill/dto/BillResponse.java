package com.github.aliandr13.zenmo.bill.dto;

import com.github.aliandr13.zenmo.bill.Bill;
import com.github.aliandr13.zenmo.bill.BillCycle;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Response DTO for a bill.
 *
 * @param nextDueDate the next due date on or after today (a bill due today is still upcoming)
 */
public record BillResponse(
        UUID id,
        String name,
        int dueDay,
        BigDecimal expectedAmount,
        String currency,
        UUID accountId,
        LocalDate nextDueDate,
        Instant createdAt
) {

    /**
     * Builds a response from a bill, with the next due date as of {@code today}.
     */
    public static BillResponse from(Bill b, LocalDate today) {
        return new BillResponse(
                b.getId(),
                b.getName(),
                b.getDueDay(),
                b.getExpectedAmount(),
                b.getCurrency(),
                b.getAccountId(),
                BillCycle.nextDueDate(b.getDueDay(), today),
                b.getCreatedAt()
        );
    }
}
