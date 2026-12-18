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

    /**
     * How many cycles before the current one {@link #state} replays. Older ones count as paid, so a chain of late
     * payments longer than this (each paying the cycle before) is cut there.
     */
    static final int REPLAYED_CYCLES = 12;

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
     * Returns the first date whose payments {@link #state} needs for any bill: the start of the oldest cycle it
     * replays ({@link #REPLAYED_CYCLES} before the current one, which ends in {@code today}'s month or the next).
     */
    public static LocalDate paymentsFrom(LocalDate today) {
        return YearMonth.from(today).minusMonths(REPLAYED_CYCLES + 1L).atDay(1);
    }

    /**
     * The paid state of a bill as of {@code today}.
     *
     * <p>The current cycle ends on the next due date ({@link #nextDueDate}). The cycles are replayed oldest first, so
     * each payment counts once: while the cycle before has no payment (it is missed), the first payment of a cycle is
     * a late payment for that one, and only the others count toward the cycle itself. A missed cycle with no late
     * payment by the end of the next one is no longer reported: the newer missed cycle is. Cycles due before
     * {@code trackedFrom} count as paid, so are the ones before the replayed {@link #REPLAYED_CYCLES}.
     *
     * <p>Result: {@link BillStatus#OVERDUE}, with the missed due date, while the cycle that just ended is missed and
     * no payment came since; else {@link BillStatus#PAID}, with next month's due date, when the current cycle has a
     * payment of its own; else {@link BillStatus#DUE}.
     *
     * @param trackedFrom the day paid-state tracking started (in the request's zone): a cycle due after it can be
     *     missed (one due that day may have been paid before the bill was entered or tracked)
     * @param payments the bill's payments dated on or after {@link #paymentsFrom}, oldest first
     */
    public static BillState state(int dueDay, LocalDate trackedFrom, LocalDate today, List<BillPayment> payments) {
        LocalDate due = nextDueDate(dueDay, today);
        YearMonth current = YearMonth.from(due);
        boolean previousMissed = false;
        BigDecimal paid = BigDecimal.ZERO;
        for (YearMonth month = current.minusMonths(REPLAYED_CYCLES); ; month = month.plusMonths(1)) {
            LocalDate start = CreditCycle.dayOfMonth(month.minusMonths(1), dueDay);
            LocalDate end = CreditCycle.dayOfMonth(month, dueDay);
            List<BillPayment> own = payments.stream().filter(p -> inCycle(p, start, end)).toList();
            if (previousMissed && !own.isEmpty()) {
                own = own.subList(1, own.size()); // the first one paid the missed cycle, late
                previousMissed = false;
            }
            paid = own.stream().map(BillPayment::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
            if (month.equals(current)) {
                break;
            }
            previousMissed = paid.signum() == 0 && end.isAfter(trackedFrom);
        }
        if (previousMissed) {
            return new BillState(BillStatus.OVERDUE, BigDecimal.ZERO,
                    CreditCycle.dayOfMonth(current.minusMonths(1), dueDay));
        }
        return paid.signum() > 0
                ? new BillState(BillStatus.PAID, paid, CreditCycle.dayOfMonth(current.plusMonths(1), dueDay))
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
