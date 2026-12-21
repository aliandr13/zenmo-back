package com.github.aliandr13.zenmo.bill;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * A recurring monthly bill (phone, rent, electricity ...), due on {@code dueDay} of every month.
 */
@Data
@Builder(toBuilder = true)
@AllArgsConstructor
@NoArgsConstructor
public class Bill {

    private UUID id;
    private UUID userId;
    private String name;
    /** Day of month, 1–31; a day past the end of a month falls on the month's last day. */
    private int dueDay;
    private BigDecimal expectedAmount;
    private String currency;
    /** Optional paying account. */
    private UUID accountId;
    private Instant createdAt;
    /**
     * When paid-state tracking started: cycles due on or before its day count as paid. {@code createdAt} for a new
     * bill, the time of the change when its due day changes.
     */
    private Instant trackedSince;
}
