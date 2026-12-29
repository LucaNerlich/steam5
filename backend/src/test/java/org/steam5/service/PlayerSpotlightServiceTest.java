package org.steam5.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.steam5.domain.Comment;
import org.steam5.domain.GameDate;
import org.steam5.domain.Guess;
import org.steam5.domain.PlayerSpotlight;
import org.steam5.domain.PlayerSpotlightInsightType;
import org.steam5.domain.ReactionType;
import org.steam5.repository.CommentReactionRepository;
import org.steam5.repository.CommentRepository;
import org.steam5.repository.GuessRepository;
import org.steam5.repository.PlayerSpotlightRepository;
import org.steam5.repository.UserRepository;
import org.steam5.testsupport.Projections;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PlayerSpotlightServiceTest {

    private GuessRepository guessRepository;
    private UserRepository userRepository;
    private StatisticsService statisticsService;
    private PlayerSpotlightRepository playerSpotlightRepository;
    private CommentRepository commentRepository;
    private CommentReactionRepository commentReactionRepository;
    private PlayerSpotlightService service;

    private final LocalDate today = GameDate.todayUtc();

    @BeforeEach
    void setUp() {
        guessRepository = mock(GuessRepository.class);
        userRepository = mock(UserRepository.class);
        statisticsService = mock(StatisticsService.class);
        playerSpotlightRepository = mock(PlayerSpotlightRepository.class);
        commentRepository = mock(CommentRepository.class);
        commentReactionRepository = mock(CommentReactionRepository.class);

        service = new PlayerSpotlightService(
                guessRepository,
                userRepository,
                statisticsService,
                playerSpotlightRepository,
                commentRepository,
                commentReactionRepository
        );

        // Safe defaults so tiers below the one under test don't NPE on unstubbed mocks.
        when(playerSpotlightRepository.existsById(any())).thenReturn(false);
        when(statisticsService.getUserAchievementsWeekly()).thenReturn(List.of());
        when(guessRepository.findBySteamIdBetween(anyString(), any(), any())).thenReturn(List.of());
        when(guessRepository.findDailyTotalsBySteamIdIn(anyList())).thenReturn(List.of());
        when(guessRepository.findRoundAvgScoresInRange(any(), any())).thenReturn(List.of());
        when(guessRepository.findByGameDateAndRoundIndex(any(), anyInt())).thenReturn(List.of());
        when(commentRepository.findTopReactedCommentId(any())).thenReturn(Optional.empty());
        when(commentReactionRepository.countByCommentIds(anyList())).thenReturn(List.of());
        // Default: every requested steamId gets enough (35) low-signal rounds in the recency
        // window to clear the activity floor. History-prefetch windows (~60d) default to empty
        // so tier tests that need specific history stub via stubRecentHistory(...).
        // Use doAnswer (not when().thenAnswer) so re-stubbing in individual tests does not
        // re-enter this answer with null matcher args.
        when(guessRepository.findBySteamIdInAndGameDateBetween(anyList(), any(), any())).thenReturn(List.of());
        doAnswer(invocation -> {
            final List<String> steamIds = invocation.getArgument(0);
            return steamIds.stream().map(steamId -> roundCount(steamId, 35L)).toList();
        }).when(guessRepository).countRoundsBySteamIdInAndGameDateBetween(anyList(), any(), any());
    }

    // NOTE: mocks referenced by an outer when(...).thenReturn(...) must be fully built
    // *before* that call — building them inline as constructor/method arguments corrupts
    // Mockito's ongoing-stubbing state (the outer when()'s target gets lost).
    private static GuessRepository.AllTimeStatsRow allTimeRow(String steamId, long rounds, double avgPoints) {
        return Projections.of(GuessRepository.AllTimeStatsRow.class,
                "steamId", steamId, "rounds", rounds, "avgPoints", avgPoints);
    }

    private static GuessRepository.AllTimeStatsRow allTimeRow(String steamId, long rounds, double avgPoints, long totalPoints) {
        return Projections.of(GuessRepository.AllTimeStatsRow.class,
                "steamId", steamId, "rounds", rounds, "avgPoints", avgPoints, "totalPoints", totalPoints);
    }

    private record DateEntry(String steamId, LocalDate date) {
    }

    private DateEntry dateRow(String steamId, LocalDate date) {
        return new DateEntry(steamId, date);
    }

    /** dates descending, most recent first — mirrors the date list the old query returned. */
    private List<DateEntry> consecutiveDaysEnding(String steamId, LocalDate lastDate, int count) {
        final List<DateEntry> rows = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            rows.add(dateRow(steamId, lastDate.minusDays(i)));
        }
        return rows;
    }

    private int currentStreak(List<LocalDate> datesDesc) {
        if (datesDesc.isEmpty()) return 0;
        final LocalDate latest = datesDesc.getFirst();
        if (!latest.equals(today) && !latest.equals(today.minusDays(1))) return 0;
        int streak = 0;
        LocalDate next = latest;
        for (final LocalDate date : datesDesc) {
            if (date.equals(next)) {
                streak++;
                next = next.minusDays(1);
            } else if (date.isBefore(next)) {
                break;
            }
        }
        return streak;
    }

    private static long longestStreak(List<LocalDate> datesAsc) {
        long best = 0;
        long current = 0;
        LocalDate previous = null;
        for (final LocalDate date : datesAsc) {
            if (previous == null || !date.equals(previous.plusDays(1))) {
                current = 1;
            } else {
                current++;
            }
            previous = date;
            if (current > best) best = current;
        }
        return best;
    }

    /**
     * Converts the date fixtures the tests already use into the per-player aggregate rows the
     * service now consumes, so each scenario keeps expressing itself as play dates.
     */
    private void stubStreakStats(List<DateEntry> entries) {
        final java.util.Map<String, List<LocalDate>> byUser = entries.stream()
                .collect(java.util.stream.Collectors.groupingBy(
                        DateEntry::steamId,
                        java.util.stream.Collectors.mapping(DateEntry::date,
                                java.util.stream.Collectors.toList())));
        final List<GuessRepository.PlayerStreakRow> rows = byUser.entrySet().stream()
                .map(entry -> {
                    final List<LocalDate> datesDesc = entry.getValue().stream()
                            .distinct()
                            .sorted(java.util.Comparator.reverseOrder())
                            .toList();
                    return Projections.of(GuessRepository.PlayerStreakRow.class,
                            "steamId", entry.getKey(),
                            "lastPlayed", datesDesc.getFirst(),
                            "previousPlayed", datesDesc.size() > 1 ? datesDesc.get(1) : null,
                            "currentStreak", currentStreak(datesDesc),
                            "longestStreak", (int) longestStreak(datesDesc.stream().sorted().toList()));
                })
                .toList();
        when(guessRepository.findPlayerStreakStats(anyList(), eq(today))).thenReturn(rows);
    }

    private Guess guess(String steamId, LocalDate date, int points) {
        final Guess g = new Guess();
        g.setSteamId(steamId);
        g.setGameDate(date);
        g.setPoints(points);
        return g;
    }

    private void stubAllTimeStats(GuessRepository.AllTimeStatsRow... rows) {
        when(guessRepository.aggregateAllTimeStatsHavingMinRounds(anyLong())).thenAnswer(invocation -> {
            final long minRounds = invocation.getArgument(0);
            return java.util.Arrays.stream(rows)
                    .filter(row -> row.getRounds() != null && row.getRounds() >= minRounds)
                    .toList();
        });
    }

    /**
     * Stubs the wider (~60d) history prefetch used by MOST_IMPROVED / WELCOME_BACK / HOT_STREAK.
     */
    private void stubRecentHistory(List<Guess> history) {
        when(guessRepository.findBySteamIdInAndGameDateBetween(anyList(), any(), any())).thenReturn(history);
    }

    private static GuessRepository.UserRoundCountRow roundCount(String steamId, long rounds) {
        return Projections.of(GuessRepository.UserRoundCountRow.class, "steamId", steamId, "rounds", rounds);
    }

    private static GuessRepository.DailyTotalRow dailyTotal(String steamId, LocalDate date, long points) {
        return Projections.of(GuessRepository.DailyTotalRow.class,
                "steamId", steamId, "gameDate", date, "totalPoints", points);
    }

    private PlayerSpotlight compute() {
        service.computeAndPersistForToday();
        final ArgumentCaptor<PlayerSpotlight> captor = ArgumentCaptor.forClass(PlayerSpotlight.class);
        verify(playerSpotlightRepository).save(captor.capture());
        return captor.getValue();
    }

    private void assertWinner(String steamId) {
        assertEquals(steamId, compute().getSteamId());
    }

    private void assertWinner(String steamId, PlayerSpotlightInsightType type) {
        final PlayerSpotlight saved = compute();
        assertEquals(steamId, saved.getSteamId());
        assertEquals(type, saved.getInsightType());
    }

    private static PlayerSpotlight yesterdaySpotlight(String steamId, PlayerSpotlightInsightType type) {
        final PlayerSpotlight spotlight = new PlayerSpotlight();
        spotlight.setGameDate(GameDate.todayUtc().minusDays(1));
        spotlight.setSteamId(steamId);
        spotlight.setInsightType(type);
        spotlight.setHeadline("A steady presence!");
        spotlight.setDetail("Has played 99 rounds and counting, averaging 2.0 pts/round.");
        return spotlight;
    }

    @Test
    void excludesPlayersBelowRoundThreshold() {
        stubAllTimeStats(allTimeRow("belowThreshold", 60, 2.0), allTimeRow("eligible", 100, 2.0));
        final List<DateEntry> allDates = new ArrayList<>();
        allDates.addAll(consecutiveDaysEnding("belowThreshold", today, 1));
        allDates.addAll(consecutiveDaysEnding("eligible", today, 1));
        stubStreakStats(allDates);

        assertWinner("eligible");
    }

    @Test
    void excludesPlayersNotActiveInLastTwoWeeks() {
        stubAllTimeStats(allTimeRow("stale", 200, 2.0), allTimeRow("active", 100, 2.0));
        final List<DateEntry> allDates = new ArrayList<>();
        allDates.addAll(consecutiveDaysEnding("stale", today.minusDays(20), 1)); // last played 20 days ago
        allDates.addAll(consecutiveDaysEnding("active", today, 1));
        stubStreakStats(allDates);
        // Override the default (which would otherwise auto-grant "stale" 35 recent rounds
        // too): "stale" is genuinely dormant, so it's simply omitted here, leaving it with a
        // recent-rounds count of 0.
        doReturn(List.of(roundCount("active", 35L)))
                .when(guessRepository).countRoundsBySteamIdInAndGameDateBetween(anyList(), any(), any());

        assertWinner("active");
    }

    @Test
    void excludesPlayerWithEnoughAllTimeRoundsButNotEnoughRecentRounds() {
        // Reproduces the reported production bug: a player with 200 all-time rounds who went
        // quiet, then played a single light day of just 5 rounds "today" — enough to have
        // satisfied the OLD "played at least once in the last 14 days" check, but far short of
        // the new 35-rounds-in-14-days activity floor, so this dormant player must be excluded.
        stubAllTimeStats(allTimeRow("dormantVeteran", 200, 2.0), allTimeRow("active", 100, 2.0));
        final List<DateEntry> allDates = new ArrayList<>();
        allDates.addAll(consecutiveDaysEnding("dormantVeteran", today, 1)); // played today, but just a fluke
        allDates.addAll(consecutiveDaysEnding("active", today, 1));
        stubStreakStats(allDates);
        doReturn(List.of(roundCount("dormantVeteran", 5L), roundCount("active", 35L)))
                .when(guessRepository).countRoundsBySteamIdInAndGameDateBetween(anyList(), any(), any());

        assertWinner("active");
    }

    @Test
    void dayStreakTierOutranksMilestoneFallback() {
        stubAllTimeStats(allTimeRow("streaker", 100, 2.0), allTimeRow("oneAndDone", 100, 2.0));
        final List<DateEntry> allDates = new ArrayList<>();
        allDates.addAll(consecutiveDaysEnding("streaker", today, 6)); // active 6-day streak, >= MIN_DAY_STREAK
        allDates.addAll(consecutiveDaysEnding("oneAndDone", today, 1)); // only played today — milestone tier only
        stubStreakStats(allDates);

        assertWinner("streaker", PlayerSpotlightInsightType.DAY_STREAK);
    }

    @Test
    void fallsBackToMilestoneWhenNoOneHasANotableStory() {
        stubAllTimeStats(allTimeRow("onlySteadyPlayer", 90, 2.5));
        stubStreakStats(consecutiveDaysEnding("onlySteadyPlayer", today, 1));

        assertWinner("onlySteadyPlayer", PlayerSpotlightInsightType.MILESTONE);
    }

    @Test
    void doesNothingWhenNoOneHasEverPlayed() {
        // Not even the last-resort relaxation in findEligibleCandidates() can invent a
        // candidate when literally nobody has ever recorded a round.
        stubAllTimeStats();

        service.computeAndPersistForToday();

        verify(playerSpotlightRepository, never()).save(any());
    }

    @Test
    void fallsBackToLastResortCandidateWhenNoOneMeetsTheEstablishedBar() {
        // Nobody clears the normal 70-rounds/35-in-14-days bar, but someone has played at
        // least once — the box should still appear via the last-resort relaxation rather than
        // disappearing for the day.
        stubAllTimeStats(allTimeRow("tooFewRounds", 10, 2.0));
        stubStreakStats(consecutiveDaysEnding("tooFewRounds", today, 1));

        assertWinner("tooFewRounds", PlayerSpotlightInsightType.MILESTONE);
    }

    @Test
    void playerCooldownExcludesRecentlyFeaturedPlayerWhenAlternativesExist() {
        stubAllTimeStats(allTimeRow("recentlyFeatured", 100, 2.0), allTimeRow("freshPlayer", 100, 2.0));
        final List<DateEntry> allDates = new ArrayList<>();
        allDates.addAll(consecutiveDaysEnding("recentlyFeatured", today, 1));
        allDates.addAll(consecutiveDaysEnding("freshPlayer", today, 1));
        stubStreakStats(allDates);
        // Both candidates only qualify for the MILESTONE fallback (single date, no other
        // tier-qualifying signal), so once the cooldown drops "recentlyFeatured", "freshPlayer"
        // is the only remaining candidate — no need to replicate the RNG.
        when(playerSpotlightRepository.findByGameDateBetween(any(), any()))
                .thenReturn(List.of(yesterdaySpotlight("recentlyFeatured", PlayerSpotlightInsightType.MILESTONE)));

        assertWinner("freshPlayer");
    }

    @Test
    void playerCooldownIsIgnoredWhenExcludingTheOnlyEligiblePlayerWouldLeaveNoSpotlight() {
        stubAllTimeStats(allTimeRow("onlyPlayer", 100, 2.0));
        stubStreakStats(consecutiveDaysEnding("onlyPlayer", today, 1));
        // "onlyPlayer" is the only eligible candidate today, but was also featured yesterday.
        // The player cooldown must not suppress the entire pool just to enforce variety.
        when(playerSpotlightRepository.findByGameDateBetween(any(), any()))
                .thenReturn(List.of(yesterdaySpotlight("onlyPlayer", PlayerSpotlightInsightType.MILESTONE)));

        assertWinner("onlyPlayer");
    }

    @Test
    void skipsRecomputeWhenAlreadyPersistedForToday() {
        when(playerSpotlightRepository.existsById(today)).thenReturn(true);

        service.computeAndPersistForToday();

        verify(guessRepository, never()).aggregateAllTimeStatsHavingMinRounds(anyLong());
        verify(playerSpotlightRepository, never()).save(any());
    }

    @Test
    void tieBreakAmongEqualTierCandidatesIsDeterministicForTheDay() {
        stubAllTimeStats(allTimeRow("playerA", 90, 2.0), allTimeRow("playerB", 90, 2.0));
        final List<DateEntry> allDates = new ArrayList<>();
        allDates.addAll(consecutiveDaysEnding("playerA", today, 1));
        allDates.addAll(consecutiveDaysEnding("playerB", today, 1));
        stubStreakStats(allDates);

        final String picked = compute().getSteamId();

        // Both candidates are tied in the MILESTONE tier — the winner must match the
        // documented tie-break: sort by steamId, then a Random seeded by the mixed epoch day.
        final List<String> sorted = List.of("playerA", "playerB").stream().sorted().toList();
        final int expectedIndex = new Random(PlayerSpotlightService.mixSeed(today.toEpochDay())).nextInt(sorted.size());
        assertEquals(sorted.get(expectedIndex), picked);
    }

    @Test
    void topCommentTierWinsWhenEligibleAuthorHadYesterdaysMostReactedComment() {
        final LocalDate yesterday = today.minusDays(1);
        stubAllTimeStats(allTimeRow("commenter", 100, 2.0));
        stubStreakStats(consecutiveDaysEnding("commenter", yesterday, 1));

        final Comment comment = new Comment();
        comment.setId(77L);
        comment.setSteamId("commenter");
        comment.setGameDate(yesterday);
        comment.setBody("These picks were wild");
        comment.setArchived(false);
        comment.setCreatedAt(OffsetDateTime.parse("2026-07-30T18:00:00Z"));
        when(commentRepository.findTopReactedCommentId(yesterday)).thenReturn(Optional.of(77L));
        when(commentRepository.findById(77L)).thenReturn(Optional.of(comment));

        final CommentReactionRepository.ReactionCountRow countRow = Projections.of(
                CommentReactionRepository.ReactionCountRow.class,
                "commentId", 77L, "reactionType", ReactionType.THUMBS_UP, "reactionCount", 5L);
        when(commentReactionRepository.countByCommentIds(List.of(77L))).thenReturn(List.of(countRow));

        final PlayerSpotlight saved = compute();

        assertEquals("commenter", saved.getSteamId());
        assertEquals(PlayerSpotlightInsightType.TOP_COMMENT, saved.getInsightType());
        assertTrue(saved.getDetail().contains("These picks were wild"));
        assertEquals(5.0, saved.getStatValue());
    }

    @Test
    void bestDayEverTierWinsWhenYesterdayIsANewPersonalRecord() {
        final LocalDate yesterday = today.minusDays(1);
        stubAllTimeStats(allTimeRow("recordBreaker", 100, 2.0));
        stubStreakStats(consecutiveDaysEnding("recordBreaker", yesterday, 1));

        when(guessRepository.findDailyTotalsBySteamIdIn(anyList())).thenReturn(List.of(
                dailyTotal("recordBreaker", yesterday.minusDays(10), 8),
                dailyTotal("recordBreaker", yesterday.minusDays(5), 12),
                dailyTotal("recordBreaker", yesterday, 24)));

        assertWinner("recordBreaker", PlayerSpotlightInsightType.BEST_DAY_EVER);
    }

    @Test
    void beatTheOddsTierWinsWhenCandidateAcedTheHardestRoundOfTheDay() {
        final LocalDate yesterday = today.minusDays(1);
        stubAllTimeStats(allTimeRow("oddsBeater", 100, 2.0));
        stubStreakStats(consecutiveDaysEnding("oddsBeater", yesterday, 1));

        when(guessRepository.findRoundAvgScoresInRange(yesterday, yesterday)).thenReturn(List.of(
                Projections.of(GuessRepository.RoundAvgScoreRow.class,
                        "gameDate", yesterday, "roundIndex", 3, "avgScore", 1.2, "playerCount", 20L)));

        final Guess theirGuess = guess("oddsBeater", yesterday, 5);
        theirGuess.setRoundIndex(3);
        when(guessRepository.findByGameDateAndRoundIndex(yesterday, 3)).thenReturn(List.of(theirGuess));

        assertWinner("oddsBeater", PlayerSpotlightInsightType.BEAT_THE_ODDS);
    }

    @Test
    void welcomeBackTierReportsSkippedDaysNotTheCalendarSpan() {
        final LocalDate mostRecent = today.minusDays(1);
        final LocalDate beforeGap = mostRecent.minusDays(5); // five days apart => four days off

        stubAllTimeStats(allTimeRow("returner", 100, 2.0));
        final List<DateEntry> dates = new ArrayList<>();
        dates.add(dateRow("returner", mostRecent));
        dates.add(dateRow("returner", beforeGap));
        stubStreakStats(dates);
        stubRecentHistory(List.of(guess("returner", mostRecent, 4), guess("returner", mostRecent, 3)));

        final PlayerSpotlight saved = compute();

        assertEquals(PlayerSpotlightInsightType.WELCOME_BACK, saved.getInsightType());
        assertEquals("returner", saved.getSteamId());
        assertEquals(4.0, saved.getStatValue(),
                "four days off must report four, not the five-day calendar span");
    }

    @Test
    void welcomeBackTierRejectsACandidateWhoseSkippedDaysAreBelowTheThreshold() {
        final LocalDate mostRecent = today.minusDays(1);
        // Four calendar days apart means only three days off, one short of the 4-day minimum.
        final LocalDate beforeGap = mostRecent.minusDays(4);

        stubAllTimeStats(allTimeRow("returner", 100, 2.0));
        final List<DateEntry> dates = new ArrayList<>();
        dates.add(dateRow("returner", mostRecent));
        dates.add(dateRow("returner", beforeGap));
        stubStreakStats(dates);
        stubRecentHistory(List.of(guess("returner", mostRecent, 4), guess("returner", mostRecent, 3)));

        service.computeAndPersistForToday();

        final ArgumentCaptor<PlayerSpotlight> captor = ArgumentCaptor.forClass(PlayerSpotlight.class);
        verify(playerSpotlightRepository, atLeast(0)).save(captor.capture());
        assertTrue(captor.getAllValues().stream()
                        .noneMatch(s -> s.getInsightType() == PlayerSpotlightInsightType.WELCOME_BACK),
                "three days off is below WELCOME_BACK_MIN_GAP_DAYS");
    }

    @Test
    void mostImprovedTierWinsWhenRecentFormIsClearlyBetterThanBefore() {
        stubAllTimeStats(allTimeRow("improver", 100, 2.0));
        stubStreakStats(consecutiveDaysEnding("improver", today, 1));

        final LocalDate last30Start = today.minusDays(30);
        final LocalDate prior30Start = today.minusDays(60);
        final List<Guess> history = new ArrayList<>();
        for (int i = 0; i < 15; i++) history.add(guess("improver", last30Start.plusDays(i), 4));
        for (int i = 0; i < 15; i++) history.add(guess("improver", prior30Start.plusDays(i), 2));
        stubRecentHistory(history);

        assertWinner("improver", PlayerSpotlightInsightType.MOST_IMPROVED);
    }

    @Test
    void lotteryPicksAmongMultipleQualifyingCompetitiveTiers() {
        // Two candidates, each qualifying for a *different* competitive tier at the
        // same time: "streaker" qualifies for DAY_STREAK and "improver" qualifies for
        // MOST_IMPROVED. This is the first test in the suite where qualifying.size() > 1,
        // so it's the first to actually exercise the random draw in compute() rather than
        // the single-candidate short-circuit every other tier test relies on.
        stubAllTimeStats(allTimeRow("streaker", 100, 2.0), allTimeRow("improver", 100, 2.0));
        final List<DateEntry> allDates = new ArrayList<>();
        allDates.addAll(consecutiveDaysEnding("streaker", today, 6)); // active 6-day streak, >= MIN_DAY_STREAK
        allDates.addAll(consecutiveDaysEnding("improver", today, 1)); // only played today — too short for DAY_STREAK
        stubStreakStats(allDates);

        final LocalDate last30Start = today.minusDays(30);
        final LocalDate prior30Start = today.minusDays(60);
        final List<Guess> history = new ArrayList<>();
        for (int i = 0; i < 15; i++) history.add(guess("improver", last30Start.plusDays(i), 4));
        for (int i = 0; i < 15; i++) history.add(guess("improver", prior30Start.plusDays(i), 2));
        stubRecentHistory(history);

        // Neither candidate spuriously qualifies for the other's tier or for
        // BEST_DAY_EVER / BEAT_THE_ODDS / WELCOME_BACK / HOT_STREAK:
        // - "streaker" has no entries in the stubbed history prefetch (only
        //   "improver" does), so historyByPlayer.getOrDefault("streaker", ...) is always
        //   empty — it never clears any tier's round-count floor.
        // - "improver" has only a single date in datesDesc, so its current streak is
        //   1 (< MIN_DAY_STREAK) and it has no second date for WELCOME_BACK's gap check;
        //   its stubbed history also falls entirely outside HOT_STREAK's 14-day window.
        // - BEAT_THE_ODDS relies on findRoundAvgScoresInRange, left at setUp()'s default
        //   empty-list stub.
        final PlayerSpotlight saved = compute();

        // Independently reproduce the documented lottery: qualifying tiers are collected
        // in compute()'s fixed evaluation order (DAY_STREAK before MOST_IMPROVED here),
        // then one is drawn via new Random(mixSeed(today.toEpochDay())).nextInt(qualifying.size()).
        final List<PlayerSpotlightInsightType> qualifyingInOrder =
                List.of(PlayerSpotlightInsightType.DAY_STREAK, PlayerSpotlightInsightType.MOST_IMPROVED);
        final int expectedIndex = new Random(PlayerSpotlightService.mixSeed(today.toEpochDay())).nextInt(qualifyingInOrder.size());
        final PlayerSpotlightInsightType expectedType = qualifyingInOrder.get(expectedIndex);
        final String expectedSteamId =
                expectedType == PlayerSpotlightInsightType.DAY_STREAK ? "streaker" : "improver";

        assertEquals(expectedType, saved.getInsightType());
        assertEquals(expectedSteamId, saved.getSteamId());
    }

    @Test
    void cooldownExcludesRecentlyFeaturedTierFromLottery() {
        // Same two-candidate, two-tier setup as lotteryPicksAmongMultipleQualifyingCompetitiveTiers
        // ("streaker" qualifies for DAY_STREAK, "improver" for MOST_IMPROVED), but DAY_STREAK was
        // already featured yesterday. The cooldown should drop it from today's pool, leaving
        // MOST_IMPROVED as the only (and thus deterministic) winner — no need to replicate the RNG.
        stubAllTimeStats(allTimeRow("streaker", 100, 2.0), allTimeRow("improver", 100, 2.0));
        final List<DateEntry> allDates = new ArrayList<>();
        allDates.addAll(consecutiveDaysEnding("streaker", today, 6));
        allDates.addAll(consecutiveDaysEnding("improver", today, 1));
        stubStreakStats(allDates);

        final LocalDate last30Start = today.minusDays(30);
        final LocalDate prior30Start = today.minusDays(60);
        final List<Guess> history = new ArrayList<>();
        for (int i = 0; i < 15; i++) history.add(guess("improver", last30Start.plusDays(i), 4));
        for (int i = 0; i < 15; i++) history.add(guess("improver", prior30Start.plusDays(i), 2));
        stubRecentHistory(history);

        when(playerSpotlightRepository.findByGameDateBetween(any(), any()))
                .thenReturn(List.of(yesterdaySpotlight("someoneElse", PlayerSpotlightInsightType.DAY_STREAK)));

        assertWinner("improver", PlayerSpotlightInsightType.MOST_IMPROVED);
    }

    @Test
    void cooldownIsIgnoredWhenExcludingTheOnlyQualifyingTierWouldLeaveNoSpotlight() {
        stubAllTimeStats(allTimeRow("streaker", 100, 2.0));
        stubStreakStats(consecutiveDaysEnding("streaker", today, 6));
        // DAY_STREAK is the only qualifying tier today, but it was also featured yesterday.
        // The cooldown must not suppress the entire competitive pool just to enforce variety.
        when(playerSpotlightRepository.findByGameDateBetween(any(), any()))
                .thenReturn(List.of(yesterdaySpotlight("streaker", PlayerSpotlightInsightType.DAY_STREAK)));

        assertWinner("streaker", PlayerSpotlightInsightType.DAY_STREAK);
    }

    @Test
    void listSpotlightsForPlayerMapsPersistedEntitiesToHistoryEntries() {
        final PlayerSpotlight yesterday = new PlayerSpotlight();
        yesterday.setGameDate(today.minusDays(1));
        yesterday.setSteamId("historyPlayer");
        yesterday.setInsightType(PlayerSpotlightInsightType.HOT_STREAK);
        yesterday.setHeadline("In red-hot form!");
        yesterday.setDetail("Averaging 4.0 pts/round over the last 14 days — well above their usual 2.0.");
        yesterday.setStatLabel("Recent avg");
        yesterday.setStatValue(4.0);

        when(playerSpotlightRepository.findTop10BySteamIdOrderByGameDateDesc("historyPlayer"))
                .thenReturn(List.of(yesterday));

        final List<PlayerSpotlightService.SpotlightHistoryEntry> history =
                service.listSpotlightsForPlayer("historyPlayer");

        assertEquals(1, history.size());
        final PlayerSpotlightService.SpotlightHistoryEntry entry = history.get(0);
        assertEquals(today.minusDays(1), entry.gameDate());
        assertEquals(PlayerSpotlightInsightType.HOT_STREAK, entry.insightType());
        assertEquals("In red-hot form!", entry.headline());
        assertEquals(4.0, entry.statValue());
    }

    @Test
    void fallsBackToWeeklyAchievementWhenNoCompetitiveTierQualifies() {
        stubAllTimeStats(allTimeRow("achiever", 100, 2.0));
        stubStreakStats(consecutiveDaysEnding("achiever", today, 1));

        final StatisticsService.UserLabel label = new StatisticsService.UserLabel(
                "achiever", StatisticsService.UserAchievement.SHARPSHOOTER, null, 4.2, null, null, null);
        when(statisticsService.getUserAchievementsWeekly()).thenReturn(List.of(label));

        final PlayerSpotlight saved = compute();

        assertEquals("achiever", saved.getSteamId());
        assertEquals(PlayerSpotlightInsightType.WEEKLY_ACHIEVEMENT, saved.getInsightType());
    }

    @ParameterizedTest
    @MethodSource("milestoneCases")
    void milestoneTierUsesNiceNumberFramingNearMilestones(String steamId, long rounds, long totalPoints,
                                                          long milestone, String unit, long remaining) {
        stubAllTimeStats(allTimeRow(steamId, rounds, 2.0, totalPoints));
        stubStreakStats(consecutiveDaysEnding(steamId, today, 1));

        final PlayerSpotlight saved = compute();

        assertEquals(PlayerSpotlightInsightType.MILESTONE, saved.getInsightType());
        final List<String> possibleDetails = PlayerSpotlightService.MILESTONE_CLOSING_IN_DETAILS.stream()
                .map(template -> String.format(template, milestone, unit, remaining))
                .toList();
        assertTrue(possibleDetails.contains(saved.getDetail()));
    }

    private static Stream<Arguments> milestoneCases() {
        return Stream.of(
                Arguments.of("almostCentury", 98L, 400L, 100L, "rounds", 2L),
                Arguments.of("almostThousandPoints", 150L, 995L, 1000L, "lifetime points", 5L));
    }
}
