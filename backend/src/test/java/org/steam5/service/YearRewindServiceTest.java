package org.steam5.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.steam5.domain.GameDate;
import org.steam5.domain.User;
import org.steam5.domain.YearRewindSnapshot;
import org.steam5.domain.YearRewindWindow;
import org.steam5.repository.CommentRepository;
import org.steam5.repository.GuessRepository;
import org.steam5.repository.PlayerSpotlightRepository;
import org.steam5.repository.SteamAppIndexRepository;
import org.steam5.repository.UserRepository;
import org.steam5.repository.YearRewindSnapshotRepository;
import tools.jackson.databind.ObjectMapper;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class YearRewindServiceTest {

    private static final String STEAM_ID = "76561198000000001";

    private UserRepository userRepository;
    private GuessRepository guessRepository;
    private SteamAppIndexRepository appIndexRepository;
    private SeasonService seasonService;
    private PlayerSpotlightRepository playerSpotlightRepository;
    private CommentRepository commentRepository;
    private YearRewindSnapshotRepository snapshotRepository;
    private ObjectMapper objectMapper;
    private YearRewindService service;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        guessRepository = mock(GuessRepository.class);
        appIndexRepository = mock(SteamAppIndexRepository.class);
        seasonService = mock(SeasonService.class);
        playerSpotlightRepository = mock(PlayerSpotlightRepository.class);
        commentRepository = mock(CommentRepository.class);
        snapshotRepository = mock(YearRewindSnapshotRepository.class);
        objectMapper = new ObjectMapper();
        service = new YearRewindService(
                userRepository,
                guessRepository,
                appIndexRepository,
                seasonService,
                playerSpotlightRepository,
                commentRepository,
                snapshotRepository,
                objectMapper
        );
    }

    @Test
    void getYear_returnsNotFoundOptionalWhenUserMissing() {
        when(userRepository.findById(STEAM_ID)).thenReturn(Optional.empty());
        assertTrue(service.getYear(STEAM_ID, 2026).isEmpty());
        verify(guessRepository, never()).findYearStatsForUser(any(), any(), any());
    }

    @Test
    void getYear_returnsNotReadyWithoutComputingWhenSnapshotMissing() {
        final User user = user(STEAM_ID, "Alice");
        when(userRepository.findById(STEAM_ID)).thenReturn(Optional.of(user));

        final int frozenYear = YearRewindWindow.latestFrozenYear(GameDate.todayUtc())
                .orElse(YearRewindWindow.MIN_YEAR);
        when(snapshotRepository.findBySteamIdAndYear(STEAM_ID, frozenYear)).thenReturn(Optional.empty());

        final Map<String, Object> body = service.getYear(STEAM_ID, frozenYear).orElseThrow();
        assertTrue((Boolean) body.get("available"));
        assertEquals("not_ready", body.get("reason"));
        @SuppressWarnings("unchecked")
        final Map<String, Object> eligibility = (Map<String, Object>) body.get("eligibility");
        assertFalse((Boolean) eligibility.get("eligible"));
        verify(guessRepository, never()).findYearStatsForUser(any(), any(), any());
        verify(guessRepository, never()).countRoundsForUserInRange(any(), any(), any());
    }

    @Test
    void getYear_servesStoredSnapshotPayload() {
        final User user = user(STEAM_ID, "Alice");
        when(userRepository.findById(STEAM_ID)).thenReturn(Optional.of(user));

        final int frozenYear = YearRewindWindow.latestFrozenYear(GameDate.todayUtc())
                .orElse(YearRewindWindow.MIN_YEAR);
        final Map<String, Object> stored = Map.of(
                "steamId", STEAM_ID,
                "year", frozenYear,
                "available", true,
                "productName", "Your Year in Steam5",
                "eligibility", Map.of("rounds", 120, "minRounds", 100, "eligible", true),
                "stats", Map.of("rounds", 120, "longestStreak", 7, "tooHigh", 30, "tooLow", 20),
                "moments", Map.of("bias", "TOO_HIGH", "hitRate", 0.5)
        );
        final YearRewindSnapshot snap = new YearRewindSnapshot(
                STEAM_ID, frozenYear, 120L, objectMapper.writeValueAsString(stored), OffsetDateTime.now());
        when(snapshotRepository.findBySteamIdAndYear(STEAM_ID, frozenYear)).thenReturn(Optional.of(snap));

        final Map<String, Object> body = service.getYear(STEAM_ID, frozenYear).orElseThrow();
        assertTrue((Boolean) body.get("available"));
        @SuppressWarnings("unchecked")
        final Map<String, Object> eligibility = (Map<String, Object>) body.get("eligibility");
        assertTrue((Boolean) eligibility.get("eligible"));
        verify(guessRepository, never()).findYearStatsForUser(any(), any(), any());
    }

    @Test
    void materializeYear_skipsExistingSnapshots() {
        final int frozenYear = YearRewindWindow.latestFrozenYear(GameDate.todayUtc())
                .orElse(YearRewindWindow.MIN_YEAR);
        final YearRewindWindow window = YearRewindWindow.of(frozenYear);
        when(guessRepository.findEligibleSteamIdsInRange(
                eq(window.startInclusive()), eq(window.endExclusive()), eq(YearRewindWindow.MIN_ROUNDS)))
                .thenReturn(List.of(STEAM_ID));
        when(snapshotRepository.existsBySteamIdAndYear(STEAM_ID, frozenYear)).thenReturn(true);

        final YearRewindService.MaterializeResult result = service.materializeYear(frozenYear);
        assertEquals(0, result.created());
        assertEquals(1, result.skipped());
        verify(snapshotRepository, never()).save(any());
        verify(guessRepository, never()).findYearStatsForUser(any(), any(), any());
    }

    @Test
    void normalizeSnapshotLists_forcesCountsFromLists() {
        final Map<String, Object> stats = new java.util.LinkedHashMap<>();
        stats.put("perfectDays", 7);
        // Stale snapshot: count without list
        final Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("stats", stats);
        payload.put("moments", new java.util.LinkedHashMap<>());

        YearRewindService.normalizeSnapshotLists(payload);

        @SuppressWarnings("unchecked")
        final Map<String, Object> normalized = (Map<String, Object>) payload.get("stats");
        assertEquals(0, ((Number) normalized.get("perfectDays")).intValue());
        assertEquals(List.of(), normalized.get("perfectDayList"));
        assertEquals(0, ((Number) normalized.get("flopDays")).intValue());
        @SuppressWarnings("unchecked")
        final Map<String, Object> moments = (Map<String, Object>) payload.get("moments");
        @SuppressWarnings("unchecked")
        final Map<String, Object> community = (Map<String, Object>) moments.get("community");
        assertEquals(List.of(), community.get("comments"));
        assertEquals(0, ((Number) community.get("commentCount")).intValue());
    }

    @Test
    void normalizeWindowRange_replacesCalendarYearWithDecToDec() {
        final Map<String, Object> range = new java.util.LinkedHashMap<>();
        range.put("start", "2026-01-01");
        range.put("endExclusive", "2027-01-01");
        range.put("lastInclusive", "2026-12-31");
        range.put("firstPlayed", "2026-01-15");
        range.put("partial", true);
        final Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("range", range);

        YearRewindService.normalizeWindowRange(payload, YearRewindWindow.of(2026));

        @SuppressWarnings("unchecked")
        final Map<String, Object> fixed = (Map<String, Object>) payload.get("range");
        assertEquals("2025-12-01", fixed.get("start"));
        assertEquals("2026-12-01", fixed.get("endExclusive"));
        assertEquals("2026-11-30", fixed.get("lastInclusive"));
        assertEquals("2026-01-15", fixed.get("firstPlayed"));
        assertEquals(true, fixed.get("partial"));
    }

    @Test
    void listYears_marksEligibleOnlyWhenSnapshotExists() {
        final User user = user(STEAM_ID, "Alice");
        when(userRepository.findById(STEAM_ID)).thenReturn(Optional.of(user));
        final int frozenYear = YearRewindWindow.latestFrozenYear(GameDate.todayUtc())
                .orElse(YearRewindWindow.MIN_YEAR);
        when(snapshotRepository.findBySteamIdAndYearIn(eq(STEAM_ID), any()))
                .thenReturn(List.of(new YearRewindSnapshot(
                        STEAM_ID, frozenYear, 150L, "{}", OffsetDateTime.now())));

        final Map<String, Object> body = service.listYears(STEAM_ID).orElseThrow();
        @SuppressWarnings("unchecked")
        final List<Map<String, Object>> years = (List<Map<String, Object>>) body.get("years");
        final Map<String, Object> featured = years.stream()
                .filter(y -> frozenYear == ((Number) y.get("year")).intValue())
                .findFirst()
                .orElseThrow();
        assertTrue((Boolean) featured.get("eligible"));
        assertEquals(150L, ((Number) featured.get("rounds")).longValue());
        verify(guessRepository, never()).countRoundsForUserInRange(any(), any(), any());
    }

    private static User user(final String steamId, final String name) {
        final User user = new User();
        user.setSteamId(steamId);
        user.setPersonaName(name);
        return user;
    }
}
