package com.github.aliandr13.zenmo.bill;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * A transaction linked to a bill, as the paid state needs it.
 *
 * @param date the transaction date (decides the cycle)
 * @param amount the amount paid, positive (the expense's amount negated)
 */
public record BillPayment(LocalDate date, BigDecimal amount) {
}
