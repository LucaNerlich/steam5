package org.steam5.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import org.steam5.config.SeasonProperties;
import org.steam5.domain.Season;
import org.steam5.domain.SeasonAwardCategory;
import org.steam5.domain.SeasonAwardResult;
import org.steam5.domain.SeasonStatus;
import org.steam5.repository.GuessRepository;
import org.steam5.repository.SeasonAwardResultRepository;
import org.steam5.repository.SeasonRepository;
import org.steam5.testsupport.Projections;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class SeasonServiceTest {

    private SeasonRepository seasonRepository;
    private SeasonAwardResultRepository awardResultRepository;
    private GuessRepository guessRepository;
    private SeasonCreatorService seasonCreator;
    private SeasonProperties seasonProperties;
    private SeasonService service;

    @BeforeEach
    void setUp() {
        seasonRepository = mock(SeasonRepository.class);
        awardResultRepository = mock(SeasonAwardResultRepository.class);
        guessRepository = mock(GuessRepository.class);
        seasonCreator = mock(SeasonCreatorService.class);
        seasonProperties = new SeasonProperties();
        service = new SeasonService(seasonRepository, awardResultRepository, guessRepository,
                seasonProperties, seasonCreator);
    }

    private static Season seasonWith(int number, LocalDate start, LocalDate end, SeasonStatus status) {
        Season s = new Season();
        s.setId((long) number);
        s.setSeasonNumber(number);
        s.setStartDate(start);
        s.setEndDate(end);
        s.setStatus(status);
        return s;
    }

    private static GuessRepository.SeasonStatRow statRow(String steamId, long totalPoints, long hits,
                                                          long flops, long rounds, long activeDays) {
        return Projections.of(GuessRepository.SeasonStatRow.class,
                "steamId", steamId, "totalPoints", totalPoints, "hits", hits,
                "flops", flops, "rounds", rounds, "activeDays", activeDays);
    }

    private static GuessRepository.DailyAvgScoreRow dailyAvgRow(LocalDate date, Double avgScore, Long playerCount) {
        return Projections.of(GuessRepository.DailyAvgScoreRow.class,
                "gameDate", date, "avgScore", avgScore, "playerCount", playerCount);
    }

    private static GuessRepository.RoundAvgScoreRow roundAvgRow(LocalDate date, int roundIndex, long appId,
                                                                 String appName, double avgScore, long playerCount) {
        return Projections.of(GuessRepository.RoundAvgScoreRow.class,
                "gameDate", date, "roundIndex", roundIndex, "appId", appId, "appName", appName,
                "avgScore", avgScore, "playerCount", playerCount);
    }

    // ensureSeasonForDate ---------------------------------------------------------------

    @Test
    void ensureSeasonForDate_returnsExistingSeasonWhenFound() {
        LocalDate date = LocalDate.of(2026, 1, 15);
        Season existing = seasonWith(1, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 30), SeasonStatus.ACTIVE);
        when(seasonRepository.findByStartDateLessThanEqualAndEndDateGreaterThanEqual(date, date))
                .thenReturn(Optional.of(existing));

        Season result = service.ensureSeasonForDate(date);

        assertSame(existing, result);
        verify(seasonCreator, never()).createSeasonsUntil(any());
    }

    @Test
    void ensureSeasonForDate_callsCreatorWhenNoSeasonFound() {
        LocalDate date = LocalDate.of(2026, 1, 15);
        Season created = seasonWith(1, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 30), SeasonStatus.ACTIVE);
        when(seasonRepository.findByStartDateLessThanEqualAndEndDateGreaterThanEqual(date, date))
                .thenReturn(Optional.empty());
        when(seasonCreator.createSeasonsUntil(date)).thenReturn(created);

        Season result = service.ensureSeasonForDate(date);

        assertSame(created, result);
        verify(seasonCreator, times(1)).createSeasonsUntil(date);
    }

    @Test
    void ensureSeasonForDate_retriesOnDataIntegrityViolation() {
        LocalDate date = LocalDate.of(2026, 1, 15);
        Season recovered = seasonWith(1, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 30), SeasonStatus.ACTIVE);
        when(seasonRepository.findByStartDateLessThanEqualAndEndDateGreaterThanEqual(date, date))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(recovered));
        when(seasonCreator.createSeasonsUntil(date))
                .thenThrow(new DataIntegrityViolationException("conflict"));

        Season result = service.ensureSeasonForDate(date);

        assertSame(recovered, result);
        verify(seasonRepository, times(2))
                .findByStartDateLessThanEqualAndEndDateGreaterThanEqual(date, date);
    }

    @Test
    void ensureSeasonForDate_throwsWhenSecondFindAlsoFails() {
        LocalDate date = LocalDate.of(2026, 1, 15);
        when(seasonRepository.findByStartDateLessThanEqualAndEndDateGreaterThanEqual(date, date))
                .thenReturn(Optional.empty());
        when(seasonCreator.createSeasonsUntil(date))
                .thenThrow(new DataIntegrityViolationException("conflict"));

        assertThrows(IllegalStateException.class, () -> service.ensureSeasonForDate(date));
    }

    @Test
    void ensureSeasonForDate_throwsWhenTheCreatorReturnsANonCoveringSeason() {
        // A future-dated season (operator back-fill) is the highest-numbered one, so the creator
        // returns it for every date; it must not be served as "current".
        LocalDate date = LocalDate.of(2026, 10, 16);
        Season future = seasonWith(1, LocalDate.of(2027, 1, 1), LocalDate.of(2027, 1, 30), SeasonStatus.ACTIVE);
        when(seasonRepository.findByStartDateLessThanEqualAndEndDateGreaterThanEqual(date, date))
                .thenReturn(Optional.empty());
        when(seasonCreator.createSeasonsUntil(date)).thenReturn(future);

        assertThrows(IllegalStateException.class, () -> service.ensureSeasonForDate(date));
    }

    @Test
    void backfillRange_rejectsAFutureStartDate() {
        LocalDate future = LocalDate.now(java.time.ZoneOffset.UTC).plusDays(1);

        assertThrows(IllegalArgumentException.class, () -> service.backfillRange(future, future.plusDays(30)));
    }

    @Test
    void ensureSeasonForDate_throwsOnNullDate() {
        assertThrows(NullPointerException.class, () -> service.ensureSeasonForDate(null));
    }

    // buildSeasonReport -----------------------------------------------------------------

    @Test
    void buildSeasonReport_returnsEmptyStatsForFutureSeasonWithNoData() {
        LocalDate today = LocalDate.now();
        Season future = seasonWith(99, today.plusDays(10), today.plusDays(40), SeasonStatus.ACTIVE);

        SeasonService.SeasonReport report = service.buildSeasonReport(future);

        assertNotNull(report);
        assertTrue(report.players().isEmpty());
        assertNotNull(report.summary());
        assertEquals(0, report.summary().totalPlayers());
        assertNull(report.summary().dataThrough());
        verify(guessRepository, never()).findSeasonStats(any(), any());
    }

    @Test
    void buildSeasonReport_throwsOnNullSeason() {
        assertThrows(NullPointerException.class, () -> service.buildSeasonReport(null));
    }

    // backfillHistoricalSeasons ---------------------------------------------------------

    @Test
    void backfillHistoricalSeasons_returnsEmptyListWhenNoGuesses() {
        when(guessRepository.findEarliestGameDate()).thenReturn(Optional.empty());

        List<Season> result = service.backfillHistoricalSeasons();

        assertTrue(result.isEmpty());
        verify(seasonRepository, never()).save(any());
    }

    @Test
    void backfillHistoricalSeasons_delegatesRangeFromEarliestToLatestGuess() {
        LocalDate onlyDate = LocalDate.of(2026, 1, 1);
        when(guessRepository.findEarliestGameDate()).thenReturn(Optional.of(onlyDate));
        when(guessRepository.findLatestGameDate()).thenReturn(Optional.of(onlyDate));
        when(seasonRepository.findTopByOrderBySeasonNumberDesc()).thenReturn(Optional.empty());
        when(seasonRepository.save(any(Season.class))).thenAnswer(inv -> inv.getArgument(0));

        List<Season> result = service.backfillHistoricalSeasons();

        assertEquals(1, result.size());
        assertEquals(1, result.get(0).getSeasonNumber());
        assertEquals(onlyDate, result.get(0).getStartDate());
        // The length rule is shared with SeasonCreatorService (SeasonProperties defaults to 30
        // days), so this path must produce the same inclusive window.
        assertEquals(onlyDate.plusDays(29), result.get(0).getEndDate(),
                "a 30-day season window, from the shared length rule");
        verify(guessRepository, times(1)).findLatestGameDate();
    }

    // buildSeasonReport (stats aggregation path) ---------------------------------------------

    @Test
    void buildSeasonReport_computesSummaryAndSortsPlayersByPointsDescending() {
        // Season is fully in the past, so candidateEnd resolves to its fixed endDate rather
        // than today's date — keeps the mocked repository call arguments deterministic
        // regardless of the test machine's timezone vs. the service's UTC "today".
        LocalDate start = LocalDate.of(2020, 1, 1);
        LocalDate end = LocalDate.of(2020, 1, 30);
        Season completed = seasonWith(1, start, end, SeasonStatus.FINALIZED);

        GuessRepository.SeasonStatRow rowA = statRow("playerA", 50L, 5L, 1L, 10L, 8L);
        GuessRepository.SeasonStatRow rowB = statRow("playerB", 80L, 6L, 0L, 12L, 10L);

        when(guessRepository.findSeasonStats(start, end)).thenReturn(List.of(rowA, rowB));
        when(guessRepository.findSeasonLongestStreaks(start, end)).thenReturn(List.of());

        SeasonService.SeasonReport report = service.buildSeasonReport(completed);

        assertEquals(2, report.players().size());
        assertEquals("playerB", report.players().get(0).steamId());
        assertEquals(80L, report.players().get(0).totalPoints());
        assertEquals("playerA", report.players().get(1).steamId());

        SeasonService.SeasonSummary summary = report.summary();
        assertEquals(2, summary.totalPlayers());
        assertEquals(22L, summary.totalRounds());
        assertEquals(130L, summary.totalPoints());
        assertEquals(11L, summary.totalHits());
        assertEquals(9.0d, summary.averageActiveDays());
        assertEquals(end, summary.dataThrough());
    }

    @Test
    void buildSeasonReport_usesAggregatedLongestStreaks() {
        LocalDate start = LocalDate.of(2020, 1, 1);
        LocalDate end = LocalDate.of(2020, 1, 30);
        Season completed = seasonWith(2, start, end, SeasonStatus.FINALIZED);

        GuessRepository.SeasonStatRow rowA = statRow("playerA", 50L, 5L, 1L, 10L, 8L);
        GuessRepository.SeasonLongestStreakRow streak =
                Projections.of(GuessRepository.SeasonLongestStreakRow.class, "steamId", "playerA", "longestStreak", 12);
        when(guessRepository.findSeasonStats(start, end)).thenReturn(List.of(rowA));
        when(guessRepository.findSeasonLongestStreaks(start, end)).thenReturn(List.of(streak));

        SeasonService.SeasonReport report = service.buildSeasonReport(completed);

        assertEquals(12L, report.players().getFirst().longestStreak());
    }

    // buildSeasonHighlights -------------------------------------------------------------------

    @Test
    void buildSeasonHighlights_returnsAllNullsWhenSeasonHasNotStarted() {
        LocalDate today = LocalDate.now();
        Season future = seasonWith(10, today.plusDays(5), today.plusDays(20), SeasonStatus.PLANNED);

        SeasonService.SeasonDailyHighlights highlights = service.buildSeasonHighlights(future);

        assertNull(highlights.highestAvg());
        assertNull(highlights.lowestAvg());
        assertNull(highlights.busiest());
        assertNull(highlights.easiestRound());
        assertNull(highlights.hardestRound());
        verify(guessRepository, never()).findDailyAvgScoresInRange(any(), any());
    }

    @Test
    void buildSeasonHighlights_picksHighestLowestBusiestDayAndEasiestHardestRound() {
        // Fully-past season: candidateEnd resolves to the fixed endDate, keeping the mocked
        // repository call arguments deterministic regardless of the machine's timezone.
        LocalDate start = LocalDate.of(2020, 1, 1);
        LocalDate end = LocalDate.of(2020, 1, 10);
        Season completed = seasonWith(11, start, end, SeasonStatus.FINALIZED);

        when(guessRepository.findDailyAvgScoresInRange(start, end)).thenReturn(List.of(
                dailyAvgRow(start, 3.0d, 10L),
                dailyAvgRow(start.plusDays(1), 5.0d, 3L),
                dailyAvgRow(start.plusDays(2), 1.0d, 20L)));

        when(guessRepository.findRoundAvgScoresInRange(start, end)).thenReturn(List.of(
                roundAvgRow(start, 1, 100L, "Game A", 4.0d, 5L),
                roundAvgRow(start.plusDays(1), 2, 101L, "Game B", 4.0d, 8L),
                roundAvgRow(start.plusDays(2), 3, 102L, "Game C", 1.0d, 50L)));

        SeasonService.SeasonDailyHighlights highlights = service.buildSeasonHighlights(completed);

        assertEquals(start.plusDays(1), highlights.highestAvg().date());
        assertEquals(5.0d, highlights.highestAvg().avgScore());
        assertEquals(start.plusDays(2), highlights.lowestAvg().date());
        assertEquals(1.0d, highlights.lowestAvg().avgScore());
        assertEquals(start.plusDays(2), highlights.busiest().date());
        assertEquals(20L, highlights.busiest().playerCount());

        // easiest round: highest avgScore, ties broken by higher playerCount (round2 beats round1)
        assertEquals("Game B", highlights.easiestRound().appName());
        assertEquals(8L, highlights.easiestRound().playerCount());
        // hardest round: lowest avgScore
        assertEquals("Game C", highlights.hardestRound().appName());
    }

    @Test
    void buildSeasonHighlights_busiestSkipsNullAvgScoreRows() {
        LocalDate start = LocalDate.of(2020, 1, 1);
        LocalDate end = LocalDate.of(2020, 1, 5);
        Season completed = seasonWith(12, start, end, SeasonStatus.FINALIZED);

        when(guessRepository.findDailyAvgScoresInRange(start, end)).thenReturn(List.of(
                dailyAvgRow(start, null, 100L),
                dailyAvgRow(start.plusDays(1), 2.0d, 1L)));
        when(guessRepository.findRoundAvgScoresInRange(start, end)).thenReturn(List.of());

        SeasonService.SeasonDailyHighlights highlights = service.buildSeasonHighlights(completed);

        // the null-avgScore row is excluded from highest/lowest and busiest; busiest falls back to the
        // next-highest playerCount row that has a non-null avgScore.
        assertEquals(start.plusDays(1), highlights.highestAvg().date());
        assertEquals(start.plusDays(1), highlights.lowestAvg().date());
        assertEquals(start.plusDays(1), highlights.busiest().date());
        assertEquals(1L, highlights.busiest().playerCount());
        assertEquals(2.0d, highlights.busiest().avgScore());
    }

    @Test
    void backfillRange_createsSeasonsBeforeTheEarliestExistingSeason() {
        // Season #1 was seeded at "today" by an on-demand request; historical
        // guesses from early January must still be covered.
        final LocalDate earliestGuess = LocalDate.of(2026, 1, 1);
        final LocalDate latest = LocalDate.of(2026, 1, 31);
        Season existing = seasonWith(1, LocalDate.of(2026, 2, 1), LocalDate.of(2026, 3, 2), SeasonStatus.ACTIVE);
        when(seasonRepository.findFirstByOrderBySeasonNumberAsc()).thenReturn(Optional.of(existing));
        when(seasonRepository.findTopByOrderBySeasonNumberDesc()).thenReturn(Optional.of(existing));
        when(seasonRepository.save(any(Season.class))).thenAnswer(inv -> inv.getArgument(0));

        List<Season> created = service.backfillRange(earliestGuess, latest);

        // Backward fill creates season(s) covering January before season #1 (now #2).
        assertFalse(created.isEmpty());
        assertTrue(created.stream().anyMatch(season -> !season.getStartDate().isAfter(earliestGuess)));
        verify(seasonRepository, times(1)).shiftSeasonNumbersUpBy(1_000_000);
        verify(seasonRepository, times(1)).shiftSeasonNumbersUpBy(-1_000_000 + created.size());
    }

    @Test
    void backfillRange_numbersCreatedSeasonsInStartDateOrder() {
        // A gap of two seasons: the earliest window must get the lowest number, or the season
        // timeline (and the rerun's "earliest season" lookup) walks backwards.
        final LocalDate startInclusive = LocalDate.of(2026, 1, 1);
        final LocalDate existingStart = LocalDate.of(2026, 2, 1);
        Season existing = seasonWith(1, existingStart, LocalDate.of(2026, 3, 2), SeasonStatus.ACTIVE);
        when(seasonRepository.findFirstByOrderBySeasonNumberAsc()).thenReturn(Optional.of(existing));
        when(seasonRepository.findTopByOrderBySeasonNumberDesc()).thenReturn(Optional.of(existing));
        when(seasonRepository.save(any(Season.class))).thenAnswer(inv -> inv.getArgument(0));

        List<Season> created = service.backfillRange(startInclusive, LocalDate.of(2026, 1, 31));

        List<Season> backwardFill = created.stream()
                .filter(season -> season.getStartDate().isBefore(existingStart))
                .sorted(Comparator.comparingInt(Season::getSeasonNumber))
                .toList();
        assertEquals(2, backwardFill.size(), "the two missing windows are created");
        assertEquals(1, backwardFill.get(0).getSeasonNumber());
        assertTrue(backwardFill.get(0).getStartDate().isBefore(backwardFill.get(1).getStartDate()),
                "season #" + backwardFill.get(0).getSeasonNumber() + " starts "
                        + backwardFill.get(0).getStartDate() + " but season #"
                        + backwardFill.get(1).getSeasonNumber() + " starts "
                        + backwardFill.get(1).getStartDate());
        assertFalse(backwardFill.get(0).getStartDate().isAfter(startInclusive),
                "season #1 must start at or before the earliest guess");
        assertTrue(backwardFill.get(1).getEndDate().isBefore(existingStart),
                "the created windows must not overlap the existing season");
    }

    // finalizeSeason ----------------------------------------------------------------------------

    @Test
    void finalizeSeason_generatesAwardsAndTransitionsStatusToFinalized() {
        Season season = seasonWith(20, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 30), SeasonStatus.ACTIVE);
        season.setAwardSeed(42L);
        seasonProperties.getAwards().setCategories(List.of(SeasonAwardCategory.MOST_POINTS));
        seasonProperties.getAwards().setMinRounds(1);

        GuessRepository.SeasonStatRow rowA = statRow("playerA", 100L, 10L, 2L, 20L, 15L);
        GuessRepository.SeasonStatRow rowB = statRow("playerB", 50L, 5L, 1L, 18L, 10L);

        when(seasonRepository.findById(20L)).thenReturn(Optional.of(season));
        when(seasonRepository.claimForFinalization(20L)).thenReturn(1);
        when(guessRepository.findSeasonStats(season.getStartDate(), season.getEndDate()))
                .thenReturn(List.of(rowA, rowB));
        when(guessRepository.findSeasonLongestStreaks(season.getStartDate(), season.getEndDate()))
                .thenReturn(List.of());
        when(seasonRepository.save(any(Season.class))).thenAnswer(inv -> inv.getArgument(0));

        Season result = service.finalizeSeason(season);

        assertEquals(SeasonStatus.FINALIZED, result.getStatus());
        assertNotNull(result.getAwardsFinalizedAt());
        verify(awardResultRepository, times(1)).deleteAllBySeasonId(20L);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<SeasonAwardResult>> captor = ArgumentCaptor.forClass(List.class);
        verify(awardResultRepository, times(1)).saveAll(captor.capture());
        List<SeasonAwardResult> saved = captor.getValue();

        assertEquals(2, saved.size());
        // The roll must be reproducible across JVMs: hash the enum NAME, not the constant
        // (Enum.hashCode is identity-based).
        for (SeasonAwardResult award : saved) {
            final int expected = Math.floorMod(java.util.Objects.hash(
                    42L, award.getCategory().name(), award.getSteamId()), 1_000_000);
            assertEquals(expected == 0 ? 1 : expected, award.getTiebreakRoll());
        }
        assertEquals("playerA", saved.get(0).getSteamId());
        assertEquals(1, saved.get(0).getPlacementLevel());
        assertEquals(100L, saved.get(0).getMetricValue());
        assertEquals("playerB", saved.get(1).getSteamId());
        assertEquals(2, saved.get(1).getPlacementLevel());
    }

    @Test
    void finalizeSeason_excludesPlayersBelowMinRounds() {
        Season season = seasonWith(21, LocalDate.of(2026, 2, 1), LocalDate.of(2026, 2, 28), SeasonStatus.ACTIVE);
        seasonProperties.getAwards().setCategories(List.of(SeasonAwardCategory.MOST_POINTS));
        // default minRounds is 15

        GuessRepository.SeasonStatRow qualifies = statRow("qualifies", 30L, 3L, 0L, 20L, 15L);
        GuessRepository.SeasonStatRow tooFewRounds = statRow("tooFewRounds", 999L, 5L, 0L, 5L, 5L);

        when(seasonRepository.findById(21L)).thenReturn(Optional.of(season));
        when(seasonRepository.claimForFinalization(21L)).thenReturn(1);
        when(guessRepository.findSeasonStats(season.getStartDate(), season.getEndDate()))
                .thenReturn(List.of(qualifies, tooFewRounds));
        when(guessRepository.findSeasonLongestStreaks(season.getStartDate(), season.getEndDate()))
                .thenReturn(List.of());
        when(seasonRepository.save(any(Season.class))).thenAnswer(inv -> inv.getArgument(0));

        service.finalizeSeason(season);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<SeasonAwardResult>> captor = ArgumentCaptor.forClass(List.class);
        verify(awardResultRepository, times(1)).saveAll(captor.capture());
        List<SeasonAwardResult> saved = captor.getValue();

        assertEquals(1, saved.size());
        assertEquals("qualifies", saved.get(0).getSteamId());
    }

    @Test
    void finalizeSeason_producesNoAwardsWhenNoPlayerMeetsThreshold() {
        Season season = seasonWith(22, LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 30), SeasonStatus.ACTIVE);

        when(seasonRepository.findById(22L)).thenReturn(Optional.of(season));
        when(seasonRepository.claimForFinalization(22L)).thenReturn(1);
        when(guessRepository.findSeasonStats(season.getStartDate(), season.getEndDate()))
                .thenReturn(List.of());
        when(guessRepository.findSeasonLongestStreaks(season.getStartDate(), season.getEndDate()))
                .thenReturn(List.of());
        when(seasonRepository.save(any(Season.class))).thenAnswer(inv -> inv.getArgument(0));

        Season result = service.finalizeSeason(season);

        assertEquals(SeasonStatus.FINALIZED, result.getStatus());
        verify(awardResultRepository, times(1)).saveAll(List.of());
    }

    @Test
    void finalizeSeason_rejectsSeasonsThatHaveNotEndedYet() {
        Season season = seasonWith(30, LocalDate.of(2099, 1, 1), LocalDate.of(2099, 1, 30), SeasonStatus.ACTIVE);
        when(seasonRepository.findById(30L)).thenReturn(Optional.of(season));

        final org.springframework.web.server.ResponseStatusException ex = assertThrows(
                org.springframework.web.server.ResponseStatusException.class,
                () -> service.finalizeSeason(season));
        assertEquals(409, ex.getStatusCode().value());
        verify(guessRepository, never()).findSeasonStats(any(), any());
    }

    @Test
    void finalizeSeason_skipsWhenClaimedConcurrently() {
        Season season = seasonWith(31, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 10), SeasonStatus.ACTIVE);
        // The bulk claim clears the persistence context, so the loser re-reads: return the
        // committed FINALIZED row from the second read, not the ACTIVE snapshot it loaded.
        final Season finalized = seasonWith(31, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 10), SeasonStatus.FINALIZED);
        when(seasonRepository.findById(31L)).thenReturn(Optional.of(season), Optional.of(finalized));
        when(seasonRepository.claimForFinalization(31L)).thenReturn(0);

        Season result = service.finalizeSeason(season);

        assertEquals(SeasonStatus.FINALIZED, result.getStatus());
        verify(guessRepository, never()).findSeasonStats(any(), any());
        verify(awardResultRepository, never()).deleteAllBySeasonId(any());
    }

    // backfillRange -------------------------------------------------------------------------

    @ParameterizedTest
    @MethodSource("invalidBackfillRanges")
    void backfillRange_throwsOnInvalidRange(LocalDate start, LocalDate end) {
        assertThrows(IllegalArgumentException.class, () -> service.backfillRange(start, end));
    }

    private static Stream<Arguments> invalidBackfillRanges() {
        final LocalDate day = LocalDate.of(2026, 1, 10);
        return Stream.of(
                Arguments.of(null, day),
                Arguments.of(day, null),
                Arguments.of(day.plusDays(1), day));
    }

    @Test
    void backfillRange_createsFirstSeasonWhenNoneExist() {
        LocalDate start = LocalDate.of(2026, 1, 1);
        when(seasonRepository.findTopByOrderBySeasonNumberDesc()).thenReturn(Optional.empty());
        when(seasonRepository.save(any(Season.class))).thenAnswer(inv -> inv.getArgument(0));

        List<Season> created = service.backfillRange(start, start);

        assertEquals(1, created.size());
        assertEquals(1, created.get(0).getSeasonNumber());
        assertEquals(start, created.get(0).getStartDate());
        assertEquals(start.plusDays(29), created.get(0).getEndDate());
        assertEquals(SeasonStatus.ACTIVE, created.get(0).getStatus());
    }

    @Test
    void backfillRange_createsSeasonsInGapAfterExisting() {
        Season existingLatest = seasonWith(3, LocalDate.of(2025, 12, 1), LocalDate.of(2026, 1, 10), SeasonStatus.FINALIZED);
        when(seasonRepository.findTopByOrderBySeasonNumberDesc()).thenReturn(Optional.of(existingLatest));
        when(seasonRepository.save(any(Season.class))).thenAnswer(inv -> inv.getArgument(0));

        List<Season> created = service.backfillRange(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 2, 15));

        assertEquals(2, created.size());
        assertEquals(4, created.get(0).getSeasonNumber());
        assertEquals(LocalDate.of(2026, 1, 11), created.get(0).getStartDate());
        assertEquals(LocalDate.of(2026, 2, 9), created.get(0).getEndDate());
        assertEquals(5, created.get(1).getSeasonNumber());
        assertEquals(LocalDate.of(2026, 2, 10), created.get(1).getStartDate());
        assertEquals(LocalDate.of(2026, 3, 11), created.get(1).getEndDate());
    }
}
