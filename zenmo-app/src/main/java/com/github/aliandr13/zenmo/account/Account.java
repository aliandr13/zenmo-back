package com.github.aliandr13.zenmo.account;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Account domain object (plain POJO).
 */
@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
public class Account {

    private UUID id;
    private UUID userId;
    private String name;
    private AccountType type;
    private String currency;
    private BigDecimal creditLimit;
    private BigDecimal currentBalance;
    private Integer paymentDueDay;
    private Integer closingDay;
    private boolean archived;
    /** LOAN only: the amount borrowed (original principal). */
    private BigDecimal loanAmount;
    /** LOAN only: the day the loan started. */
    private LocalDate loanStartDate;
    /** LOAN only, optional: the regular monthly payment (prefills the payment form). */
    private BigDecimal monthlyPayment;
    private Instant createdAt;
}
