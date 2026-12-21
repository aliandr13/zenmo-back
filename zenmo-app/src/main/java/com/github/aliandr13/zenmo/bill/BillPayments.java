package com.github.aliandr13.zenmo.bill;

import java.time.LocalDate;
import java.util.List;

/**
 * The payments of one bill that the paid state needs.
 *
 * @param lastPaidDate date of the newest linked transaction, of any age
 * @param recent linked transactions dated on or after the date the query was given, oldest first (by date, then by
 *     creation)
 */
public record BillPayments(LocalDate lastPaidDate, List<BillPayment> recent) {

    /** No linked transactions. */
    public static final BillPayments NONE = new BillPayments(null, List.of());
}
