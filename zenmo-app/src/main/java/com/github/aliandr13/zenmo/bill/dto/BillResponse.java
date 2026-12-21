package com.github.aliandr13.zenmo.bill.dto;

import com.github.aliandr13.zenmo.bill.Bill;
import com.github.aliandr13.zenmo.bill.BillCycle;
import com.github.aliandr13.zenmo.bill.BillPayments;
import com.github.aliandr13.zenmo.bill.BillStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Response DTO for a bill, with its paid state in the current cycle (see {@link BillCycle#state}).
 *
 * @param nextDueDate the due date to show: on or after today while {@link BillStatus#DUE} (a bill due today is still
 *     upcoming), next month's once {@link BillStatus#PAID}, the missed one (before today) when
 *     {@link BillStatus#OVERDUE}
 * @param paidThisCycle sum of the linked transactions (posted and pending) dated in the current cycle, positive
 * @param lastPaidDate date of the newest linked transaction, or {@code null}
 */
public record BillResponse(
        UUID id,
        String name,
        int dueDay,
        BigDecimal expectedAmount,
        String currency,
        UUID accountId,
        LocalDate nextDueDate,
        BillStatus status,
        BigDecimal paidThisCycle,
        LocalDate lastPaidDate,
        Instant createdAt
) {

    /**
     * Builds a response from a bill and its payments, with the paid state as of {@code today}.
     *
     * @param trackedFrom the day paid-state tracking started ({@link Bill#getTrackedSince()}), in the zone of
     *     {@code today}
     */
    public static BillResponse from(Bill b, BillPayments payments, LocalDate trackedFrom, LocalDate today) {
        BillCycle.BillState state = BillCycle.state(b.getDueDay(), trackedFrom, today, payments.recent());
        return new BillResponse(
                b.getId(),
                b.getName(),
                b.getDueDay(),
                b.getExpectedAmount(),
                b.getCurrency(),
                b.getAccountId(),
                state.nextDueDate(),
                state.status(),
                state.paidThisCycle().setScale(2),
                payments.lastPaidDate(),
                b.getCreatedAt()
        );
    }
}
