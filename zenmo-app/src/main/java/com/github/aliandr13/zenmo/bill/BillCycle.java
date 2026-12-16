package com.github.aliandr13.zenmo.bill;

import com.github.aliandr13.zenmo.statement.CreditCycle;
import java.time.LocalDate;
import java.time.YearMonth;

/**
 * Date rules of a monthly bill. A due day past the end of a month (e.g. 31 in February) falls on the month's last day,
 * as in {@link CreditCycle}.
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
}
