package com.krikbuzz.backend.config;

import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/** With SPRING_PROFILES_ACTIVE=prod the application refuses to start on dev defaults. */
@Component
@Profile("prod")
public class ProductionConfigGuard {

    public ProductionConfigGuard(Environment env) {
        validate(env);
    }

    public static void validate(Environment env) {
        List<String> problems = new ArrayList<>();

        String secret = env.getProperty("jwt.secret", "");
        if (secret.length() < 32 || secret.contains("dev-only") || secret.contains("change-me")) {
            problems.add("JWT_SECRET must be a random value of at least 32 characters (the built-in default is public)");
        }
        String dbPassword = env.getProperty("spring.datasource.password", "");
        if (dbPassword.isBlank() || "postgres".equals(dbPassword)) {
            problems.add("DB_PASSWORD must be set to a non-default value");
        }
        String origins = env.getProperty("app.cors.allowed-origins", "");
        if (origins.isBlank() || origins.contains("localhost") || origins.contains("127.0.0.1")) {
            problems.add("CORS_ALLOWED_ORIGINS must list the production site, not localhost");
        }
        String ddl = env.getProperty("spring.jpa.hibernate.ddl-auto", "");
        if (ddl.startsWith("create")) {
            problems.add("spring.jpa.hibernate.ddl-auto=" + ddl + " would delete data; use update or validate");
        }
        String adminEmail = env.getProperty("admin.email", "");
        if (!adminEmail.isBlank() && env.getProperty("admin.password", "").length() < 12) {
            problems.add("ADMIN_PASSWORD must be at least 12 characters when ADMIN_EMAIL is set");
        }

        if (!problems.isEmpty()) {
            throw new IllegalStateException("Refusing to start with an unsafe production configuration:\n - "
                    + String.join("\n - ", problems));
        }
    }
}