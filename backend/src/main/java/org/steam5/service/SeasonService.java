package org.steam5.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.steam5.config.SeasonProperties;
import org.steam5.domain.Season;
import org.steam5.domain.SeasonAwardCategory;
import org.steam5.domain.SeasonAwardResult;
import org.steam5.domain.SeasonStatus;
import org.steam5.repository.GuessRepository;
import org.steam5.repository.SeasonAwardResultRepository;
import org.steam5.repository.SeasonRepository;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class SeasonService {

    private final SeasonRepository seasonRepository;
    private final SeasonAwardResultRepository awardResultRepository;
    private final GuessRepository guessRepository;
    private final SeasonProperties seasonProperties;
    private final SeasonCreatorService seasonCreator;

    private static final int TIE_ROLL_MAX = 1_000_000;

    @Transactional(readOnly = true)
    public List<Season> listSeasonsDescending() {
        return seasonRepository.findAllByOrderBySeasonNumberDesc();
    }

    @Transactional(readOnly = true)
    public Optional<Season> findSeason(Long id) {
        return seasonRepository.findById(id);
    }

    @Transactional(readOnly = true)
    public Optional<Season> findSeasonByNumber(int seasonNumber) {
        return seasonRepository.findBySeasonNumber(seasonNumber);
    }

    @Transactional(readOnly = true)
    public Optional<Season> findLatestSeason() {
        return seasonRepository.findTopByOrderBySeasonNumberDesc();
    }

    @Transactional(readOnly = true)
    public List<Season> findActiveSeasons() {
        return seasonRepository.findAllByStatusOrderBySeasonNumberAsc(SeasonStatus.ACTIVE);
    }

    @Transactional(readOnly = true)
    public Optional<Season> findSeasonContaining(LocalDate date) {
        return seasonRepository.findByStartDateLessThanEqualAndEndDateGreaterThanEqual(date, date);
    }

    @Transactional(readOnly = true)
    @Cacheable(value = "season-awards", key = "#seasonId")
    public List<SeasonAwardResult> listAwardsForSeason(Long seasonId) {
        return awardResultRepository.findAllBySeasonIdOrderByCategoryAscPlacementLevelAsc(seasonId);
    }

    @Transactional(readOnly = true)
    @Cacheable(value = "player-awards", key = "#steamId")
    public List<SeasonAwardResult> listAwardsForPlayer(String steamId) {
        return awardResultRepository.findAllBySteamIdOrderBySeasonSeasonNumberDescPlacementLevelAsc(steamId);
    }

    @Transactional(readOnly = true)
    public SeasonReport buildSeasonReport(Season season) {
        Objects.requireNonNull(season, "season");
        LocalDate today = todayUtc();
        LocalDate candidateEnd = season.getEndDate().isBefore(today) ? season.getEndDate() : today;
        boolean hasStats = !candidateEnd.isBefore(season.getStartDate());
        List<PlayerSeasonStat> players = hasStats
                ? buildPlayerSeasonStats(season, candidateEnd)
                : List.of();
        LocalDate dataThrough = hasStats ? candidateEnd : null;
        SeasonSummary summary = summarizeSeason(season, dataThrough, players);
        return new SeasonReport(summary, players);
    }

    @Transactional(readOnly = true)
    public SeasonDailyHighlights buildSeasonHighlights(Season season) {
        Objects.requireNonNull(season, "season");
        LocalDate today = todayUtc();
        LocalDate candidateEnd = season.getEndDate().isBefore(today) ? season.getEndDate() : today;
        if (candidateEnd.isBefore(season.getStartDate())) {
            return new SeasonDailyHighlights(null, null, null, null, null);
        }
        List<GuessRepository.DailyAvgScoreRow> rows = guessRepository.findDailyAvgScoresInRange(season.getStartDate(), candidateEnd);
        List<GuessRepository.RoundAvgScoreRow> roundRows = guessRepository.findRoundAvgScoresInRange(season.getStartDate(), candidateEnd);

        GuessRepository.DailyAvgScoreRow highest = rows.stream()
                .filter(row -> row.getAvgScore() != null)
                .max(Comparator.comparing(GuessRepository.DailyAvgScoreRow::getAvgScore))
                .orElse(null);
        GuessRepository.DailyAvgScoreRow lowest = rows.stream()
                .filter(row -> row.getAvgScore() != null)
                .min(Comparator.comparing(GuessRepository.DailyAvgScoreRow::getAvgScore))
                .orElse(null);
        GuessRepository.DailyAvgScoreRow busiest = rows.stream()
                .filter(row -> row.getPlayerCount() != null && row.getAvgScore() != null)
                .max(Comparator.comparing(GuessRepository.DailyAvgScoreRow::getPlayerCount))
                .orElse(null);

        Comparator<GuessRepository.RoundAvgScoreRow> roundComparator = Comparator
                .comparing(GuessRepository.RoundAvgScoreRow::getAvgScore)
                .thenComparing(GuessRepository.RoundAvgScoreRow::getPlayerCount);

        GuessRepository.RoundAvgScoreRow easiestRound = roundRows.stream()
                .filter(row -> row.getAvgScore() != null)
                .max(roundComparator)
                .orElse(null);

        GuessRepository.RoundAvgScoreRow hardestRound = roundRows.stream()
                .filter(row -> row.getAvgScore() != null)
                .min(roundComparator)
                .orElse(null);

        return new SeasonDailyHighlights(
                toDailyHighlight(highest),
                toDailyHighlight(lowest),
                toDailyHighlight(busiest),
                toRoundHighlight(easiestRound),
                toRoundHighlight(hardestRound)
        );
    }

    @Transactional
    @CacheEvict(value = {"season-current-response", "season-list-response", "season-detail-response"}, allEntries = true)
    public Season ensureSeasonForDate(LocalDate date) {
        Objects.requireNonNull(date, "date");

        return seasonRepository.findByStartDateLessThanEqualAndEndDateGreaterThanEqual(date, date)
                .orElseGet(() -> {
                    final Season created;
                    try {
                        created = seasonCreator.createSeasonsUntil(date);
                    } catch (DataIntegrityViolationException e) {
                        return seasonRepository
                                .findByStartDateLessThanEqualAndEndDateGreaterThanEqual(date, date)
                                .orElseThrow(() -> new IllegalStateException("Season missing after conflict", e));
                    }
                    // The creator only advances forward from the highest-numbered season, so a
                    // season that starts after `date` (an operator back-filled the future, or the
                    // numbering drifted) was served as "current" for as long as it took someone to
                    // notice. Fail loudly instead of returning a non-covering window.
                    if (created.getStartDate().isAfter(date) || created.getEndDate().isBefore(date)) {
                        throw new IllegalStateException("Season " + created.getSeasonNumber()
                                + " (" + created.getStartDate() + " .. " + created.getEndDate()
                                + ") does not cover " + date
                                + " — check the seasons table for a future-dated or inverted window");
                    }
                    return created;
                });
    }

    @Transactional
    @CacheEvict(value = {"season-current-response", "season-list-response", "season-awards-response", "season-detail-response"}, allEntries = true)
    public List<Season> backfillHistoricalSeasons() {
        final Optional<LocalDate> earliestOpt = guessRepository.findEarliestGameDate();
        if (earliestOpt.isEmpty()) {
            log.warn("No guesses found, skipping season backfill.");
            return List.of();
        }
        final LocalDate earliest = earliestOpt.get();
        final LocalDate latest = guessRepository.findLatestGameDate().orElse(earliest);
        return backfillRange(earliest, latest);
    }

    @Transactional
    @CacheEvict(value = {"season-current-response", "season-list-response", "season-awards-response", "season-detail-response"}, allEntries = true)
    public List<Season> backfillRange(LocalDate startInclusive, LocalDate endInclusive) {
        if (startInclusive == null || endInclusive == null) {
            throw new IllegalArgumentException("startDate and endDate must be provided");
        }
        if (startInclusive.isAfter(endInclusive)) {
            throw new IllegalArgumentException("startDate must be on or before endDate");
        }
        // A future start date stores a season that no date can be "current" for, and the creator
        // only advances forward, so the site would serve a future season until an operator fixed
        // the rows. The admin endpoint validates ordering only; refuse the range here.
        if (startInclusive.isAfter(LocalDate.now(ZoneOffset.UTC))) {
            throw new IllegalArgumentException("startDate must not be in the future");
        }

        final List<Season> created = new ArrayList<>();

        // Backward fill: when the earliest season starts AFTER the earliest guess
        // date (typically because an on-demand ensureSeasonForDate seeded season #1
        // at "today"), all historical guesses before it would stay outside any
        // season forever. Shift the existing seasons up to make room, then create
        // the missing early seasons so season #1 starts at the earliest data.
        final Optional<Season> earliest = seasonRepository.findFirstByOrderBySeasonNumberAsc();
        if (earliest.isPresent() && earliest.get().getStartDate().isAfter(startInclusive)) {
            final int missing = missingSeasonCount(startInclusive, earliest.get().getStartDate());
            if (missing > 0) {
                // Two-step shift avoids unique-index collisions while renumbering:
                // first move everything far out of the way, then to its final slot.
                seasonRepository.shiftSeasonNumbersUpBy(1_000_000);
                seasonRepository.shiftSeasonNumbersUpBy(missing - 1_000_000);
                for (int number = missing; number >= 1; number--) {
                    // Offset counts backwards from the existing season: #1 covers the earliest
                    // window. Using `number * length` here gave the largest number the largest
                    // offset, so the numbers ran anti-correlated with their start dates
                    // whenever more than one season had to be created.
                    final long offsetDays = (long) (missing - number + 1) * SeasonCreatorService.seasonLengthDays(seasonProperties);
                    final LocalDate start = earliest.get().getStartDate().minusDays(offsetDays);
                    created.add(seasonRepository.save(SeasonCreatorService.buildSeason(number, start, SeasonStatus.ACTIVE, seasonProperties)));
                }
            }
        }

        Season last = seasonRepository.findTopByOrderBySeasonNumberDesc().orElse(null);
        int nextNumber;

        if (last == null) {
            // Empty table: seed season #1 at the earliest guess date.
            last = seasonRepository.save(SeasonCreatorService.buildSeason(1, startInclusive, SeasonStatus.ACTIVE, seasonProperties));
            created.add(last);
            nextNumber = 2;
        } else {
            nextNumber = last.getSeasonNumber() + 1;
        }

        LocalDate nextStart = last.getEndDate().plusDays(1);
        while (!nextStart.isAfter(endInclusive)) {
            last = seasonRepository.save(SeasonCreatorService.buildSeason(nextNumber++, nextStart, SeasonStatus.ACTIVE, seasonProperties));
            created.add(last);
            nextStart = last.getEndDate().plusDays(1);
        }
        return created;
    }

    /** Number of full season windows needed to cover {@code [startInclusive, earliestStart)}. */
    private int missingSeasonCount(LocalDate startInclusive, LocalDate earliestStart) {
        final long days = ChronoUnit.DAYS.between(startInclusive, earliestStart);
        if (days <= 0) return 0;
        final int length = SeasonCreatorService.seasonLengthDays(seasonProperties);
        return (int) ((days + length - 1) / length);
    }

    @Transactional
    @CacheEvict(value = {"season-current-response", "season-list-response", "season-awards-response", "season-awards", "player-awards", "season-detail-response"}, allEntries = true)
    public Season finalizeSeason(Season season) {
        Objects.requireNonNull(season, "season");
        Season managed = seasonRepository.findById(season.getId()).orElse(season);

        // Guard: only seasons that have fully ended may be finalized — freezing
        // awards computed from partial mid-season data would corrupt published
        // results permanently.
        if (!managed.getEndDate().isBefore(todayUtc())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Season #" + managed.getSeasonNumber() + " has not ended yet and cannot be finalized");
        }

        // Atomic claim: flips ACTIVE → FINALIZED up front, so two concurrent
        // finalizers (multi-instance cron) cannot both delete/re-insert award
        // sets; the loser skips the duplicate work entirely.
        final int claimed = seasonRepository.claimForFinalization(managed.getId());
        if (claimed == 0) {
            // The bulk update cleared the persistence context; re-read so the loser reports
            // the committed FINALIZED row rather than the ACTIVE snapshot it loaded above.
            final Season finalized = seasonRepository.findById(managed.getId()).orElse(managed);
            log.info("Season #{} finalization was claimed by another instance; skipping duplicate work.", finalized.getSeasonNumber());
            return finalized;
        }

        managed = seasonRepository.findById(managed.getId()).orElse(managed);
        log.info("Finalizing season #{} ({} - {})", managed.getSeasonNumber(), managed.getStartDate(), managed.getEndDate());

        List<GuessRepository.SeasonStatRow> rows = guessRepository.findSeasonStats(managed.getStartDate(), managed.getEndDate());
        Map<String, Integer> longestStreaks = loadLongestStreaks(managed.getStartDate(), managed.getEndDate());
        Map<String, SeasonStats> statsByPlayer = rows.stream()
                .map(row -> buildSeasonStats(row, longestStreaks.getOrDefault(row.getSteamId(), 0)))
                .collect(Collectors.toMap(SeasonStats::steamId, Function.identity()));
        final int minRoundsRequired = Math.max(1, seasonProperties.getAwards().getMinRounds());
        statsByPlayer.entrySet().removeIf(entry -> entry.getValue().rounds() < minRoundsRequired);

        awardResultRepository.deleteAllBySeasonId(managed.getId());

        List<SeasonAwardResult> newResults = new ArrayList<>();
        for (SeasonAwardCategory category : seasonProperties.getAwards().getCategories()) {
            newResults.addAll(generateAwardsForCategory(managed, category, statsByPlayer, minRoundsRequired));
        }
        awardResultRepository.saveAll(newResults);

        managed.setStatus(SeasonStatus.FINALIZED);
        managed.setAwardsFinalizedAt(OffsetDateTime.now());
        managed.setUpdatedAt(OffsetDateTime.now());
        return seasonRepository.save(managed);
    }

    private SeasonStats buildSeasonStats(GuessRepository.SeasonStatRow row, int longestStreak) {
        long totalPoints = coerce(row.getTotalPoints());
        long hits = coerce(row.getHits());
        long flops = coerce(row.getFlops());
        long rounds = coerce(row.getRounds());
        long activeDays = row.getActiveDays() != null ? row.getActiveDays() : 0;
        double avgPointsPerDay = activeDays > 0 ? (double) totalPoints / activeDays : 0d;
        return new SeasonStats(row.getSteamId(), totalPoints, hits, flops, rounds, activeDays, avgPointsPerDay, longestStreak);
    }

    private Map<String, Integer> loadLongestStreaks(LocalDate startDate, LocalDate endDate) {
        return guessRepository.findSeasonLongestStreaks(startDate, endDate).stream()
                .collect(Collectors.toMap(GuessRepository.SeasonLongestStreakRow::getSteamId,
                        row -> row.getLongestStreak() != null ? row.getLongestStreak() : 0));
    }

    private List<SeasonAwardResult> generateAwardsForCategory(Season season,
                                                              SeasonAwardCategory category,
                                                              Map<String, SeasonStats> statsByPlayer,
                                                              int minRoundsRequired) {
        if (statsByPlayer.isEmpty()) {
            return List.of();
        }

        final int maxPlacements = Math.max(1, seasonProperties.getAwards().getMaxPlacements());
        Comparator<SeasonStats> comparator = Comparator
                .comparingLong((SeasonStats stats) -> metricValue(category, stats))
                .reversed()
                .thenComparingInt(stats -> tieBreakRoll(season, category, stats.steamId()));

        List<SeasonStats> ordered = statsByPlayer.values().stream()
                .filter(stats -> stats.rounds() >= minRoundsRequired)
                .filter(stats -> metricValue(category, stats) > 0)
                .sorted(comparator)
                .limit(maxPlacements)
                .toList();

        List<SeasonAwardResult> results = new ArrayList<>(ordered.size());
        for (int i = 0; i < ordered.size(); i++) {
            SeasonStats stats = ordered.get(i);
            results.add(buildAward(season, category, stats, i + 1));
        }
        return results;
    }

    private SeasonAwardResult buildAward(Season season,
                                         SeasonAwardCategory category,
                                         SeasonStats stats,
                                         int placementLevel) {
        long metricValue = metricValue(category, stats);
        int roll = tieBreakRoll(season, category, stats.steamId());

        SeasonAwardResult result = new SeasonAwardResult();
        result.setSeason(season);
        result.setCategory(category);
        result.setPlacementLevel(placementLevel);
        result.setSteamId(stats.steamId());
        result.setMetricValue(metricValue);
        result.setTiebreakRoll(roll);
        result.setCreatedAt(OffsetDateTime.now());
        return result;
    }

    private long metricValue(SeasonAwardCategory category, SeasonStats stats) {
        return switch (category) {
            case MOST_POINTS -> stats.totalPoints();
            case MOST_HITS -> stats.hits();
            case HIGHEST_AVG_POINTS_PER_DAY -> Math.round(stats.avgPointsPerDay() * 100.0d);
            case LONGEST_STREAK -> stats.longestStreak();
        };
    }

    private List<PlayerSeasonStat> buildPlayerSeasonStats(Season season, LocalDate statsEnd) {
        List<GuessRepository.SeasonStatRow> rows = guessRepository.findSeasonStats(season.getStartDate(), statsEnd);
        Map<String, Integer> longestStreaks = loadLongestStreaks(season.getStartDate(), statsEnd);
        return rows.stream()
                .map(row -> buildSeasonStats(row, longestStreaks.getOrDefault(row.getSteamId(), 0)))
                .map(this::mapPlayerSeasonStat)
                .sorted(Comparator.comparingLong(PlayerSeasonStat::totalPoints)
                        .reversed()
                        .thenComparing(PlayerSeasonStat::steamId))
                .toList();
    }

    private PlayerSeasonStat mapPlayerSeasonStat(SeasonStats stats) {
        double avgPointsPerRound = stats.rounds() > 0
                ? (double) stats.totalPoints() / stats.rounds()
                : 0d;
        return new PlayerSeasonStat(
                stats.steamId(),
                stats.totalPoints(),
                stats.hits(),
                stats.flops(),
                stats.rounds(),
                stats.activeDays(),
                stats.avgPointsPerDay(),
                avgPointsPerRound,
                stats.longestStreak()
        );
    }

    private SeasonSummary summarizeSeason(Season season,
                                          LocalDate dataThrough,
                                          List<PlayerSeasonStat> players) {
        final int durationDays = (int) Math.max(0, ChronoUnit.DAYS.between(season.getStartDate(), season.getEndDate()) + 1);
        int completedDays = 0;
        if (dataThrough != null) {
            completedDays = (int) (ChronoUnit.DAYS.between(season.getStartDate(), dataThrough) + 1);
            if (completedDays < 0) {
                completedDays = 0;
            } else if (completedDays > durationDays) {
                completedDays = durationDays;
            }
        }

        long totalPlayers = players.size();
        long totalRounds = players.stream().mapToLong(PlayerSeasonStat::rounds).sum();
        long totalPoints = players.stream().mapToLong(PlayerSeasonStat::totalPoints).sum();
        long totalHits = players.stream().mapToLong(PlayerSeasonStat::hits).sum();
        double avgPointsPerRound = totalRounds > 0 ? (double) totalPoints / totalRounds : 0d;
        double avgPointsPerPlayer = totalPlayers > 0 ? (double) totalPoints / totalPlayers : 0d;
        double hitRate = totalRounds > 0 ? (double) totalHits / totalRounds : 0d;
        double avgActiveDays = totalPlayers > 0
                ? players.stream().mapToLong(PlayerSeasonStat::activeDays).average().orElse(0d)
                : 0d;
        long longestStreak = players.stream().mapToLong(PlayerSeasonStat::longestStreak).max().orElse(0L);

        return new SeasonSummary(
                totalPlayers,
                totalRounds,
                totalPoints,
                totalHits,
                avgPointsPerRound,
                avgPointsPerPlayer,
                hitRate,
                avgActiveDays,
                longestStreak,
                durationDays,
                completedDays,
                dataThrough
        );
    }

    private static SeasonDailyHighlights.DailyHighlight toDailyHighlight(GuessRepository.DailyAvgScoreRow row) {
        if (row == null || row.getGameDate() == null || row.getAvgScore() == null) {
            return null;
        }
        long players = row.getPlayerCount() == null ? 0L : row.getPlayerCount();
        return new SeasonDailyHighlights.DailyHighlight(row.getGameDate(), row.getAvgScore(), players);
    }

    private static SeasonDailyHighlights.RoundHighlight toRoundHighlight(GuessRepository.RoundAvgScoreRow row) {
        if (row == null || row.getGameDate() == null || row.getAvgScore() == null) {
            return null;
        }
        long players = row.getPlayerCount() == null ? 0L : row.getPlayerCount();
        String appName = row.getAppName() == null || row.getAppName().isBlank()
                ? String.valueOf(row.getAppId())
                : row.getAppName();
        return new SeasonDailyHighlights.RoundHighlight(
                row.getGameDate(),
                row.getRoundIndex(),
                row.getAppId(),
                appName,
                row.getAvgScore(),
                players
        );
    }

    private int tieBreakRoll(Season season, SeasonAwardCategory category, String steamId) {
        // Enum.hashCode() is identity-based, so hashing the constant made the stored
        // tiebreak roll per-JVM deterministic only. Hash the name to keep it reproducible.
        int hash = Objects.hash(season.getAwardSeed(), category.name(), steamId);
        int roll = Math.floorMod(hash, TIE_ROLL_MAX);
        return roll == 0 ? 1 : roll;
    }

    private static LocalDate todayUtc() {
        return OffsetDateTime.now(ZoneOffset.UTC).toLocalDate();
    }

    private static long coerce(Long value) {
        return value == null ? 0 : value;
    }

    private record SeasonStats(String steamId,
                               long totalPoints,
                               long hits,
                               long flops,
                               long rounds,
                               long activeDays,
                               double avgPointsPerDay,
                               long longestStreak) {
    }

    public record SeasonReport(SeasonSummary summary,
                               List<PlayerSeasonStat> players) {
    }

    public record SeasonSummary(long totalPlayers,
                                long totalRounds,
                                long totalPoints,
                                long totalHits,
                                double averagePointsPerRound,
                                double averagePointsPerPlayer,
                                double hitRate,
                                double averageActiveDays,
                                long longestStreak,
                                int durationDays,
                                int completedDays,
                                LocalDate dataThrough) {
    }

    public record PlayerSeasonStat(String steamId,
                                   long totalPoints,
                                   long hits,
                                   long flops,
                                   long rounds,
                                   long activeDays,
                                   double avgPointsPerDay,
                                   double avgPointsPerRound,
                                   long longestStreak) {
    }

    public record SeasonDailyHighlights(DailyHighlight highestAvg,
                                        DailyHighlight lowestAvg,
                                        DailyHighlight busiest,
                                        RoundHighlight easiestRound,
                                        RoundHighlight hardestRound) {

        public record DailyHighlight(LocalDate date,
                                     double avgScore,
                                     long playerCount) {
        }

        public record RoundHighlight(LocalDate date,
                                     int roundIndex,
                                     long appId,
                                     String appName,
                                     double avgScore,
                                     long playerCount) {
        }
    }
}


