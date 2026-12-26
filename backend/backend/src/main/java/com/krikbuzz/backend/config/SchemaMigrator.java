package com.krikbuzz.backend.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class SchemaMigrator implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SchemaMigrator.class);

    private static final List<String> STATEMENTS = List.of(
            // uniqueness is now per match cycle (the same innings/over exists in every cycle)
            "ALTER TABLE innings DROP CONSTRAINT IF EXISTS uk_innings_match_number",
            "ALTER TABLE predictions DROP CONSTRAINT IF EXISTS uk_predictions_user_match_innings_over",
            // at most one active cycle per public match id
            "CREATE UNIQUE INDEX IF NOT EXISTS uk_match_cycles_one_active ON match_cycles (match_id) WHERE active = true"
    );

    private final JdbcTemplate jdbcTemplate;

    public SchemaMigrator(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void run(ApplicationArguments args) {
        for (String sql : STATEMENTS) {
            try {
                jdbcTemplate.execute(sql);
            } catch (DataAccessException ex) {
                log.warn("Schema statement skipped ({}): {}", sql, ex.getMostSpecificCause().getMessage());
            }
        }
    }
}