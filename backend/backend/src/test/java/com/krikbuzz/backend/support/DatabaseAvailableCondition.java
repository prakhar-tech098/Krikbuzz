package com.krikbuzz.backend.support;

import org.junit.jupiter.api.extension.ConditionEvaluationResult;
import org.junit.jupiter.api.extension.ExecutionCondition;
import org.junit.jupiter.api.extension.ExtensionContext;

import java.sql.Connection;
import java.sql.DriverManager;

/** Skips (and says so) the integration tests when PostgreSQL is not reachable; fails instead when REQUIRE_INTEGRATION_TESTS=true. */
public class DatabaseAvailableCondition implements ExecutionCondition {

    private static volatile ConditionEvaluationResult cached;

    @Override
    public ConditionEvaluationResult evaluateExecutionCondition(ExtensionContext context) {
        if (cached == null) {
            synchronized (DatabaseAvailableCondition.class) {
                if (cached == null) {
                    cached = probe();
                }
            }
        }
        return cached;
    }

    private static ConditionEvaluationResult probe() {
        String url = env("TEST_DB_URL", "jdbc:postgresql://localhost:5432/krikbuzz_test");
        String user = env("TEST_DB_USERNAME", "postgres");
        String password = env("TEST_DB_PASSWORD", "");
        try {
            DriverManager.setLoginTimeout(3);
            try (Connection ignored = DriverManager.getConnection(url, user, password)) {
                return ConditionEvaluationResult.enabled("PostgreSQL test database reachable");
            }
        } catch (Exception ex) {
            if ("true".equalsIgnoreCase(System.getenv("REQUIRE_INTEGRATION_TESTS"))) {
                throw new IllegalStateException("REQUIRE_INTEGRATION_TESTS=true but the test database is unreachable at "
                        + url + ": " + ex.getMessage(), ex);
            }
            return ConditionEvaluationResult.disabled("PostgreSQL test database not reachable at " + url
                    + " (" + ex.getMessage() + "). Integration tests SKIPPED, not passed.");
        }
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            value = System.getProperty(name);
        }
        return value == null || value.isBlank() ? fallback : value;
    }
}