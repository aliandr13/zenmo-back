package com.github.aliandr13.zenmo.statement.dto;

import com.github.aliandr13.zenmo.statement.PaidStatement;
import com.github.aliandr13.zenmo.statement.Statement;
import com.github.aliandr13.zenmo.statement.StatementStatus;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.assertj.core.api.Assertions.assertThat;

class StatementResponseTest {

    private static final LocalDate DUE = LocalDate.of(2026, 12, 22);

    @ParameterizedTest
    @CsvSource({
        // balance, paid, today, remaining, status
        "450.00, 0, 2026-12-10, 450.00, DUE",
        "450.00, 0, 2026-12-22, 450.00, DUE",
        "450.00, 100.00, 2026-12-22, 350.00, PARTIAL",
        "450.00, 0, 2026-12-23, 450.00, OVERDUE",
        "450.00, 100.00, 2026-12-23, 350.00, OVERDUE",
        "450.00, 450.00, 2026-12-10, 0, PAID",
        "450.00, 500.00, 2026-12-23, 0, PAID",
        "0, 0, 2026-12-23, 0, PAID",
        "-20.00, 0, 2026-12-23, 0, PAID",
    })
    void fromComputesRemainingAndStatus(String balance, String paid, LocalDate today, String remaining,
                                        StatementStatus status) {
        StatementResponse r = StatementResponse.from(paidStatement(balance, paid), today);

        assertThat(r.balance()).isEqualByComparingTo(balance);
        assertThat(r.paid()).isEqualByComparingTo(paid);
        assertThat(r.remaining()).isEqualByComparingTo(remaining);
        assertThat(r.status()).isEqualTo(status);
    }

    @Test
    void fromCopiesStatementFields() {
        PaidStatement ps = paidStatement("10.00", "0");
        Statement s = ps.statement();

        StatementResponse r = StatementResponse.from(ps, DUE);

        assertThat(r.id()).isEqualTo(s.getId());
        assertThat(r.accountId()).isEqualTo(s.getAccountId());
        assertThat(r.closingDate()).isEqualTo(s.getClosingDate());
        assertThat(r.dueDate()).isEqualTo(DUE);
    }

    private static PaidStatement paidStatement(String balance, String paid) {
        return new PaidStatement(Statement.builder()
                .id(UUID.randomUUID())
                .accountId(UUID.randomUUID())
                .closingDate(LocalDate.of(2026, 11, 28))
                .dueDate(DUE)
                .balance(new BigDecimal(balance))
                .build(), new BigDecimal(paid));
    }
}
