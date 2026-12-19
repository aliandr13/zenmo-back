package com.github.aliandr13.zenmo.bill;

import com.github.aliandr13.zenmo.bill.BillCycle.BillState;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.assertj.core.api.Assertions.assertThat;

class BillCycleTest {

    private static final LocalDate LONG_AGO = LocalDate.of(2025, 1, 1);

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

    @ParameterizedTest(name = "today {0} -> {1}")
    @CsvSource({
        "2026-12-16, 2026-10-01",
        "2027-01-05, 2026-11-01", // across the year end
    })
    void paymentsFromCoversThePreviousCycleOfAnyDueDay(LocalDate today, LocalDate expected) {
        assertThat(BillCycle.paymentsFrom(today)).isEqualTo(expected);
    }

    @Test
    void unpaidBeforeTheDueDateIsDue() {
        assertState(state(15, LONG_AGO, "2026-12-10", "2026-11-10"), BillStatus.DUE, "0", "2026-12-15");
    }

    @Test
    void paymentEarlyInTheCycleCountsTowardItsDueDate() {
        // A payment on the 3rd counts toward the 15th; the next due date moves to next month.
        assertState(state(15, LONG_AGO, "2026-12-10", "2026-11-14", "2026-12-03"), BillStatus.PAID, "10", "2027-01-15");
    }

    @Test
    void paymentOnThePreviousDueDateBelongsToThePreviousCycle() {
        assertState(state(15, LONG_AGO, "2026-12-10", "2026-11-15"), BillStatus.DUE, "0", "2026-12-15");
    }

    @Test
    void paymentOnTheDueDateBelongsToTheCurrentCycle() {
        assertState(state(15, LONG_AGO, "2026-12-15", "2026-11-15", "2026-12-15"), BillStatus.PAID, "10", "2027-01-15");
    }

    @Test
    void paymentsOfTheCycleAreSummed() {
        assertState(state(15, LONG_AGO, "2026-12-10", "2026-11-15", "2026-12-01", "2026-12-02"),
                BillStatus.PAID, "20", "2027-01-15");
    }

    @Test
    void unpaidPastTheDueDateIsOverdueWithTheMissedDate() {
        assertState(state(15, LONG_AGO, "2026-12-16", "2026-11-15"), BillStatus.OVERDUE, "0", "2026-12-15");
    }

    @Test
    void latePaymentSettlesTheMissedCycleAndTheBillIsDueAgain() {
        assertState(state(15, LONG_AGO, "2026-12-20", "2026-12-18"), BillStatus.DUE, "0", "2027-01-15");
    }

    @Test
    void theFirstPaymentAfterAMissedCycleIsTheLateOneWhateverItsDate() {
        // Oct 15 missed: Nov 1 pays October, Nov 2 pays November.
        assertState(state(15, LONG_AGO, "2026-11-03", "2026-11-01", "2026-11-02"), BillStatus.PAID, "10", "2026-12-15");
        assertState(state(15, LONG_AGO, "2026-11-14", "2026-11-14"), BillStatus.DUE, "0", "2026-11-15");
    }

    @Test
    void aMissedMonthClearsOnceAPaymentComes() {
        // Oct 15 missed, then Nov 10 and Dec 10: Nov 10 settles October, Dec 10 pays December.
        String[] payments = {"2026-11-10", "2026-12-10"};
        assertState(state(15, LONG_AGO, "2026-11-11", "2026-11-10"), BillStatus.DUE, "0", "2026-11-15");
        assertState(state(15, LONG_AGO, "2026-12-11", payments), BillStatus.PAID, "10", "2027-01-15");
        assertState(state(15, LONG_AGO, "2026-12-16", payments), BillStatus.DUE, "0", "2027-01-15");
    }

    @Test
    void payingEarlyEveryMonthDoesNotChainAMissedMonth() {
        // Due on the 28th, paid on the 5th; Oct 28 missed. Nov 5 settles October; every later month is paid.
        String[] payments = {"2026-11-05", "2026-12-05"};
        assertState(state(28, LONG_AGO, "2026-12-10", payments), BillStatus.PAID, "10", "2027-01-28");
        assertState(state(28, LONG_AGO, "2027-01-10", "2026-12-05", "2027-01-05"), BillStatus.PAID, "10",
                "2027-02-28");
    }

    @Test
    void afterOneLatePaymentASkippedNextMonthIsNotReported() {
        // The accepted cost of never chaining: Dec 18 paid the missed Dec 15, Jan 15 is skipped, yet Jan 16 shows Feb 15
        // as due (Jan 15 was shown as due until then); Feb 15 skipped too is overdue.
        assertState(state(15, LONG_AGO, "2027-01-16", "2026-12-18"), BillStatus.DUE, "0", "2027-02-15");
        assertState(state(15, LONG_AGO, "2027-02-16", "2026-12-18"), BillStatus.OVERDUE, "0", "2027-02-15");
    }

    @Test
    void billTrackedAfterThePreviousDueDateIsNotOverdue() {
        assertState(state(15, LocalDate.of(2026, 12, 16), "2026-12-16"), BillStatus.DUE, "0", "2027-01-15");
    }

    @Test
    void billTrackedOnThePreviousDueDateIsNotOverdue() {
        // Created on its due day (or tracked from V10 on that day): it may have been paid before.
        assertState(state(15, LocalDate.of(2026, 12, 15), "2026-12-16"), BillStatus.DUE, "0", "2027-01-15");
    }

    @Test
    void billTrackedTheDayBeforeTheDueDateCanBeOverdue() {
        assertState(state(15, LocalDate.of(2026, 12, 14), "2026-12-16"), BillStatus.OVERDUE, "0", "2026-12-15");
    }

    @Test
    void dueDay31InFebruaryFallsOnTheLastDay() {
        // Cycle of Feb 28: Jan 31 (excluded) .. Feb 28; then Mar 1 .. Mar 31.
        assertState(state(31, LONG_AGO, "2026-02-20", "2026-01-31"), BillStatus.DUE, "0", "2026-02-28");
        assertState(state(31, LONG_AGO, "2026-02-20", "2026-01-30", "2026-02-01"), BillStatus.PAID, "10", "2026-03-31");
        assertState(state(31, LONG_AGO, "2026-03-01", "2026-02-28"), BillStatus.DUE, "0", "2026-03-31");
        assertState(state(31, LONG_AGO, "2026-03-01", "2026-02-28", "2026-03-01"), BillStatus.PAID, "10", "2026-04-30");
    }

    /** The state with a payment of 10.00 on each of {@code dates} (oldest first). */
    private static BillState state(int dueDay, LocalDate trackedFrom, String today, String... dates) {
        List<BillPayment> payments = Arrays.stream(dates)
                .map(d -> new BillPayment(LocalDate.parse(d), new BigDecimal("10.00")))
                .toList();
        return BillCycle.state(dueDay, trackedFrom, LocalDate.parse(today), payments);
    }

    private static void assertState(BillState state, BillStatus status, String paid, String nextDueDate) {
        assertThat(state.status()).isEqualTo(status);
        assertThat(state.paidThisCycle()).isEqualByComparingTo(paid);
        assertThat(state.nextDueDate()).isEqualTo(LocalDate.parse(nextDueDate));
    }
}
