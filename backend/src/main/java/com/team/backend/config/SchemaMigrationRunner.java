package com.team.backend.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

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
            List<Map<String, Object>> cols = jdbcTemplate.queryForList(
                "SELECT COLUMN_TYPE, IS_NULLABLE FROM INFORMATION_SCHEMA.COLUMNS " +
                "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'tests_techniques' AND COLUMN_NAME = 'offre_id'"
            );
            if (!cols.isEmpty()) {
                String isNullable = String.valueOf(cols.get(0).get("IS_NULLABLE"));
                String colType = String.valueOf(cols.get(0).get("COLUMN_TYPE"));
                if ("NO".equalsIgnoreCase(isNullable)) {
                    log.info("Migrating tests_techniques.offre_id ({}) from NOT NULL to NULL...", colType);

                    // Drop any FK constraint on tests_techniques.offre_id first so MySQL allows modifying nullability
                    List<String> fkNames = jdbcTemplate.queryForList(
                        "SELECT CONSTRAINT_NAME FROM INFORMATION_SCHEMA.KEY_COLUMN_USAGE " +
                        "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'tests_techniques' " +
                        "AND COLUMN_NAME = 'offre_id' AND REFERENCED_TABLE_NAME IS NOT NULL",
                        String.class
                    );
                    for (String fk : fkNames) {
                        if (fk != null && fk.matches("^[A-Za-z0-9_]+$")) {
                            jdbcTemplate.execute("ALTER TABLE tests_techniques DROP FOREIGN KEY `" + fk + "`");
                            log.info("Dropped FK {} on tests_techniques.offre_id", fk);
                        }
                    }

                    // Validate colType strictly before interpolating
                    if (colType != null && colType.matches("^[A-Za-z0-9_()\\s]+$")) {
                        jdbcTemplate.execute("ALTER TABLE tests_techniques MODIFY COLUMN offre_id " + colType + " NULL");
                        log.info("Successfully altered tests_techniques.offre_id to {} NULL.", colType);
                    }
                }
            }

            // Backfill entreprise_id on legacy tests that only had offre_id
            jdbcTemplate.execute(
                "UPDATE tests_techniques t INNER JOIN offres o ON t.offre_id = o.id " +
                "SET t.entreprise_id = o.entreprise_id WHERE t.entreprise_id IS NULL"
            );
        } catch (Exception e) {
            // Expected on H2 in dev tests (no MySQL DATABASE() function); log cleanly on MySQL
            log.warn("SchemaMigrationRunner note: {}", e.getMessage());
        }
    }
}
