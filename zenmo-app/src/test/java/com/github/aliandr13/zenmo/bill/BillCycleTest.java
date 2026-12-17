package com.github.aliandr13.zenmo.bill;

import java.time.LocalDate;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.assertj.core.api.Assertions.assertThat;

class BillCycleTest {

    @ParameterizedTest(name = "due day {0}, today {1} -> {2}")
    @CsvSource({
        "15, 2026-12-10, 2026-12-15", // later this month
        "15, 2026-12-15, 2026-12-15", // due today: still upcoming
        "15, 2026-12-16, 2027-01-15", // passed: next month, across the year end
        "31, 2026-02-01, 2026-02-28", // day past month end -> last day
        "31, 2028-02-01, 2028-02-29", // leap year
        "31, 2026-02-28, 2026-02-28", // due today on the clamped day
        "31, 2026-03-01, 2026-03-31",
        "30, 2026-01-31, 2026-02-28", // passed on the 30th; February has no 30th
        "31, 2026-01-31, 2026-01-31",
        "1, 2026-01-02, 2026-02-01",
    })
    void nextDueDate(int dueDay, LocalDate today, LocalDate expected) {
        assertThat(BillCycle.nextDueDate(dueDay, today)).isEqualTo(expected);
    }
}
