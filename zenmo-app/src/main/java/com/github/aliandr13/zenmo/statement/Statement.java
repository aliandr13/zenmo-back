package com.github.aliandr13.zenmo.statement;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * A closed statement period of a credit card account (plain POJO). {@code balance} is the amount billed at closing,
 * positive when owed.
 */
@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
public class Statement {

    private UUID id;
    private UUID userId;
    private UUID accountId;
    private LocalDate closingDate;
    private LocalDate dueDate;
    private BigDecimal balance;
    private Instant createdAt;
}
