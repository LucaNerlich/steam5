package org.steam5.db;

import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V6 is a single DROP INDEX IF EXISTS, so a mistyped or renamed index would succeed
 * silently and leave the duplicate btree this migration exists to remove. Pin the name to
 * the baseline that creates it, the same way EnumConstraintMigrationTest pins V5.
 */
class SeasonDateIndexMigrationTest {

    @Test
    void v6DropsTheIndexTheBaselineCreates() throws Exception {
        final String v6 = resource("/db/migration/V6__drop_duplicate_season_date_index.sql");
        final String baseline = resource("/db/migration/V1__baseline.sql");

        assertTrue(v6.contains("DROP INDEX IF EXISTS ix_season_dates;"),
                "V6 must drop ix_season_dates");
        assertTrue(baseline.contains("CREATE INDEX ix_season_dates"),
                "ix_season_dates is not created by the baseline V6 targets");
    }

    private static String resource(String path) throws Exception {
        try (InputStream in = SeasonDateIndexMigrationTest.class.getResourceAsStream(path)) {
            if (in == null) throw new IllegalStateException("missing " + path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
