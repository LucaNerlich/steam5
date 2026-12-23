package org.steam5.domain;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class YearRewindWindowTest {

    @Test
    void of_buildsHalfOpenDecToDecWindow() {
        final YearRewindWindow window = YearRewindWindow.of(2026);
        assertEquals(2026, window.year());
        assertEquals(LocalDate.of(2025, 12, 1), window.startInclusive());
        assertEquals(LocalDate.of(2026, 12, 1), window.endExclusive());
        assertEquals(LocalDate.of(2026, 11, 30), window.lastInclusiveDay());
    }

    @Test
    void isFrozen_onOrAfterEndExclusive() {
        final YearRewindWindow window = YearRewindWindow.of(2026);
        assertFalse(window.isFrozen(LocalDate.of(2026, 11, 30)));
        assertTrue(window.isFrozen(LocalDate.of(2026, 12, 1)));
        assertTrue(window.isFrozen(LocalDate.of(2026, 12, 15)));
    }

    @Test
    void latestFrozenYear_decemberUnlocksLabeledYear() {
        assertEquals(2026, YearRewindWindow.latestFrozenYear(LocalDate.of(2026, 12, 1)).orElseThrow());
        assertEquals(2025, YearRewindWindow.latestFrozenYear(LocalDate.of(2026, 11, 30)).orElseThrow());
        assertTrue(YearRewindWindow.latestFrozenYear(LocalDate.of(2024, 12, 1)).isEmpty());
    }

    @Test
    void frozenWindows_listsDescendingFromLatest() {
        final List<YearRewindWindow> windows = YearRewindWindow.frozenWindows(LocalDate.of(2026, 12, 1));
        assertEquals(List.of(2026, 2025), windows.stream().map(YearRewindWindow::year).toList());
    }

    @Test
    void of_rejectsBelowMinYear() {
        assertThrows(IllegalArgumentException.class, () -> YearRewindWindow.of(2024));
    }

    @Test
    void of_rejectsYearsAboveJavaDateRange() {
        assertThrows(IllegalArgumentException.class, () -> YearRewindWindow.of(1_000_000_000));
        assertThrows(IllegalArgumentException.class, () -> YearRewindWindow.of(Integer.MAX_VALUE));
    }

    @Test
    void overlaps_seasonSpanningWindowEdge() {
        final YearRewindWindow window = YearRewindWindow.of(2026);
        assertTrue(window.overlaps(LocalDate.of(2025, 11, 15), LocalDate.of(2025, 12, 10)));
        assertFalse(window.overlaps(LocalDate.of(2025, 10, 1), LocalDate.of(2025, 11, 30)));
        assertFalse(window.overlaps(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)));
    }
}
