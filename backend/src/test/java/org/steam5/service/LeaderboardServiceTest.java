package org.steam5.service;

import org.steam5.domain.LeaderboardType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.steam5.domain.Guess;
import org.steam5.domain.User;
import org.steam5.repository.GuessRepository;
import org.steam5.repository.LeaderboardMvRepository;
import org.steam5.repository.UserRepository;
import org.steam5.testsupport.Projections;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LeaderboardServiceTest {

    private GuessRepository guessRepository;
    private UserRepository userRepository;
    private LeaderboardMvRepository leaderboardMvRepository;
    private LeaderboardService service;

    @BeforeEach
    void setUp() {
        guessRepository = mock(GuessRepository.class);
        userRepository = mock(UserRepository.class);
        leaderboardMvRepository = mock(LeaderboardMvRepository.class);
        service = new LeaderboardService(guessRepository, userRepository, leaderboardMvRepository);
    }

    private static LeaderboardMvRepository.LeaderboardMvRow row(String steamId, long totalPoints, long rounds,
                                                                long hits, long flops, long tooHigh, long tooLow,
                                                                double avgPoints, String personaName) {
        return Projections.of(LeaderboardMvRepository.LeaderboardMvRow.class,
                "steamId", steamId, "totalPoints", totalPoints, "rounds", rounds, "hits", hits,
                "flops", flops, "tooHigh", tooHigh, "tooLow", tooLow, "avgPoints", avgPoints,
                "personaName", personaName);
    }

    private static User user(String steamId, String personaName) {
        User user = new User();
        user.setSteamId(steamId);
        user.setPersonaName(personaName);
        return user;
    }

    @Test
    void buildLeaderboard_returnsAggregatedLeaders() {
        LocalDate asOfDate = LocalDate.now();
        Guess g1 = new Guess(1L, "u1", asOfDate, 1, 100L, "1-100", "1-100", 5, OffsetDateTime.now());
        Guess g2 = new Guess(2L, "u1", asOfDate, 2, 200L, "101-1000", "1001-10000", 3, OffsetDateTime.now());
        Guess g3 = new Guess(3L, "u2", asOfDate, 1, 300L, "1001-10000", "101-1000", 1, OffsetDateTime.now());
        List<Guess> guesses = List.of(g1, g2, g3);

        when(userRepository.findAllById(any())).thenReturn(List.of(user("u1", "User One")));

        List<LeaderboardService.LeaderEntry> result = service.buildLeaderboard(guesses, asOfDate);

        assertEquals(2, result.size());

        LeaderboardService.LeaderEntry first = result.get(0);
        assertEquals("u1", first.steamId());
        assertEquals("User One", first.personaName());
        assertEquals(8L, first.totalPoints());
        assertEquals(2L, first.rounds());
        assertEquals(1L, first.hits());
        assertEquals(0L, first.flops());
        assertEquals(0L, first.tooHigh());
        assertEquals(1L, first.tooLow());
        assertEquals(4.0, first.avgPoints());
        assertEquals(0, first.streak());

        LeaderboardService.LeaderEntry second = result.get(1);
        assertEquals("u2", second.steamId());
        assertEquals("u2", second.personaName()); // no User record found — falls back to steamId
        assertEquals(1L, second.totalPoints());
        assertEquals(1L, second.rounds());
        assertEquals(0L, second.hits());
        assertEquals(1L, second.tooHigh());
        assertEquals(0L, second.tooLow());
        assertEquals(1.0, second.avgPoints());
    }

    @Test
    void buildLeaderboard_emptyGuesses_returnsEmptyList() {
        assertEquals(List.of(), service.buildLeaderboard(List.of(), LocalDate.now()));
    }

    @Test
    void buildLeaderboard_tieBreaksByAscendingSteamId() {
        LocalDate asOfDate = LocalDate.now();
        // Both users will have totalPoints = 5
        Guess g1 = new Guess(1L, "u2", asOfDate, 1, 100L, "1-100", "1-100", 5, OffsetDateTime.now());
        Guess g2 = new Guess(2L, "u1", asOfDate, 1, 100L, "1-100", "1-100", 5, OffsetDateTime.now());
        List<Guess> guesses = List.of(g1, g2);

        when(userRepository.findAllById(any())).thenReturn(List.of(user("u1", "User One"), user("u2", "User Two")));

        List<LeaderboardService.LeaderEntry> result = service.buildLeaderboard(guesses, asOfDate);

        assertEquals(2, result.size());
        // With equal totalPoints (5), tie-breaker is ascending steamId
        assertEquals("u1", result.get(0).steamId());
        assertEquals(5L, result.get(0).totalPoints());
        assertEquals("u2", result.get(1).steamId());
        assertEquals(5L, result.get(1).totalPoints());
    }

    @Test
    void buildAllTimeLeaderboard_returnsAggregatedLeaders() {
        // all-time aggregates come from mv_leaderboard_all_time, pre-ordered by total points
        // descending (see mv-leaderboard-all-time.sql) — not walked from raw Guess rows.
        final LeaderboardMvRepository.LeaderboardMvRow r1 =
                row("u1", 5L, 1L, 1L, 0L, 0L, 0L, 5.0, "User One");
        // r2's personaName intentionally left null — exercises the steamId fallback
        final LeaderboardMvRepository.LeaderboardMvRow r2 =
                row("u2", 1L, 1L, 0L, 0L, 1L, 0L, 1.0, null);

        when(leaderboardMvRepository.findAllTime()).thenReturn(List.of(r1, r2));
        // The streak query is intentionally left unstubbed —
        // Mockito's empty-list default exercises the null-safe streak fallback path.

        List<LeaderboardService.LeaderEntry> result = service.buildLeaderboard(LeaderboardType.ALL_TIME, LocalDate.now());

        assertEquals(2, result.size());
        assertEquals("u1", result.get(0).steamId());
        assertEquals("User One", result.get(0).personaName());
        assertEquals(5L, result.get(0).totalPoints());
        assertEquals(0, result.get(0).streak());
        assertEquals("u2", result.get(1).steamId());
        assertEquals("u2", result.get(1).personaName());
    }

    @Test
    void buildAllTimeLeaderboard_noRows_returnsEmptyList() {
        when(leaderboardMvRepository.findAllTime()).thenReturn(List.of());
        assertEquals(List.of(), service.buildLeaderboard(LeaderboardType.ALL_TIME, LocalDate.now()));
    }

    @Test
    void buildWeeklyLeaderboard_delegatesToWeeklyMv() {
        when(leaderboardMvRepository.findWeekly())
                .thenReturn(List.of(row("u1", 7L, 2L, 1L, 0L, 1L, 0L, 3.5, null)));

        List<LeaderboardService.LeaderEntry> result = service.buildLeaderboard(LeaderboardType.WEEKLY, LocalDate.now());

        assertEquals(1, result.size());
        assertEquals("u1", result.get(0).steamId());
        assertEquals(7L, result.get(0).totalPoints());
    }

    @Test
    void buildSeasonLeaderboard_delegatesToSeasonMv() {
        when(leaderboardMvRepository.findSeason())
                .thenReturn(List.of(row("u1", 20L, 4L, 2L, 1L, 1L, 0L, 5.0, null)));

        List<LeaderboardService.LeaderEntry> result = service.buildLeaderboard(LeaderboardType.SEASON, LocalDate.now());

        assertEquals(1, result.size());
        assertEquals("u1", result.get(0).steamId());
        assertEquals(20L, result.get(0).totalPoints());
    }

    @Test
    void buildAllTimeLeaderboard_countsTheFullStreakWithoutTruncatingIt() {
        final LocalDate asOf = LocalDate.of(2026, 10, 21);
        when(leaderboardMvRepository.findAllTime())
                .thenReturn(List.of(row("u1", 10L, 2L, 2L, 0L, 0L, 0L, 5.0, null)));
        when(guessRepository.findPlayerStreakStats(anyList(), eq(asOf))).thenReturn(List.of(
                Projections.of(GuessRepository.PlayerStreakRow.class, "steamId", "u1", "currentStreak", 450)));

        final List<LeaderboardService.LeaderEntry> result = service.buildLeaderboard(LeaderboardType.ALL_TIME, asOf);

        assertEquals(450, result.get(0).streak());
        verify(guessRepository).findPlayerStreakStats(anyList(), eq(asOf));
    }
}
