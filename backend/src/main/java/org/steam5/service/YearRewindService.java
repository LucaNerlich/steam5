package org.steam5.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.steam5.domain.GameDate;
import org.steam5.domain.SeasonAwardResult;
import org.steam5.domain.SteamAppIndex;
import org.steam5.domain.User;
import org.steam5.domain.YearRewindSnapshot;
import org.steam5.domain.YearRewindWindow;
import org.steam5.repository.CommentRepository;
import org.steam5.repository.GuessRepository;
import org.steam5.repository.PlayerSpotlightRepository;
import org.steam5.repository.SteamAppIndexRepository;
import org.steam5.repository.UserRepository;
import org.steam5.repository.YearRewindSnapshotRepository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Public rewind reads are snapshot-only. Computation runs exclusively through
 * {@link #materializeFrozenWindows()} / {@link #materializeYear(int)} (Quartz job).
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class YearRewindService {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};
    private static final int COMMENT_BODY_MAX_CHARS = 180;
    /** Day total at or below this counts as a flop day in the year rewind. */
    private static final int FLOP_DAY_MAX_POINTS = 6;

    private final UserRepository userRepository;
    private final GuessRepository guessRepository;
    private final SteamAppIndexRepository appIndexRepository;
    private final SeasonService seasonService;
    private final PlayerSpotlightRepository playerSpotlightRepository;
    private final CommentRepository commentRepository;
    private final YearRewindSnapshotRepository snapshotRepository;
    private final ObjectMapper objectMapper;

    @Transactional(readOnly = true)
    public Optional<Map<String, Object>> listYears(final String steamId) {
        final User user = userRepository.findById(steamId).orElse(null);
        if (user == null) {
            return Optional.empty();
        }
        final LocalDate today = GameDate.todayUtc();
        final List<YearRewindWindow> windows = YearRewindWindow.frozenWindows(today);
        final Set<Integer> yearLabels = windows.stream().map(YearRewindWindow::year).collect(Collectors.toSet());
        final Map<Integer, YearRewindSnapshot> byYear = snapshotRepository.findBySteamIdAndYearIn(steamId, yearLabels)
                .stream()
                .collect(Collectors.toMap(YearRewindSnapshot::getYear, s -> s, (a, b) -> a));

        final List<Map<String, Object>> years = new ArrayList<>();
        for (final YearRewindWindow window : windows) {
            final YearRewindSnapshot snap = byYear.get(window.year());
            years.add(yearSummary(steamId, window, snap));
        }
        final Map<String, Object> out = new LinkedHashMap<>();
        out.put("steamId", steamId);
        out.put("personaName", displayName(user));
        out.put("productName", "Your Year in Steam5");
        out.put("minRounds", YearRewindWindow.MIN_ROUNDS);
        out.put("years", years);
        return Optional.of(out);
    }

    /**
     * Serves a stored snapshot only. Never computes on request.
     */
    @Transactional(readOnly = true)
    public Optional<Map<String, Object>> getYear(final String steamId, final int year) {
        final User user = userRepository.findById(steamId).orElse(null);
        if (user == null) {
            return Optional.empty();
        }
        if (year < YearRewindWindow.MIN_YEAR) {
            return Optional.of(unavailable(user, year, "year_too_early"));
        }

        final YearRewindWindow window;
        try {
            window = YearRewindWindow.of(year);
        } catch (IllegalArgumentException ex) {
            return Optional.of(unavailable(user, year, "year_invalid"));
        }

        final LocalDate today = GameDate.todayUtc();
        if (!window.isFrozen(today)) {
            return Optional.of(unavailable(user, year, "year_not_frozen"));
        }

        final Optional<YearRewindSnapshot> snap = snapshotRepository.findBySteamIdAndYear(steamId, year);
        if (snap.isEmpty()) {
            // Frozen window, but the job has not stored a snapshot (ineligible or still pending).
            final Map<String, Object> pending = basePayload(user, window);
            pending.put("available", true);
            pending.put("reason", "not_ready");
            pending.put("range", canonicalRange(window));
            pending.put("eligibility", Map.of(
                    "rounds", 0,
                    "minRounds", YearRewindWindow.MIN_ROUNDS,
                    "eligible", false
            ));
            pending.put("awards", List.of());
            pending.put("spotlights", List.of());
            return Optional.of(pending);
        }

        try {
            final Map<String, Object> payload = objectMapper.readValue(snap.get().getPayload(), MAP_TYPE);
            normalizeSnapshotLists(payload);
            normalizeWindowRange(payload, window);
            // Keep share path current even if steamId casing/path conventions change later.
            payload.put("share", Map.of(
                    "path", "/profile/" + steamId + "/rewind/" + year,
                    "ogVariant", "rewind"
            ));
            return Optional.of(payload);
        } catch (RuntimeException ex) {
            log.error("Failed to deserialize year rewind snapshot for {} / {}", steamId, year, ex);
            return Optional.of(unavailable(user, year, "not_ready"));
        }
    }

    /**
     * Always expose the locked Dec1→Dec1 half-open window for the year label,
     * even if an older snapshot stored a calendar-year range by mistake.
     * Preserves firstPlayed / lastPlayed / partial from the stored payload.
     */
    @SuppressWarnings("unchecked")
    static void normalizeWindowRange(final Map<String, Object> payload, final YearRewindWindow window) {
        final Object rangeObj = payload.get("range");
        final Map<String, Object> range = rangeObj instanceof Map<?, ?> raw
                ? (Map<String, Object>) raw
                : new LinkedHashMap<>();
        range.put("start", window.startInclusive().toString());
        range.put("endExclusive", window.endExclusive().toString());
        range.put("lastInclusive", window.lastInclusiveDay().toString());
        payload.put("range", range);
    }

    /**
     * Counts always follow their lists so stale snapshots (count without list) cannot
     * disagree in the UI. Missing lists become empty — rematerialize to refill.
     */
    @SuppressWarnings("unchecked")
    static void normalizeSnapshotLists(final Map<String, Object> payload) {
        final Object statsObj = payload.get("stats");
        if (statsObj instanceof Map<?, ?> statsRaw) {
            final Map<String, Object> stats = (Map<String, Object>) statsRaw;
            final List<?> perfect = coerceList(stats.get("perfectDayList"));
            final List<?> flops = coerceList(stats.get("flopDayList"));
            stats.put("perfectDayList", perfect);
            stats.put("flopDayList", flops);
            stats.put("perfectDays", perfect.size());
            stats.put("flopDays", flops.size());
            if (!(stats.get("flopDayMaxPoints") instanceof Number)) {
                stats.put("flopDayMaxPoints", FLOP_DAY_MAX_POINTS);
            }
        }

        final Object momentsObj = payload.get("moments");
        if (momentsObj instanceof Map<?, ?> momentsRaw) {
            final Map<String, Object> moments = (Map<String, Object>) momentsRaw;
            final Object communityObj = moments.get("community");
            if (communityObj instanceof Map<?, ?> communityRaw) {
                final Map<String, Object> community = (Map<String, Object>) communityRaw;
                // Prefer full comment list; fall back to legacy reacted-only field until rematerialize.
                List<?> comments = coerceList(community.get("comments"));
                if (comments.isEmpty()) {
                    comments = coerceList(community.get("topReactedComments"));
                }
                community.put("comments", comments);
                community.put("commentCount", comments.size());
                community.remove("topReactedComments");
            } else {
                final Map<String, Object> community = new LinkedHashMap<>();
                community.put("commentCount", 0);
                community.put("comments", List.of());
                moments.put("community", community);
            }
        }
    }

    private static List<?> coerceList(final Object value) {
        return value instanceof List<?> list ? list : List.of();
    }

    /**
     * Idempotent: materializes missing snapshots for every currently frozen year window.
     * Used by the yearly Quartz job and the one-shot startup backfill.
     */
    @Transactional
    public MaterializeResult materializeFrozenWindows() {
        final LocalDate today = GameDate.todayUtc();
        int created = 0;
        int skipped = 0;
        for (final YearRewindWindow window : YearRewindWindow.frozenWindows(today)) {
            final MaterializeResult part = materializeYear(window.year());
            created += part.created();
            skipped += part.skipped();
        }
        return new MaterializeResult(created, skipped);
    }

    /**
     * Computes and stores snapshots for eligible players in {@code year} who do not
     * already have a row. Existing snapshots are never overwritten.
     */
    @Transactional
    public MaterializeResult materializeYear(final int year) {
        final YearRewindWindow window = YearRewindWindow.of(year);
        final LocalDate today = GameDate.todayUtc();
        if (!window.isFrozen(today)) {
            log.info("Skipping year rewind materialize for {}: window not frozen yet", year);
            return new MaterializeResult(0, 0);
        }

        final List<String> eligible = guessRepository.findEligibleSteamIdsInRange(
                window.startInclusive(), window.endExclusive(), YearRewindWindow.MIN_ROUNDS);
        int created = 0;
        int skipped = 0;
        for (final String steamId : eligible) {
            if (snapshotRepository.existsBySteamIdAndYear(steamId, year)) {
                skipped++;
                continue;
            }
            final User user = userRepository.findById(steamId).orElse(null);
            if (user == null) {
                skipped++;
                continue;
            }
            final Map<String, Object> payload = computeEligiblePayload(user, window);
            if (payload == null) {
                skipped++;
                continue;
            }
            final long rounds = ((Number) ((Map<?, ?>) payload.get("eligibility")).get("rounds")).longValue();
            final String json = objectMapper.writeValueAsString(payload);
            final YearRewindSnapshot snap = new YearRewindSnapshot(
                    steamId,
                    year,
                    rounds,
                    json,
                    OffsetDateTime.now()
            );
            snapshotRepository.save(snap);
            created++;
        }
        log.info("Year rewind materialize year={}: created={}, skippedExistingOrMissing={}", year, created, skipped);
        return new MaterializeResult(created, skipped);
    }

    public record MaterializeResult(int created, int skipped) {}

    /**
     * Builds a full eligible payload. Returns null when the user no longer meets the
     * threshold (race with deletes) — caller skips persistence.
     */
    private Map<String, Object> computeEligiblePayload(final User user, final YearRewindWindow window) {
        final String steamId = user.getSteamId();
        final GuessRepository.YearStatsRow stats = guessRepository
                .findYearStatsForUser(steamId, window.startInclusive(), window.endExclusive())
                .stream()
                .findFirst()
                .orElse(null);
        final long rounds = stats != null && stats.getRounds() != null ? stats.getRounds() : 0L;
        if (rounds < YearRewindWindow.MIN_ROUNDS || stats == null) {
            return null;
        }

        final List<Map<String, Object>> perfectDayRows = toDayScoreMaps(
                guessRepository.findPerfectDaysForUserInRange(
                        steamId, window.startInclusive(), window.endExclusive()));
        final List<Map<String, Object>> flopDayRows = toDayScoreMaps(
                guessRepository.findFlopDaysForUserInRange(
                        steamId, window.startInclusive(), window.endExclusive(), FLOP_DAY_MAX_POINTS));
        final int longestStreak = guessRepository.findLongestStreakForUserInRange(
                steamId, window.startInclusive(), window.endExclusive());
        final Map<String, Object> signatureApp = buildSignatureApp(steamId, window);

        final long hits = stats.getHits() != null ? stats.getHits() : 0L;
        final long tooHigh = stats.getTooHigh() != null ? stats.getTooHigh() : 0L;
        final long tooLow = stats.getTooLow() != null ? stats.getTooLow() : 0L;
        final double avgPoints = stats.getAvgPoints() != null ? stats.getAvgPoints() : 0.0;
        final long activeDays = stats.getActiveDays() != null ? stats.getActiveDays() : 0L;
        final long totalPoints = stats.getTotalPoints() != null ? stats.getTotalPoints() : 0L;

        final Map<String, Object> out = basePayload(user, window);
        out.put("available", true);
        out.put("eligibility", Map.of(
                "rounds", rounds,
                "minRounds", YearRewindWindow.MIN_ROUNDS,
                "eligible", true
        ));

        final Map<String, Object> range = canonicalRange(window);
        range.put("firstPlayed", stats.getFirstPlayed() != null ? stats.getFirstPlayed().toString() : null);
        range.put("lastPlayed", stats.getLastPlayed() != null ? stats.getLastPlayed().toString() : null);
        range.put("partial", isPartialCoverage(window, stats.getFirstPlayed(), stats.getLastPlayed()));
        out.put("range", range);

        final Map<String, Object> statsOut = new LinkedHashMap<>();
        statsOut.put("totalPoints", totalPoints);
        statsOut.put("rounds", rounds);
        statsOut.put("activeDays", activeDays);
        statsOut.put("hits", hits);
        statsOut.put("tooHigh", tooHigh);
        statsOut.put("tooLow", tooLow);
        statsOut.put("avgPoints", avgPoints);
        statsOut.put("perfectDays", perfectDayRows.size());
        statsOut.put("perfectDayList", perfectDayRows);
        statsOut.put("flopDays", flopDayRows.size());
        statsOut.put("flopDayList", flopDayRows);
        statsOut.put("flopDayMaxPoints", FLOP_DAY_MAX_POINTS);
        statsOut.put("longestStreak", longestStreak);
        out.put("stats", statsOut);

        final Map<String, Object> community = buildCommunityMoments(steamId, window);

        final Map<String, Object> moments = new LinkedHashMap<>();
        moments.put("bias", biasLabel(tooHigh, tooLow));
        moments.put("hitRate", rounds > 0 ? (double) hits / (double) rounds : 0.0);
        moments.put("signatureApp", signatureApp);
        moments.put("community", community);
        out.put("moments", moments);

        out.put("awards", awardsOverlapping(steamId, window));
        out.put("spotlights", spotlightsInWindow(steamId, window));
        return out;
    }

    private Map<String, Object> buildCommunityMoments(final String steamId, final YearRewindWindow window) {
        final List<Map<String, Object>> comments = commentRepository
                .findCommentsForAuthorInRange(steamId, window.startInclusive(), window.endExclusive())
                .stream()
                .map(row -> {
                    final Map<String, Object> item = new LinkedHashMap<>();
                    item.put("commentId", row.getCommentId());
                    item.put("gameDate", row.getGameDate() != null ? row.getGameDate().toString() : null);
                    item.put("body", truncateCommentBody(row.getBody()));
                    item.put("reactionCount", row.getReactionCount() != null ? row.getReactionCount() : 0L);
                    return item;
                })
                .toList();
        final Map<String, Object> community = new LinkedHashMap<>();
        community.put("commentCount", comments.size());
        community.put("comments", comments);
        return community;
    }

    private static String truncateCommentBody(final String body) {
        if (body == null) {
            return "";
        }
        final String trimmed = body.trim().replaceAll("\\s+", " ");
        if (trimmed.length() <= COMMENT_BODY_MAX_CHARS) {
            return trimmed;
        }
        return trimmed.substring(0, COMMENT_BODY_MAX_CHARS - 1).trim() + "…";
    }

    private Map<String, Object> unavailable(final User user, final int year, final String reason) {
        final Map<String, Object> out = new LinkedHashMap<>();
        out.put("steamId", user.getSteamId());
        out.put("personaName", displayName(user));
        out.put("avatar", avatar(user));
        out.put("avatarBlurdata", avatarBlurdata(user));
        out.put("productName", "Your Year in Steam5");
        out.put("year", year);
        out.put("available", false);
        out.put("reason", reason);
        out.put("eligibility", Map.of(
                "rounds", 0,
                "minRounds", YearRewindWindow.MIN_ROUNDS,
                "eligible", false
        ));
        out.put("share", Map.of(
                "path", "/profile/" + user.getSteamId() + "/rewind/" + year,
                "ogVariant", "rewind"
        ));
        return out;
    }

    private Map<String, Object> basePayload(final User user, final YearRewindWindow window) {
        final Map<String, Object> out = new LinkedHashMap<>();
        out.put("steamId", user.getSteamId());
        out.put("personaName", displayName(user));
        out.put("avatar", avatar(user));
        out.put("avatarBlurdata", avatarBlurdata(user));
        out.put("productName", "Your Year in Steam5");
        out.put("year", window.year());
        out.put("share", Map.of(
                "path", "/profile/" + user.getSteamId() + "/rewind/" + window.year(),
                "ogVariant", "rewind"
        ));
        return out;
    }

    private static Map<String, Object> canonicalRange(final YearRewindWindow window) {
        final Map<String, Object> range = new LinkedHashMap<>();
        range.put("start", window.startInclusive().toString());
        range.put("endExclusive", window.endExclusive().toString());
        range.put("lastInclusive", window.lastInclusiveDay().toString());
        return range;
    }

    private Map<String, Object> yearSummary(final String steamId,
                                            final YearRewindWindow window,
                                            final YearRewindSnapshot snap) {
        final Map<String, Object> row = new LinkedHashMap<>();
        row.put("year", window.year());
        row.put("start", window.startInclusive().toString());
        row.put("endExclusive", window.endExclusive().toString());
        row.put("rounds", snap != null ? snap.getRounds() : 0L);
        row.put("eligible", snap != null);
        row.put("path", "/profile/" + steamId + "/rewind/" + window.year());
        return row;
    }

    private static List<Map<String, Object>> toDayScoreMaps(final List<GuessRepository.DayScoreRow> rows) {
        return rows.stream()
                .filter(row -> row.getGameDate() != null)
                .map(row -> {
                    final Map<String, Object> item = new LinkedHashMap<>();
                    item.put("date", row.getGameDate().toString());
                    item.put("points", row.getDayPoints() != null ? row.getDayPoints() : 0L);
                    return item;
                })
                .toList();
    }

    private Map<String, Object> buildSignatureApp(final String steamId, final YearRewindWindow window) {
        final GuessRepository.SignatureAppRow row = guessRepository
                .findSignatureAppForUserInRange(steamId, window.startInclusive(), window.endExclusive())
                .stream()
                .findFirst()
                .orElse(null);
        if (row == null || row.getAppId() == null) {
            return null;
        }
        final String name = appIndexRepository.findById(row.getAppId())
                .map(SteamAppIndex::getName)
                .orElse(String.valueOf(row.getAppId()));
        final Map<String, Object> out = new LinkedHashMap<>();
        out.put("appId", row.getAppId());
        out.put("name", name);
        out.put("rounds", row.getRounds() != null ? row.getRounds() : 0L);
        out.put("avgPoints", row.getAvgPoints() != null ? row.getAvgPoints() : 0.0);
        return out;
    }

    private List<Map<String, Object>> awardsOverlapping(final String steamId, final YearRewindWindow window) {
        final List<SeasonAwardResult> awards = seasonService.listAwardsForPlayer(steamId);
        return awards.stream()
                .filter(a -> a.getSeason() != null
                        && window.overlaps(a.getSeason().getStartDate(), a.getSeason().getEndDate()))
                .map(result -> {
                    final Map<String, Object> row = new LinkedHashMap<>();
                    row.put("seasonId", result.getSeason().getId());
                    row.put("seasonNumber", result.getSeason().getSeasonNumber());
                    row.put("seasonStart", result.getSeason().getStartDate().toString());
                    row.put("seasonEnd", result.getSeason().getEndDate().toString());
                    row.put("category", result.getCategory().name());
                    row.put("categoryLabel", result.getCategory().getLabel());
                    row.put("placementLevel", result.getPlacementLevel());
                    row.put("metricValue", result.getMetricValue());
                    return row;
                })
                .toList();
    }

    private List<Map<String, Object>> spotlightsInWindow(final String steamId, final YearRewindWindow window) {
        return playerSpotlightRepository
                .findBySteamIdAndGameDateGreaterThanEqualAndGameDateLessThanOrderByGameDateDesc(
                        steamId, window.startInclusive(), window.endExclusive())
                .stream()
                .map(s -> {
                    final Map<String, Object> row = new LinkedHashMap<>();
                    row.put("gameDate", s.getGameDate().toString());
                    row.put("insightType", s.getInsightType().name());
                    row.put("headline", s.getHeadline());
                    row.put("detail", s.getDetail());
                    row.put("statLabel", s.getStatLabel());
                    row.put("statValue", s.getStatValue());
                    return row;
                })
                .toList();
    }

    private Map<Long, String> resolveAppNames(final List<Long> appIds) {
        if (appIds.isEmpty()) {
            return Map.of();
        }
        return appIndexRepository.findAllById(appIds).stream()
                .collect(Collectors.toMap(SteamAppIndex::getAppId, SteamAppIndex::getName, (a, b) -> a));
    }

    private static boolean isPartialCoverage(final YearRewindWindow window,
                                             final LocalDate firstPlayed,
                                             final LocalDate lastPlayed) {
        if (firstPlayed == null || lastPlayed == null) {
            return true;
        }
        return firstPlayed.isAfter(window.startInclusive())
                || lastPlayed.isBefore(window.lastInclusiveDay());
    }

    private static String biasLabel(final long tooHigh, final long tooLow) {
        if (tooHigh > tooLow) {
            return "TOO_HIGH";
        }
        if (tooLow > tooHigh) {
            return "TOO_LOW";
        }
        return "BALANCED";
    }

    private static String displayName(final User user) {
        return (user.getPersonaName() != null && !user.getPersonaName().isBlank())
                ? user.getPersonaName()
                : user.getSteamId();
    }

    private static String avatar(final User user) {
        return (user.getAvatarFull() != null && !user.getAvatarFull().isBlank())
                ? user.getAvatarFull()
                : user.getAvatar();
    }

    private static String avatarBlurdata(final User user) {
        return (user.getBlurdataAvatarFull() != null && !user.getBlurdataAvatarFull().isBlank())
                ? user.getBlurdataAvatarFull()
                : user.getBlurdataAvatar();
    }
}
