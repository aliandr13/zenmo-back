package com.github.aliandr13.zenmo.account;

/**
 * Columns of the {@code account} table that an update may change. The column names are fixed here, so an UPDATE built
 * from them never contains user input (values are always bound as parameters).
 */
public enum AccountColumn {
    NAME("name"),
    TYPE("type"),
    CURRENCY("currency"),
    CREDIT_LIMIT("credit_limit"),
    CURRENT_BALANCE("current_balance"),
    STATEMENT_BALANCE("statement_balance"),
    PAYMENT_DUE_DAY("payment_due_day"),
    CLOSING_DAY("closing_day");

    private final String column;

    AccountColumn(String column) {
        this.column = column;
    }

    /**
     * Returns the SQL column name.
     */
    public String column() {
        return column;
    }
}
