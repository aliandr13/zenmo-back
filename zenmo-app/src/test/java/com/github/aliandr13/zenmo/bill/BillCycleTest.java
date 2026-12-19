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
    /** Tracked from Nov 1, 2026: Nov 15 is the first due date that can be missed. */
    private static final LocalDate NOV_1 = LocalDate.of(2026, 11, 1);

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
        "2026-12-16, 2025-11-01", // 13 months back: the start of the oldest replayed cycle
        "2027-01-05, 2025-12-01", // across the year end
    })
    void paymentsFromCoversTheReplayedCyclesOfAnyDueDay(LocalDate today, LocalDate expected) {
        assertThat(BillCycle.paymentsFrom(today)).isEqualTo(expected);
    }

    @Test
    void unpaidBeforeTheDueDateIsDue() {
        assertState(state(15, NOV_1, "2026-12-10", "2026-11-10"), BillStatus.DUE, "0", "2026-12-15");
    }

    @Test
    void paymentEarlyInTheCycleCountsTowardItsDueDate() {
        // A payment on the 3rd counts toward the 15th; the next due date moves to next month.
        assertState(state(15, NOV_1, "2026-12-10", "2026-11-14", "2026-12-03"), BillStatus.PAID, "10", "2027-01-15");
    }

    @Test
    void paymentOnThePreviousDueDateBelongsToThePreviousCycle() {
        assertState(state(15, NOV_1, "2026-12-10", "2026-11-15"), BillStatus.DUE, "0", "2026-12-15");
    }

    @Test
    void paymentOnTheDueDateBelongsToTheCurrentCycle() {
        assertState(state(15, NOV_1, "2026-12-15", "2026-11-15", "2026-12-15"), BillStatus.PAID, "10", "2027-01-15");
    }

    @Test
    void paymentsOfTheCycleAreSummed() {
        assertState(state(15, NOV_1, "2026-12-10", "2026-11-15", "2026-12-01", "2026-12-02"),
                BillStatus.PAID, "20", "2027-01-15");
    }

    @Test
    void unpaidPastTheDueDateIsOverdueWithTheMissedDate() {
        assertState(state(15, NOV_1, "2026-12-16", "2026-11-15"), BillStatus.OVERDUE, "0", "2026-12-15");
    }

    @Test
    void latePaymentSettlesTheMissedCycleAndTheBillIsDueAgain() {
        assertState(state(15, NOV_1, "2026-12-20", "2026-11-15", "2026-12-18"), BillStatus.DUE, "0", "2027-01-15");
    }

    @Test
    void paymentsAfterTheLateOneCountTowardTheCurrentCycle() {
        assertState(state(15, NOV_1, "2026-12-20", "2026-11-15", "2026-12-18", "2026-12-19"),
                BillStatus.PAID, "10", "2027-02-15");
    }

    @Test
    void aLatePaymentCountsOnlyOnce() {
        // Dec 18 paid the missed Dec 15; nothing paid Jan 15, so that one is overdue (it fell in Jan 15's cycle).
        assertState(state(15, NOV_1, "2027-01-16", "2026-11-15", "2026-12-18"), BillStatus.OVERDUE, "0", "2027-01-15");
    }

    @Test
    void aMissedMonthClearsOnceALaterMonthIsPaidOnTime() {
        // Oct 15 missed; Nov 10 and Dec 10 are nearer their own due dates, so they pay Nov 15 and Dec 15.
        LocalDate oct1 = LocalDate.of(2026, 10, 1);
        String[] payments = {"2026-11-10", "2026-12-10"};
        // Before Nov 15 the missed Oct 15 is still reported, with Nov's own payment.
        assertState(state(15, oct1, "2026-11-11", payments), BillStatus.OVERDUE, "10", "2026-10-15");
        // After Nov 15 (Nov paid): Oct 15 is dropped.
        assertState(state(15, oct1, "2026-11-16", "2026-11-10"), BillStatus.DUE, "0", "2026-12-15");
        assertState(state(15, oct1, "2026-12-16", payments), BillStatus.DUE, "0", "2027-01-15");
    }

    @Test
    void theNearerDueDateDecidesWhatAPaymentAfterAMissedOnePays() {
        // Cycle Oct 15 (excluded) .. Nov 15, 31 days: Oct 30 is 15 days after the missed date and 16 before Nov 15.
        LocalDate oct1 = LocalDate.of(2026, 10, 1);
        assertState(state(15, oct1, "2026-11-10", "2026-10-30"), BillStatus.DUE, "0", "2026-11-15");
        assertState(state(15, oct1, "2026-11-10", "2026-10-31"), BillStatus.OVERDUE, "10", "2026-10-15");
    }

    @Test
    void alwaysPayingLateEachPaymentSettlesTheMonthBefore() {
        LocalDate sep1 = LocalDate.of(2026, 9, 1);
        String[] payments = {"2026-10-18", "2026-11-18", "2026-12-18"};
        assertState(state(15, sep1, "2026-12-20", payments), BillStatus.DUE, "0", "2027-01-15");
        assertState(state(15, sep1, "2027-01-16", payments), BillStatus.OVERDUE, "0", "2027-01-15");
    }

    @Test
    void onlyTheCycleThatJustEndedIsReported() {
        // Nothing paid for Dec 15 nor Jan 15: overdue reports Jan 15 only.
        assertState(state(15, LONG_AGO, "2027-01-20"), BillStatus.OVERDUE, "0", "2027-01-15");
    }

    @Test
    void cyclesBeforeTheReplayedOnesCountAsPaid() {
        // A payment 13 cycles back is outside the replay: the oldest replayed cycle (due 2025-12-15) is missed, and so
        // on; the result is the same as without it.
        assertState(state(15, LONG_AGO, "2026-12-10", "2025-11-20"), BillStatus.OVERDUE, "0", "2026-11-15");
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
        LocalDate feb1 = LocalDate.of(2026, 2, 1);
        assertState(state(31, feb1, "2026-02-20", "2026-01-31"), BillStatus.DUE, "0", "2026-02-28");
        assertState(state(31, feb1, "2026-02-20", "2026-01-30", "2026-02-01"), BillStatus.PAID, "10", "2026-03-31");
        assertState(state(31, feb1, "2026-03-01", "2026-02-28"), BillStatus.DUE, "0", "2026-03-31");
        assertState(state(31, feb1, "2026-03-01", "2026-02-28", "2026-03-01"), BillStatus.PAID, "10", "2026-04-30");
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
