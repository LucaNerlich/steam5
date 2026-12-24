package org.steam5.domain;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;

/**
 * Frozen, shifted year window for "Your Year in Steam5".
 * Year {@code Y} covers {@code [Y-1-12-01, Y-12-01)} (UTC game dates).
 * The year is viewable only once frozen: {@code todayUtc >= endExclusive}.
 */
public record YearRewindWindow(int year, LocalDate startInclusive, LocalDate endExclusive) {

    public static final int MIN_YEAR = 2025;
    public static final int MIN_ROUNDS = 100;

    public static YearRewindWindow of(final int year) {
        if (year < MIN_YEAR) {
            throw new IllegalArgumentException("year below minimum: " + year);
        }
        if (year > LocalDate.MAX.getYear()) {
            throw new IllegalArgumentException("year above maximum: " + year);
        }
        return new YearRewindWindow(
                year,
                LocalDate.of(year - 1, 12, 1),
                LocalDate.of(year, 12, 1)
        );
    }

    public LocalDate lastInclusiveDay() {
        return endExclusive.minusDays(1);
    }

    public boolean isFrozen(final LocalDate todayUtc) {
        return !todayUtc.isBefore(endExclusive);
    }

    public boolean overlaps(final LocalDate rangeStart, final LocalDate rangeEnd) {
        if (rangeStart == null || rangeEnd == null) {
            return false;
        }
        return rangeStart.isBefore(endExclusive) && !rangeEnd.isBefore(startInclusive);
    }

    /**
     * Latest year label whose window has frozen as of {@code todayUtc}.
     * Empty when no year at or above {@link #MIN_YEAR} is frozen yet.
     */
    public static OptionalInt latestFrozenYear(final LocalDate todayUtc) {
        final int candidate = todayUtc.getMonthValue() >= 12
                ? todayUtc.getYear()
                : todayUtc.getYear() - 1;
        if (candidate < MIN_YEAR) {
            return OptionalInt.empty();
        }
        return OptionalInt.of(candidate);
    }

    public static List<YearRewindWindow> frozenWindows(final LocalDate todayUtc) {
        final OptionalInt latest = latestFrozenYear(todayUtc);
        if (latest.isEmpty()) {
            return List.of();
        }
        final List<YearRewindWindow> windows = new ArrayList<>();
        for (int year = latest.getAsInt(); year >= MIN_YEAR; year--) {
            windows.add(of(year));
        }
        return windows;
    }
}
