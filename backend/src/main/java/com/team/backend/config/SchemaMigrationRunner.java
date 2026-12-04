package com.team.backend.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Ensures existing MySQL tables allow nullable offre_id on tests_techniques
 * so companies can create reusable standalone QCM tests before creating an offer.
 */
@Component
public class SchemaMigrationRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SchemaMigrationRunner.class);
    private final JdbcTemplate jdbcTemplate;

    public SchemaMigrationRunner(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            jdbcTemplate.execute("ALTER TABLE tests_techniques MODIFY COLUMN offre_id BIGINT NULL");
            log.info("Verified tests_techniques.offre_id is nullable (MySQL).");
        } catch (Exception e) {
            // H2 / PostgreSQL or already migrated — safe to ignore
            log.debug("Skipped MySQL MODIFY COLUMN for tests_techniques.offre_id: {}", e.getMessage());
        }
    }
}
