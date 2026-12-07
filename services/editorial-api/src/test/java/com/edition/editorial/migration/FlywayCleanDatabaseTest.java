package com.edition.editorial.migration;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("postgres-test")
@EnabledIfSystemProperty(named = "edition.postgres.integration", matches = "true")
class FlywayCleanDatabaseTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void appliesTheLegacyCompatibleSchemaAndPreservesTextIdentifiers() {
        Integer tableCount = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM information_schema.tables
                WHERE table_schema = 'public'
                  AND table_name IN (
                    'Publication', 'User', 'Author', 'Article', 'ArticleVersion', 'MediaAsset'
                  )
                """, Integer.class);

        assertThat(tableCount).isEqualTo(6);

        String articleIdType = jdbcTemplate.queryForObject("""
                SELECT data_type
                FROM information_schema.columns
                WHERE table_schema = 'public'
                  AND table_name = 'Article'
                  AND column_name = 'id'
                """, String.class);

        assertThat(articleIdType).isEqualTo("text");

        Integer successfulBaseline = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM flyway_schema_history
                WHERE version = '1' AND success = TRUE
                """, Integer.class);

        assertThat(successfulBaseline).isEqualTo(1);
    }
}
