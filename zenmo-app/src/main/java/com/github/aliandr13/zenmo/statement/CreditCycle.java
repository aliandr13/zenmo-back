package com.github.aliandr13.zenmo.statement;

import java.time.LocalDate;
import java.time.YearMonth;

/**
 * Date rules of a credit card's monthly cycle. A day of month past the end of a month (e.g. 31 in April) falls on the
 * month's last day. Same rules as the {@code V7__statement.sql} data migration.
 */
public final class CreditCycle {

    /**
     * How many days before the expected closing date a statement may close and still count as that period's: issuers
     * move the closing date, e.g. off a weekend (a later closing needs no tolerance; it is never before the expected
     * date).
     */
    public static final int EARLY_CLOSING_TOLERANCE_DAYS = 7;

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
     * Returns whether the latest closed period has no statement yet: there is no statement, or the latest one closed
     * more than {@link #EARLY_CLOSING_TOLERANCE_DAYS} days before the expected {@link #lastClosingDate}.
     *
     * <p>Known gap: right after {@code closingDay} moves earlier (e.g. 25 → 2), last period's statement can fall within
     * the tolerance of the new expected date, so that one prompt doesn't appear; the user can still add it.
     *
     * @param latestClosingDate the closing date of the card's latest statement; {@code null} when it has none
     */
    public static boolean statementMissing(int closingDay, LocalDate latestClosingDate, LocalDate today) {
        if (latestClosingDate == null) {
            return true;
        }
        LocalDate earliest = lastClosingDate(closingDay, today).minusDays(EARLY_CLOSING_TOLERANCE_DAYS);
        return latestClosingDate.isBefore(earliest);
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
