package com.github.aliandr13.zenmo.statement;

import java.time.LocalDate;
import java.time.YearMonth;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.assertj.core.api.Assertions.assertThat;

class CreditCycleTest {

    @ParameterizedTest
    @CsvSource({
        "2026-02, 31, 2026-02-28",
        "2028-02, 30, 2028-02-29",
        "2026-04, 31, 2026-04-30",
        "2026-04, 30, 2026-04-30",
        "2026-04, 1, 2026-04-01",
    })
    void dayOfMonthIsClampedToTheMonthsLastDay(String month, int day, LocalDate expected) {
        assertThat(CreditCycle.dayOfMonth(YearMonth.parse(month), day)).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({
        "28, 2026-12-07, 2026-11-28",
        // A period closes at the end of its closing day: on the closing day the latest closed one is last month's.
        "7, 2026-12-07, 2026-11-07",
        "6, 2026-12-07, 2026-12-06",
        "31, 2026-03-15, 2026-02-28",
        "31, 2026-03-01, 2026-02-28",
        "31, 2026-01-10, 2025-12-31",
        "30, 2028-03-01, 2028-02-29",
    })
    void lastClosingDateIsTheLatestClosingDayBeforeToday(int closingDay, LocalDate today, LocalDate expected) {
        assertThat(CreditCycle.lastClosingDate(closingDay, today)).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({
        "22, 2026-11-28, 2026-12-22",
        "30, 2026-12-05, 2026-12-30",
        // The same day as the closing date is due next month.
        "10, 2026-05-10, 2026-06-10",
        "1, 2026-12-07, 2027-01-01",
        "31, 2026-02-28, 2026-03-31",
        "29, 2026-01-30, 2026-02-28",
    })
    void dueDateAfterIsTheFirstDueDayAfterClosing(int dueDay, LocalDate closingDate, LocalDate expected) {
        assertThat(CreditCycle.dueDateAfter(dueDay, closingDate)).isEqualTo(expected);
    }
}
