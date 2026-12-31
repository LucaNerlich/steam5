package org.steam5.web;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.LocalDate;
import java.time.YearMonth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReviewGameStateControllerArchiveTest {

    private final ReviewGameStateControllerFixture fixture = new ReviewGameStateControllerFixture();

    @ParameterizedTest
    @ValueSource(strings = {"+999999999-12", "not-a-month"})
    void archiveMonth_rejectsInvalidOrOverflowingMonths(String month) {
        final var response = fixture.controller.archiveMonth(month);
        assertEquals(400, response.getStatusCode().value());
    }

    @Test
    void isHistoricalMonth_readsTheUtcDayNotTheHostClock() {
        // The archive month's cache header used YearMonth.now() (JVM default zone) while every
        // other consumer of the game calendar is UTC, so a host behind UTC marked the new month
        // historical and served it immutable for a year.
        assertTrue(ReviewGameStateController.isHistoricalMonth(
                YearMonth.of(2026, 10), LocalDate.of(2026, 11, 1)));
        assertFalse(ReviewGameStateController.isHistoricalMonth(
                YearMonth.of(2026, 11), LocalDate.of(2026, 11, 1)));
        // Not yet started: returns an empty list and must not be pinned for a year.
        assertFalse(ReviewGameStateController.isHistoricalMonth(
                YearMonth.of(2026, 12), LocalDate.of(2026, 11, 30)));
    }
}
