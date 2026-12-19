package com.github.aliandr13.zenmo.transaction.dto;

import com.github.aliandr13.zenmo.transaction.Transaction;
import com.github.aliandr13.zenmo.transaction.TransactionStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Response DTO for a transaction. For one leg of a transfer, {@code transferId} is set and
 * {@code counterpartAccountId} is the account of the other leg ({@code null} if that account was deleted). Responses of
 * create/update of a regular transaction have both {@code null}. {@code loanPaymentId} is set for the parts of a loan
 * payment, which are changed only through {@code /api/accounts/{id}/loan-payments}. {@code billId} is set for an
 * expense that pays a bill.
 */
public record TransactionResponse(
        UUID id,
        UUID accountId,
        UUID categoryId,
        LocalDate transactionDate,
        LocalDate postDate,
        BigDecimal amount,
        String currency,
        String description,
        String merchant,
        TransactionStatus status,
        Instant createdAt,
        UUID transferId,
        UUID counterpartAccountId,
        UUID loanPaymentId,
        UUID billId
) {
    /**
     * Builds a response from an entity.
     */
    public static TransactionResponse from(Transaction t) {
        return new TransactionResponse(
                t.getId(),
                t.getAccountId(),
                t.getCategoryId(),
                t.getTransactionDate(),
                t.getPostDate(),
                t.getAmount(),
                t.getCurrency(),
                t.getDescription(),
                t.getMerchant(),
                t.getStatus(),
                t.getCreatedAt(),
                t.getTransferId(),
                t.getCounterpartAccountId(),
                t.getLoanPaymentId(),
                t.getBillId()
        );
    }
}
