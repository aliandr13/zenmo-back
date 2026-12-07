package com.github.aliandr13.zenmo.support;

import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * One PostgreSQL 18 container for all integration tests in this JVM. Import it with
 * {@code @ImportTestcontainers(PostgresTestcontainer.class)}; {@code @ServiceConnection} points the datasource at it,
 * and Flyway builds the schema from {@code zenmo-migrate}'s migrations on first use (later contexts find it current).
 * Started once here rather than declared as a bean, which would start one container per cached Spring context.
 * Needs Docker: without it the integration tests fail (use {@code -DskipITs} to skip them).
 */
public final class PostgresTestcontainer {

    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18");

    static {
        POSTGRES.start(); // stopped by Testcontainers' Ryuk when the JVM exits
    }

    private PostgresTestcontainer() {
    }
}
