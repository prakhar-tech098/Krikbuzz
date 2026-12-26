package com.krikbuzz.backend.deploy;

import com.krikbuzz.backend.config.ProductionConfigGuard;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProductionConfigGuardTest {

    private MockEnvironment safe() {
        return new MockEnvironment()
                .withProperty("jwt.secret", "k3J9xQ2vL8mZp0Wd7RtYh4NcB6sFa1Ue5GoXiTq3Vb9")
                .withProperty("spring.datasource.password", "a-real-database-password")
                .withProperty("app.cors.allowed-origins", "https://krikbuzz.example.com")
                .withProperty("spring.jpa.hibernate.ddl-auto", "update")
                .withProperty("admin.email", "admin@krikbuzz.example.com")
                .withProperty("admin.password", "a-very-long-admin-password");
    }

    @Test
    void aProperProductionConfigurationStarts() {
        assertThatCode(() -> ProductionConfigGuard.validate(safe())).doesNotThrowAnyException();
    }

    @Test
    void theBuiltInDevelopmentJwtSecretIsRejected() {
        MockEnvironment env = safe().withProperty("jwt.secret", "krikbuzz-live-dev-only-secret-key-change-me-in-production-2026");
        assertThatThrownBy(() -> ProductionConfigGuard.validate(env)).hasMessageContaining("JWT_SECRET");
    }

    @Test
    void aShortJwtSecretIsRejected() {
        assertThatThrownBy(() -> ProductionConfigGuard.validate(safe().withProperty("jwt.secret", "short")))
                .hasMessageContaining("JWT_SECRET");
    }

    @Test
    void theDefaultDatabasePasswordIsRejected() {
        assertThatThrownBy(() -> ProductionConfigGuard.validate(safe().withProperty("spring.datasource.password", "postgres")))
                .hasMessageContaining("DB_PASSWORD");
    }

    @Test
    void localhostCorsOriginsAreRejected() {
        assertThatThrownBy(() -> ProductionConfigGuard.validate(
                safe().withProperty("app.cors.allowed-origins", "http://localhost:5173")))
                .hasMessageContaining("CORS_ALLOWED_ORIGINS");
    }

    @Test
    void destructiveSchemaModesAreRejected() {
        assertThatThrownBy(() -> ProductionConfigGuard.validate(
                safe().withProperty("spring.jpa.hibernate.ddl-auto", "create-drop")))
                .hasMessageContaining("ddl-auto");
    }

    @Test
    void aWeakAdminPasswordIsRejectedAndEveryProblemIsReportedAtOnce() {
        MockEnvironment env = safe().withProperty("admin.password", "short")
                .withProperty("jwt.secret", "short");
        assertThatThrownBy(() -> ProductionConfigGuard.validate(env))
                .hasMessageContaining("ADMIN_PASSWORD").hasMessageContaining("JWT_SECRET");
        assertThat(true).isTrue();
    }
}