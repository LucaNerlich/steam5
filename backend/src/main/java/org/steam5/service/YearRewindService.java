package org.steam5.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.steam5.domain.GameDate;
import org.steam5.domain.Guess;
import org.steam5.domain.SeasonAwardResult;
import org.steam5.domain.SteamAppIndex;
import org.steam5.domain.User;
import org.steam5.domain.YearRewindWindow;
import org.steam5.repository.GuessRepository;
import org.steam5.repository.PlayerSpotlightRepository;
import org.steam5.repository.SteamAppIndexRepository;
import org.steam5.repository.UserRepository;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class YearRewindService {

    private final UserRepository userRepository;
    private final GuessRepository guessRepository;
    private final SteamAppIndexRepository appIndexRepository;
    private final SeasonService seasonService;
    private final PlayerSpotlightRepository playerSpotlightRepository;

    @Transactional(readOnly = true)
    public Optional<Map<String, Object>> listYears(final String steamId) {
        final User user = userRepository.findById(steamId).orElse(null);
        if (user == null) {
            return Optional.empty();
        }
        final LocalDate today = GameDate.todayUtc();
        final List<Map<String, Object>> years = new ArrayList<>();
        for (final YearRewindWindow window : YearRewindWindow.frozenWindows(today)) {
            final long rounds = guessRepository.countRoundsForUserInRange(
                    steamId, window.startInclusive(), window.endExclusive());
            years.add(yearSummary(steamId, window, rounds));
        }
        final Map<String, Object> out = new LinkedHashMap<>();
        out.put("steamId", steamId);
        out.put("personaName", displayName(user));
        out.put("productName", "Your Year in Steam5");
        out.put("minRounds", YearRewindWindow.MIN_ROUNDS);
        out.put("years", years);
        return Optional.of(out);
    }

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

        final GuessRepository.YearStatsRow stats = guessRepository
                .findYearStatsForUser(steamId, window.startInclusive(), window.endExclusive())
                .stream()
                .findFirst()
                .orElse(null);

        final long rounds = stats != null && stats.getRounds() != null ? stats.getRounds() : 0L;
        final boolean eligible = rounds >= YearRewindWindow.MIN_ROUNDS;

        final Map<String, Object> out = basePayload(user, window);
        out.put("available", true);
        out.put("eligibility", Map.of(
                "rounds", rounds,
                "minRounds", YearRewindWindow.MIN_ROUNDS,
                "eligible", eligible
        ));

        if (!eligible) {
            out.put("awards", List.of());
            out.put("spotlights", List.of());
            return Optional.of(out);
        }

        final long perfectDays = guessRepository.countPerfectDaysForUserInRange(
                steamId, window.startInclusive(), window.endExclusive());
        final int longestStreak = guessRepository.findLongestStreakForUserInRange(
                steamId, window.startInclusive(), window.endExclusive());

        final Map<String, Object> bestDay = buildBestDay(steamId, window);
        final Map<String, Object> signatureApp = buildSignatureApp(steamId, window);

        final long hits = stats.getHits() != null ? stats.getHits() : 0L;
        final long tooHigh = stats.getTooHigh() != null ? stats.getTooHigh() : 0L;
        final long tooLow = stats.getTooLow() != null ? stats.getTooLow() : 0L;
        final double avgPoints = stats.getAvgPoints() != null ? stats.getAvgPoints() : 0.0;
        final long activeDays = stats.getActiveDays() != null ? stats.getActiveDays() : 0L;
        final long totalPoints = stats.getTotalPoints() != null ? stats.getTotalPoints() : 0L;

        final Map<String, Object> range = new LinkedHashMap<>();
        range.put("start", window.startInclusive().toString());
        range.put("endExclusive", window.endExclusive().toString());
        range.put("lastInclusive", window.lastInclusiveDay().toString());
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
        statsOut.put("perfectDays", perfectDays);
        statsOut.put("longestStreak", longestStreak);
        statsOut.put("bestDay", bestDay);
        out.put("stats", statsOut);

        final Map<String, Object> moments = new LinkedHashMap<>();
        moments.put("bias", biasLabel(tooHigh, tooLow));
        moments.put("hitRate", rounds > 0 ? (double) hits / (double) rounds : 0.0);
        moments.put("signatureApp", signatureApp);
        out.put("moments", moments);

        out.put("awards", awardsOverlapping(steamId, window));
        out.put("spotlights", spotlightsInWindow(steamId, window));
        return Optional.of(out);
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

    private Map<String, Object> yearSummary(final String steamId, final YearRewindWindow window, final long rounds) {
        final Map<String, Object> row = new LinkedHashMap<>();
        row.put("year", window.year());
        row.put("start", window.startInclusive().toString());
        row.put("endExclusive", window.endExclusive().toString());
        row.put("rounds", rounds);
        row.put("eligible", rounds >= YearRewindWindow.MIN_ROUNDS);
        row.put("path", "/profile/" + steamId + "/rewind/" + window.year());
        return row;
    }

    private Map<String, Object> buildBestDay(final String steamId, final YearRewindWindow window) {
        final GuessRepository.BestDayRow best = guessRepository
                .findBestDayForUserInRange(steamId, window.startInclusive(), window.endExclusive())
                .stream()
                .findFirst()
                .orElse(null);
        if (best == null || best.getGameDate() == null) {
            return null;
        }
        final List<Guess> dayGuesses = guessRepository.findAllForDay(steamId, best.getGameDate());
        final List<Long> appIds = dayGuesses.stream()
                .sorted(Comparator.comparingInt(Guess::getRoundIndex))
                .map(Guess::getAppId)
                .filter(Objects::nonNull)
                .toList();
        final Map<Long, String> names = resolveAppNames(appIds);
        final List<String> appNames = appIds.stream()
                .map(id -> names.getOrDefault(id, String.valueOf(id)))
                .toList();
        final Map<String, Object> out = new LinkedHashMap<>();
        out.put("date", best.getGameDate().toString());
        out.put("points", best.getDayPoints() != null ? best.getDayPoints() : 0L);
        out.put("appNames", appNames);
        return out;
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
                .collect(java.util.stream.Collectors.toMap(SteamAppIndex::getAppId, SteamAppIndex::getName, (a, b) -> a));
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
