package com.github.aliandr13.zenmo.loan;

import com.github.aliandr13.zenmo.transaction.TransactionStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * One payment of a loan (plain POJO). The money moves in the transactions that carry its id
 * ({@code transactions.loan_payment_id}); see {@link LoanPaymentService}.
 */
@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
public class LoanPayment {

    private UUID id;
    private UUID userId;
    /** The loan account. */
    private UUID accountId;
    private LocalDate paymentDate;
    /** Set only when {@link #status} is POSTED. */
    private LocalDate postDate;
    private TransactionStatus status;
    private BigDecimal total;
    private BigDecimal interest;
    private Instant createdAt;
    /**
     * Read-only (history query): the account the payment was made from, i.e. the account of the outgoing transfer leg;
     * {@code null} for a payment without one, or when that account was deleted.
     */
    private UUID fromAccountId;
    /** Read-only (history query): the transfer of a payment made from an account, else {@code null}. */
    private UUID transferId;
    /** Read-only (history query): the category of the interest transaction, if any. */
    private UUID interestCategoryId;

    /**
     * The part of {@link #total} that paid down the loan.
     */
    public BigDecimal principal() {
        return total.subtract(interest);
    }
}
