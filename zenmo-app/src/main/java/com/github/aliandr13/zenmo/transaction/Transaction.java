package com.github.aliandr13.zenmo.transaction;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Transaction domain object (plain POJO).
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Transaction {

    private UUID id;
    private UUID userId;
    private UUID accountId;
    private UUID categoryId;
    private LocalDate transactionDate;
    private LocalDate postDate;
    private BigDecimal amount;
    private String currency;
    private String description;
    private String merchant;
    private TransactionStatus status;
    private Instant createdAt;
    /**
     * Id shared by the two legs of a transfer between accounts; {@code null} for a regular transaction.
     */
    private UUID transferId;
    /**
     * Account of the other leg of a transfer. Read-only: filled by the list and get-by-id queries (joined from the
     * other leg; {@code null} if that account was deleted), never stored.
     */
    private UUID counterpartAccountId;
    /**
     * The loan payment this transaction belongs to (a transfer leg, the payment on the loan, or its interest);
     * {@code null} otherwise. Such transactions are changed only through the loan payment endpoints.
     */
    private UUID loanPaymentId;
    /**
     * The bill this expense pays; {@code null} otherwise. Only a plain expense (negative amount, not a transfer leg or
     * a loan payment part) can pay a bill.
     */
    private UUID billId;
}
