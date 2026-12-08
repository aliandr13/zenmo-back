package com.github.aliandr13.zenmo.statement;

import java.time.LocalDate;
import java.time.YearMonth;

/**
 * Date rules of a credit card's monthly cycle. A day of month past the end of a month (e.g. 31 in April) falls on the
 * month's last day. Same rules as the {@code V7__statement.sql} data migration.
 */
public final class CreditCycle {

    private CreditCycle() {
    }

    /**
     * Returns the {@code dayOfMonth} of the given month, clamped to the month's last day.
     */
    public static LocalDate dayOfMonth(YearMonth month, int dayOfMonth) {
        return month.atDay(Math.min(dayOfMonth, month.lengthOfMonth()));
    }

    /**
     * Returns the most recent closing date strictly before {@code today}: the latest statement period that has ended
     * (a period closes at the end of its closing day).
     */
    public static LocalDate lastClosingDate(int closingDay, LocalDate today) {
        YearMonth month = YearMonth.from(today);
        LocalDate closing = dayOfMonth(month, closingDay);
        return closing.isBefore(today) ? closing : dayOfMonth(month.minusMonths(1), closingDay);
    }

    /**
     * Returns the first payment due date after {@code closingDate}.
     */
    public static LocalDate dueDateAfter(int paymentDueDay, LocalDate closingDate) {
        YearMonth month = YearMonth.from(closingDate);
        LocalDate due = dayOfMonth(month, paymentDueDay);
        return due.isAfter(closingDate) ? due : dayOfMonth(month.plusMonths(1), paymentDueDay);
    }
}
