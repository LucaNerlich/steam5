package org.steam5.repository;

import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Query;

import java.time.LocalDate;
import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The collapsed pick query is this PR's whole substance and every test mocks the
 * repository, so nothing would fail if the date window or an anti-join changed. Pin the
 * SQL text by reflection, the pattern used elsewhere in this package (no DB harness).
 */
class SteamAppReviewsQueryTest {

    @Test
    void findRandomAppIdsKeepsTheWindowAndBothAntiJoins() throws Exception {
        final Method method = SteamAppReviewsRepository.class
                .getMethod("findRandomAppIds", LocalDate.class, int.class, int.class,
                        org.springframework.data.domain.Pageable.class);
        final String sql = method.getAnnotation(Query.class).value();

        assertTrue(sql.contains("BETWEEN :lower AND :upper"), "bucket bounds changed");
        assertTrue(sql.contains("p.pick_date >= :sinceDate"), "do-not-repeat window changed");
        assertTrue(sql.contains("FROM review_game_pick p"), "pick anti-join lost");
        assertTrue(sql.contains("FROM excluded_app x"), "excluded-app anti-join lost");
        assertTrue(method.getAnnotation(Query.class).nativeQuery(), "must stay native");
    }
}
