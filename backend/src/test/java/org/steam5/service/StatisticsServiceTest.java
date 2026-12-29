package org.steam5.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.steam5.repository.GuessRepository;
import org.steam5.repository.LeaderboardMvRepository;
import org.steam5.repository.ReviewGamePickRepository;
import org.steam5.repository.ReviewsBucketRepository;
import org.steam5.repository.details.SteamAppDetailRepository;
import org.steam5.testsupport.Projections;

import java.time.LocalDate;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StatisticsServiceTest {

    private GuessRepository guessRepository;
    private LeaderboardMvRepository leaderboardMvRepository;
    private StatisticsService service;

    @BeforeEach
    void setUp() {
        final SteamAppDetailRepository detailRepository = mock(SteamAppDetailRepository.class);
        final ReviewsBucketRepository reviewsBucketRepository = mock(ReviewsBucketRepository.class);
        final ReviewGamePickRepository reviewGamePickRepository = mock(ReviewGamePickRepository.class);
        guessRepository = mock(GuessRepository.class);
        final SeasonService seasonService = mock(SeasonService.class);
        final org.springframework.cache.CacheManager cacheManager = mock(org.springframework.cache.CacheManager.class);
        leaderboardMvRepository = mock(LeaderboardMvRepository.class);
        service = new StatisticsService(detailRepository, reviewsBucketRepository, reviewGamePickRepository,
                guessRepository, seasonService, cacheManager, leaderboardMvRepository);
    }

    private LeaderboardMvRepository.HardestGameMvRow row(long appId, String name, double avgScore, long players,
                                                          long tooHigh, long tooLow, long total,
                                                          String mostCommonWrongBucket, Long mostCommonWrongBucketCount,
                                                          String actualBucket, LocalDate latestPickDate) {
        return Projections.of(LeaderboardMvRepository.HardestGameMvRow.class,
                "appId", appId, "appName", name, "avgScore", avgScore, "playerCount", players,
                "tooHighCount", tooHigh, "tooLowCount", tooLow, "totalGuesses", total,
                "mostCommonWrongBucket", mostCommonWrongBucket,
                "mostCommonWrongBucketCount", mostCommonWrongBucketCount,
                "actualBucket", actualBucket, "latestPickDate", latestPickDate);
    }

    @Test
    void getHardestGames_mapsRowsAndComputesDeceptionDirection() {
        final LeaderboardMvRepository.HardestGameMvRow overGuessed = row(1L, "Over Game", 1.5, 10,
                7L, 1L, 10L, "10000+", 4L, "1-100", LocalDate.of(2026, 1, 1));
        final LeaderboardMvRepository.HardestGameMvRow underGuessed = row(2L, "Under Game", 2.0, 8,
                1L, 6L, 8L, "1-100", 3L, "10000+", LocalDate.of(2026, 1, 2));
        when(leaderboardMvRepository.findHardestGames()).thenReturn(List.of(overGuessed, underGuessed));

        final List<StatisticsService.HardestGame> result = service.getHardestGames(10);

        assertEquals(2, result.size());
        assertEquals(1L, result.get(0).appId());
        assertEquals("over", result.get(0).deceptionDirection());
        assertEquals(0.7, result.get(0).deceptionRate());
        assertEquals(2L, result.get(1).appId());
        assertEquals("under", result.get(1).deceptionDirection());
    }

    @Test
    void getHardestGames_respectsLimit() {
        when(leaderboardMvRepository.findHardestGames()).thenReturn(List.of(
                row(1L, "A", 1.0, 5, 0L, 0L, 5L, null, null, "1-100", LocalDate.now()),
                row(2L, "B", 1.2, 6, 0L, 0L, 6L, null, null, "1-100", LocalDate.now()),
                row(3L, "C", 1.4, 7, 0L, 0L, 7L, null, null, "1-100", LocalDate.now())));

        final List<StatisticsService.HardestGame> result = service.getHardestGames(2);

        assertEquals(2, result.size());
        assertEquals(1L, result.get(0).appId());
        assertEquals(2L, result.get(1).appId());
    }

    @Test
    void getHardestGames_noRows_returnsEmptyList() {
        when(leaderboardMvRepository.findHardestGames()).thenReturn(List.of());
        assertEquals(List.of(), service.getHardestGames(10));
    }

    private static LeaderboardMvRepository.PerfectDayMvRow perfectDayRow(String steamId, String personaName,
                                                                          String avatarFull, String profileUrl,
                                                                          LocalDate gameDate, String appNames) {
        return Projections.of(LeaderboardMvRepository.PerfectDayMvRow.class,
                "steamId", steamId, "personaName", personaName, "avatarFull", avatarFull,
                "profileUrl", profileUrl, "gameDate", gameDate, "appNames", appNames);
    }

    @Test
    void getPerfectDays_mapsRowsAndSplitsAppNamesOnCommaSpace() {
        final LeaderboardMvRepository.PerfectDayMvRow row = perfectDayRow(
                "76561198000000001", "Alice", "https://avatar/full.jpg", "https://steamcommunity.com/id/alice",
                LocalDate.of(2026, 1, 15), "Half-Life\u001fPortal 2\u001fLeft 4 Dead");
        when(leaderboardMvRepository.findPerfectDays()).thenReturn(List.of(row));

        final List<StatisticsService.PerfectDayEntry> result = service.getPerfectDays();

        assertEquals(1, result.size());
        final StatisticsService.PerfectDayEntry entry = result.get(0);
        assertEquals("76561198000000001", entry.steamId());
        assertEquals("Alice", entry.personaName());
        assertEquals("https://avatar/full.jpg", entry.avatar());
        assertEquals("https://steamcommunity.com/id/alice", entry.profileUrl());
        assertEquals(LocalDate.of(2026, 1, 15), entry.gameDate());
        assertEquals(List.of("Half-Life", "Portal 2", "Left 4 Dead"), entry.appNames());
    }

    @ParameterizedTest
    @MethodSource("appNameCases")
    void getPerfectDays_splitsAppNamesOnTheViewDelimiter(String appNames, List<String> expected) {
        final LeaderboardMvRepository.PerfectDayMvRow row = perfectDayRow(
                "steam-1", "Player", null, null, LocalDate.of(2026, 1, 1), appNames);
        when(leaderboardMvRepository.findPerfectDays()).thenReturn(List.of(row));

        assertEquals(expected, service.getPerfectDays().getFirst().appNames());
    }

    private static Stream<Arguments> appNameCases() {
        return Stream.of(
                Arguments.of(null, List.of()),
                Arguments.of("Portal", List.of("Portal")),
                // chr(31) is the view's join delimiter, so a real title containing ", " stays
                // one name; splitting on ", " used to expand it into bogus extra entries.
                Arguments.of("Warhammer 40,000: Dawn of War\u001fPortal 2",
                        List.of("Warhammer 40,000: Dawn of War", "Portal 2")));
    }

    @Test
    void getPerfectDays_noRows_returnsEmptyList() {
        when(leaderboardMvRepository.findPerfectDays()).thenReturn(List.of());
        assertEquals(List.of(), service.getPerfectDays());
    }

    @Test
    void getPerfectDays_preservesRepositoryOrdering() {
        final LeaderboardMvRepository.PerfectDayMvRow newer = perfectDayRow(
                "steam-newer", "Newer", null, null, LocalDate.of(2026, 5, 1), "Game A");
        final LeaderboardMvRepository.PerfectDayMvRow older = perfectDayRow(
                "steam-older", "Older", null, null, LocalDate.of(2026, 4, 1), "Game B");
        // Repository query orders by game_date DESC — the service must not re-sort.
        when(leaderboardMvRepository.findPerfectDays()).thenReturn(List.of(newer, older));

        final List<StatisticsService.PerfectDayEntry> result = service.getPerfectDays();

        assertEquals("steam-newer", result.get(0).steamId());
        assertEquals("steam-older", result.get(1).steamId());
    }

    @Test
    void getUserAchievements_ordersReverseAchievementsWithSteamIdTieBreak() {
        final List<GuessRepository.AvgTimeRow> avgTimeRows = List.of(
                avgTimeRow("steam-a", 100.0),
                avgTimeRow("steam-b", 300.0),
                avgTimeRow("steam-c", 300.0));
        final List<GuessRepository.DailyTimeDiffRow> timeDiffRows = List.of(
                dailyTimeDiffRow("steam-d", 50L, 4L),
                dailyTimeDiffRow("steam-m", 200L, 2L),
                dailyTimeDiffRow("steam-z", 200L, 2L),
                dailyTimeDiffRow("steam-a", 200L, 1L));
        when(guessRepository.findUsersByAvgSubmissionTimeAscInRange(any(), any(), anyInt())).thenReturn(avgTimeRows);
        when(guessRepository.findUsersByDailyTimeDiffAscInRange(any(), any(), anyInt())).thenReturn(timeDiffRows);

        final List<StatisticsService.UserLabel> labels = service.getUserAchievements();

        assertEquals("steam-a", labelSteamId(labels, StatisticsService.UserAchievement.EARLY_BIRD));
        assertEquals("steam-b", labelSteamId(labels, StatisticsService.UserAchievement.NIGHT_OWL));
        assertEquals("steam-d", labelSteamId(labels, StatisticsService.UserAchievement.CHEETAH));
        assertEquals("steam-m", labelSteamId(labels, StatisticsService.UserAchievement.SLOTH));
    }

    @Test
    void getDailyAvgScoreStats_computesHighestAndLowestFromRangedRows() {
        final LocalDate lowDate = LocalDate.of(2026, 1, 1);
        final LocalDate highDate = LocalDate.of(2026, 1, 3);
        final List<GuessRepository.DailyAvgScoreRow> rows = List.of(
                dailyAvgRow(lowDate, 1.0, 5L),
                dailyAvgRow(LocalDate.of(2026, 1, 2), 2.5, 8L),
                dailyAvgRow(highDate, 4.0, 10L));
        when(guessRepository.findDailyAvgScoresInRange(any(), any())).thenReturn(rows);

        final StatisticsService.DailyAvgScoreStats stats = service.getDailyAvgScoreStats();

        assertEquals(highDate, stats.highest().date());
        assertEquals(4.0, stats.highest().avgScore());
        assertEquals(lowDate, stats.lowest().date());
        assertEquals(1.0, stats.lowest().avgScore());
    }

    private static String labelSteamId(List<StatisticsService.UserLabel> labels,
                                       StatisticsService.UserAchievement achievement) {
        return labels.stream()
                .filter(label -> label.userAchievement() == achievement)
                .findFirst()
                .orElseThrow()
                .steamId();
    }

    private static GuessRepository.AvgTimeRow avgTimeRow(String steamId, double avgMinutes) {
        return Projections.of(GuessRepository.AvgTimeRow.class, "steamId", steamId, "avgMinutes", avgMinutes);
    }

    private static GuessRepository.DailyTimeDiffRow dailyTimeDiffRow(String steamId, long totalSeconds, long rounds) {
        return Projections.of(GuessRepository.DailyTimeDiffRow.class,
                "steamId", steamId, "totalSeconds", totalSeconds, "rounds", rounds);
    }

    private static GuessRepository.DailyAvgScoreRow dailyAvgRow(LocalDate date, double avgScore, long playerCount) {
        return Projections.of(GuessRepository.DailyAvgScoreRow.class,
                "gameDate", date, "avgScore", avgScore, "playerCount", playerCount);
    }

    @Test
    void perfectDaysView_joinsNamesWithASeparatorNoSteamTitleCanContain() throws Exception {
        final String sql;
        try (var in = StatisticsServiceTest.class.getResourceAsStream("/db/mv-perfect-days.sql")) {
            assertNotNull(in, "mv-perfect-days.sql must be on the classpath");
            sql = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }

        assertTrue(sql.contains("chr(31)"), "the view must join app names with chr(31)");
        assertFalse(sql.contains("', ' ORDER BY"),
                "the view and StatisticsService must agree on the delimiter; ', ' occurs in real titles");
    }
}
