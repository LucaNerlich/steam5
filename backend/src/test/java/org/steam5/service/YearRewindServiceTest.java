package org.steam5.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.steam5.domain.User;
import org.steam5.domain.YearRewindWindow;
import org.steam5.repository.GuessRepository;
import org.steam5.repository.PlayerSpotlightRepository;
import org.steam5.repository.SteamAppIndexRepository;
import org.steam5.repository.UserRepository;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class YearRewindServiceTest {

    private static final String STEAM_ID = "76561198000000001";

    private UserRepository userRepository;
    private GuessRepository guessRepository;
    private SteamAppIndexRepository appIndexRepository;
    private SeasonService seasonService;
    private PlayerSpotlightRepository playerSpotlightRepository;
    private YearRewindService service;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        guessRepository = mock(GuessRepository.class);
        appIndexRepository = mock(SteamAppIndexRepository.class);
        seasonService = mock(SeasonService.class);
        playerSpotlightRepository = mock(PlayerSpotlightRepository.class);
        service = new YearRewindService(
                userRepository,
                guessRepository,
                appIndexRepository,
                seasonService,
                playerSpotlightRepository
        );
    }

    @Test
    void getYear_returnsNotFoundOptionalWhenUserMissing() {
        when(userRepository.findById(STEAM_ID)).thenReturn(Optional.empty());
        assertTrue(service.getYear(STEAM_ID, 2026).isEmpty());
    }

    @Test
    void getYear_marksIneligibleBelowMinRounds() {
        final User user = user(STEAM_ID, "Alice");
        when(userRepository.findById(STEAM_ID)).thenReturn(Optional.of(user));

        final YearRewindWindow window = YearRewindWindow.of(2026);
        final GuessRepository.YearStatsRow stats = yearStats(50L, 10L, 5L, 20L, 10L, 2.5, 
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 6, 1));
        when(guessRepository.findYearStatsForUser(eq(STEAM_ID), eq(window.startInclusive()), eq(window.endExclusive())))
                .thenReturn(List.of(stats));

        // Freeze clock dependence: only assert when the year is already frozen in real time,
        // otherwise the service returns year_not_frozen. Stub by using a definitely frozen year.
        final int frozenYear = YearRewindWindow.latestFrozenYear(org.steam5.domain.GameDate.todayUtc())
                .orElse(YearRewindWindow.MIN_YEAR);
        final YearRewindWindow frozen = YearRewindWindow.of(frozenYear);
        when(guessRepository.findYearStatsForUser(eq(STEAM_ID), eq(frozen.startInclusive()), eq(frozen.endExclusive())))
                .thenReturn(List.of(stats));

        final Map<String, Object> body = service.getYear(STEAM_ID, frozenYear).orElseThrow();
        assertTrue((Boolean) body.get("available"));
        @SuppressWarnings("unchecked")
        final Map<String, Object> eligibility = (Map<String, Object>) body.get("eligibility");
        assertFalse((Boolean) eligibility.get("eligible"));
        assertEquals(50L, ((Number) eligibility.get("rounds")).longValue());
        assertEquals(YearRewindWindow.MIN_ROUNDS, ((Number) eligibility.get("minRounds")).intValue());
    }

    @Test
    void getYear_buildsEligiblePayload() {
        final User user = user(STEAM_ID, "Alice");
        when(userRepository.findById(STEAM_ID)).thenReturn(Optional.of(user));

        final int frozenYear = YearRewindWindow.latestFrozenYear(org.steam5.domain.GameDate.todayUtc())
                .orElse(YearRewindWindow.MIN_YEAR);
        final YearRewindWindow frozen = YearRewindWindow.of(frozenYear);

        final GuessRepository.YearStatsRow stats = yearStats(120L, 40L, 60L, 30L, 20L, 3.2,
                frozen.startInclusive().plusDays(10), frozen.lastInclusiveDay().minusDays(5));
        when(guessRepository.findYearStatsForUser(eq(STEAM_ID), eq(frozen.startInclusive()), eq(frozen.endExclusive())))
                .thenReturn(List.of(stats));
        when(guessRepository.countPerfectDaysForUserInRange(eq(STEAM_ID), any(), any())).thenReturn(4L);
        when(guessRepository.findLongestStreakForUserInRange(eq(STEAM_ID), any(), any())).thenReturn(7);
        when(guessRepository.findBestDayForUserInRange(eq(STEAM_ID), any(), any())).thenReturn(List.of());
        when(guessRepository.findSignatureAppForUserInRange(eq(STEAM_ID), any(), any())).thenReturn(List.of());
        when(seasonService.listAwardsForPlayer(STEAM_ID)).thenReturn(List.of());
        when(playerSpotlightRepository
                .findBySteamIdAndGameDateGreaterThanEqualAndGameDateLessThanOrderByGameDateDesc(any(), any(), any()))
                .thenReturn(List.of());

        final Map<String, Object> body = service.getYear(STEAM_ID, frozenYear).orElseThrow();
        assertEquals("Your Year in Steam5", body.get("productName"));
        assertTrue((Boolean) body.get("available"));
        @SuppressWarnings("unchecked")
        final Map<String, Object> eligibility = (Map<String, Object>) body.get("eligibility");
        assertTrue((Boolean) eligibility.get("eligible"));
        @SuppressWarnings("unchecked")
        final Map<String, Object> statsOut = (Map<String, Object>) body.get("stats");
        assertEquals(120L, ((Number) statsOut.get("rounds")).longValue());
        assertEquals(7, ((Number) statsOut.get("longestStreak")).intValue());
        @SuppressWarnings("unchecked")
        final Map<String, Object> moments = (Map<String, Object>) body.get("moments");
        assertEquals("TOO_HIGH", moments.get("bias"));
    }

    private static User user(final String steamId, final String name) {
        final User user = new User();
        user.setSteamId(steamId);
        user.setPersonaName(name);
        return user;
    }

    private static GuessRepository.YearStatsRow yearStats(final long rounds,
                                                          final long activeDays,
                                                          final long hits,
                                                          final long tooHigh,
                                                          final long tooLow,
                                                          final double avg,
                                                          final LocalDate first,
                                                          final LocalDate last) {
        return new GuessRepository.YearStatsRow() {
            @Override public String getSteamId() { return STEAM_ID; }
            @Override public Long getTotalPoints() { return rounds * 3; }
            @Override public Long getRounds() { return rounds; }
            @Override public Long getActiveDays() { return activeDays; }
            @Override public Long getHits() { return hits; }
            @Override public Long getTooHigh() { return tooHigh; }
            @Override public Long getTooLow() { return tooLow; }
            @Override public Double getAvgPoints() { return avg; }
            @Override public LocalDate getFirstPlayed() { return first; }
            @Override public LocalDate getLastPlayed() { return last; }
        };
    }
}
