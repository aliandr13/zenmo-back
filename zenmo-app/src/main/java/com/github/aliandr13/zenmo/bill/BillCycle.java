package com.github.aliandr13.zenmo.bill;

import com.github.aliandr13.zenmo.statement.CreditCycle;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

/**
 * Date rules of a monthly bill. A due day past the end of a month (e.g. 31 in February) falls on the month's last day,
 * as in {@link CreditCycle}.
 *
 * <p>The cycle of a due date runs from the day after the previous due date through the due date: a payment on the 3rd
 * counts toward the 15th, one on the previous due date toward the previous cycle.
 */
public final class BillCycle {

    private BillCycle() {
    }

    /**
     * Returns the next due date on or after {@code today}: a bill due today is still upcoming.
     */
    public static LocalDate nextDueDate(int dueDay, LocalDate today) {
        YearMonth month = YearMonth.from(today);
        LocalDate due = CreditCycle.dayOfMonth(month, dueDay);
        return due.isBefore(today) ? CreditCycle.dayOfMonth(month.plusMonths(1), dueDay) : due;
    }

    /**
     * Returns the first date whose payments {@link #state} may need for any bill: the first day of the month two
     * months before {@code today}'s (the earliest start of the previous cycle).
     */
    public static LocalDate paymentsFrom(LocalDate today) {
        return YearMonth.from(today).minusMonths(2).atDay(1);
    }

    /**
     * The paid state of a bill as of {@code today}.
     *
     * <p>The current cycle ends on the next due date ({@link #nextDueDate}). When the previous cycle has no payment
     * (and the bill existed on its due date), the first payment dated after that due date is a late payment for it;
     * until one comes the bill is {@link BillStatus#OVERDUE}, with the missed due date. Only that one cycle is looked
     * back at: once the next due date passes unpaid too, the older one is no longer reported. Payments of the current
     * cycle, without a late one, make it {@link BillStatus#PAID}, and the next due date moves to the following month.
     *
     * @param createdOn the day the bill was created (in the request's zone)
     * @param payments the bill's payments dated on or after {@link #paymentsFrom}, oldest first
     */
    public static BillState state(int dueDay, LocalDate createdOn, LocalDate today, List<BillPayment> payments) {
        LocalDate due = nextDueDate(dueDay, today);
        YearMonth month = YearMonth.from(due);
        LocalDate previousDue = CreditCycle.dayOfMonth(month.minusMonths(1), dueDay);
        LocalDate previousStart = CreditCycle.dayOfMonth(month.minusMonths(2), dueDay);
        boolean previousPaid = previousDue.isBefore(createdOn)
                || payments.stream().anyMatch(p -> inCycle(p, previousStart, previousDue));
        List<BillPayment> current = payments.stream().filter(p -> inCycle(p, previousDue, due)).toList();
        if (!previousPaid) {
            if (current.isEmpty()) {
                return new BillState(BillStatus.OVERDUE, BigDecimal.ZERO, previousDue);
            }
            current = current.subList(1, current.size()); // the first one paid the previous cycle, late
        }
        BigDecimal paid = current.stream().map(BillPayment::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        return paid.signum() > 0
                ? new BillState(BillStatus.PAID, paid, CreditCycle.dayOfMonth(month.plusMonths(1), dueDay))
                : new BillState(BillStatus.DUE, paid, due);
    }

    /** Whether the payment is dated after {@code start} and on or before {@code end}. */
    private static boolean inCycle(BillPayment payment, LocalDate start, LocalDate end) {
        return payment.date().isAfter(start) && !payment.date().isAfter(end);
    }

    /**
     * Paid state of a bill in its current cycle.
     *
     * @param paidThisCycle sum of the cycle's payments (a late payment for the previous cycle not included)
     * @param nextDueDate the due date to show: the missed one when overdue, next month's once the cycle is paid
     */
    public record BillState(BillStatus status, BigDecimal paidThisCycle, LocalDate nextDueDate) {
    }
}
