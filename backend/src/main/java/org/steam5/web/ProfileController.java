package org.steam5.web;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.steam5.domain.GameDate;
import org.steam5.domain.Guess;
import org.steam5.domain.SeasonAwardResult;
import org.steam5.domain.User;
import org.steam5.repository.GuessRepository;
import org.steam5.repository.UserRepository;
import org.steam5.repository.SteamAppIndexRepository;
import org.steam5.service.PlayerSpotlightService;
import org.steam5.service.SeasonService;
import org.steam5.service.YearRewindService;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

@RestController("userProfileController")
@RequiredArgsConstructor
@RequestMapping("/api/profile")
public class ProfileController {

    private final UserRepository userRepository;
    private final GuessRepository guessRepository;
    private final SteamAppIndexRepository appIndexRepository;
    private final SeasonService seasonService;
    private final PlayerSpotlightService playerSpotlightService;
    private final YearRewindService yearRewindService;

    @GetMapping("/{steamId}")
    public ResponseEntity<?> getProfile(@PathVariable("steamId") String steamId) {
        final User user = userRepository.findById(steamId).orElse(null);
        // If user not found in our DB, return 404 as requested
        if (user == null) {
            return ResponseEntity.status(404).body(Map.of("error", "not_found"));
        }

        final LocalDate todayUtc = GameDate.todayUtc();
        // The page renders at most 365 days, so fetch only that window instead of the whole
        // career. All-time stats and streaks use their own aggregate queries below.
        final List<Guess> guesses = guessRepository.findRecentBySteamIdOrderByGameDateDescRoundIndexAsc(
                steamId, todayUtc.minusDays(364), todayUtc);

        // Resolve app names in bulk to avoid N+1 lookups
        final Map<Long, String> appNames = guesses.stream()
                .map(Guess::getAppId)
                .filter(Objects::nonNull)
                .distinct()
                .collect(Collectors.collectingAndThen(Collectors.toList(), ids ->
                        appIndexRepository.findAllById(ids).stream().collect(Collectors.toMap(
                                org.steam5.domain.SteamAppIndex::getAppId,
                                org.steam5.domain.SteamAppIndex::getName
                        ))
                ));

        final GuessRepository.UserStatsRow stats = guessRepository.findAllTimeStatsForUser(steamId)
                .stream()
                .findFirst()
                .orElse(null);

        // Group guesses by day for convenience in the UI
        Map<LocalDate, List<Guess>> byDay = guesses.stream()
                .collect(Collectors.groupingBy(Guess::getGameDate));

        // Streaks must come from the full history: the response below deliberately truncates
        // "days" to the most recent 365, and today's answers are hidden from the payload, so a
        // client-side calculation over the returned rounds would cap the streak and lose today.
        final GuessRepository.PlayerStreakRow streakStats = guessRepository
                .findPlayerStreakStats(List.of(steamId), todayUtc).stream()
                .findFirst()
                .orElse(null);
        final int currentStreak = streakStats != null && streakStats.getCurrentStreak() != null
                ? streakStats.getCurrentStreak() : 0;
        final long longestStreak = streakStats != null && streakStats.getLongestStreak() != null
                ? streakStats.getLongestStreak() : 0L;

        final java.util.Map<String, Object> out = new java.util.LinkedHashMap<>();
        final String personaName = (user.getPersonaName() != null && !user.getPersonaName().isBlank()) ? user.getPersonaName() : user.getSteamId();
        final String avatar = (user.getAvatarFull() != null && !user.getAvatarFull().isBlank()) ? user.getAvatarFull() : user.getAvatar();
        final String avatarBlurdata = (user.getBlurdataAvatarFull() != null && !user.getBlurdataAvatarFull().isBlank()) ? user.getBlurdataAvatarFull() : user.getBlurdataAvatar();

        out.put("steamId", user.getSteamId());
        out.put("personaName", personaName);
        out.put("avatar", avatar);
        out.put("avatarBlurdata", avatarBlurdata);
        out.put("profileUrl", user.getProfileUrl());
        out.put("stats", Map.of(
                "totalPoints", stats != null && stats.getTotalPoints() != null ? stats.getTotalPoints() : 0L,
                "rounds", stats != null && stats.getRounds() != null ? stats.getRounds() : 0L,
                "hits", stats != null && stats.getHits() != null ? stats.getHits() : 0L,
                "tooHigh", stats != null && stats.getTooHigh() != null ? stats.getTooHigh() : 0L,
                "tooLow", stats != null && stats.getTooLow() != null ? stats.getTooLow() : 0L,
                "avgPoints", stats != null && stats.getAvgPoints() != null ? stats.getAvgPoints() : 0.0,
                "perfectDays", guessRepository.countPerfectDaysForUser(steamId)
        ));
        out.put("streaks", Map.of(
                "current", currentStreak,
                "longest", longestStreak
        ));
        out.put("days", byDay.entrySet().stream()
                        .sorted(Map.Entry.<LocalDate, List<Guess>>comparingByKey().reversed())
                        .limit(365)
                        .map(e -> {
                            final boolean hideTodayAnswers = todayUtc.equals(e.getKey());
                            return Map.of(
                                "date", e.getKey().toString(),
                                "rounds", e.getValue().stream().sorted(Comparator.comparingInt(Guess::getRoundIndex)).map(g -> {
                                    final Map<String, Object> round = new LinkedHashMap<>();
                                    round.put("roundIndex", g.getRoundIndex());
                                    round.put("appId", g.getAppId());
                                    round.put("appName", appNames.getOrDefault(g.getAppId(), String.valueOf(g.getAppId())));
                                    round.put("selectedBucket", g.getSelectedBucket());
                                    // Today's actualBucket/points are the live answers; omit them
                                    // so a public CDN cache of this profile cannot leak the day.
                                    if (!hideTodayAnswers) {
                                        round.put("actualBucket", g.getActualBucket());
                                        round.put("points", g.getPoints());
                                    }
                                    return round;
                                }).toList()
                            );
                        })
                        .toList());

        final List<SeasonAwardResult> awards = seasonService.listAwardsForPlayer(steamId);
        out.put("awards", awards.stream()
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
                    row.put("tiebreakRoll", result.getTiebreakRoll());
                    return row;
                })
                .toList());

        final List<PlayerSpotlightService.SpotlightHistoryEntry> spotlights =
                playerSpotlightService.listSpotlightsForPlayer(steamId);
        out.put("spotlights", spotlights.stream()
                .map(s -> {
                    final Map<String, Object> row = new LinkedHashMap<>();
                    row.put("gameDate", s.gameDate().toString());
                    row.put("insightType", s.insightType().name());
                    row.put("headline", s.headline());
                    row.put("detail", s.detail());
                    row.put("statLabel", s.statLabel());
                    row.put("statValue", s.statValue());
                    return row;
                })
                .toList());

        return ResponseEntity.ok()
                .header("Cache-Control", "public, s-maxage=300, max-age=60")
                .body(out);
    }

    @GetMapping("/{steamId}/rewind")
    public ResponseEntity<?> listRewindYears(@PathVariable("steamId") String steamId) {
        return yearRewindService.listYears(steamId)
                .map(body -> ResponseEntity.ok()
                        .header("Cache-Control", "public, s-maxage=3600, max-age=300")
                        .body(body))
                .orElseGet(() -> ResponseEntity.status(404).body(Map.of("error", "not_found")));
    }

    @GetMapping("/{steamId}/rewind/{year}")
    public ResponseEntity<?> getRewindYear(@PathVariable("steamId") String steamId,
                                           @PathVariable("year") int year) {
        return yearRewindService.getYear(steamId, year)
                .map(body -> {
                    final boolean available = Boolean.TRUE.equals(body.get("available"));
                    final String cache = available
                            ? "public, s-maxage=86400, max-age=3600"
                            : "public, s-maxage=300, max-age=60";
                    return ResponseEntity.ok()
                            .header("Cache-Control", cache)
                            .body(body);
                })
                .orElseGet(() -> ResponseEntity.status(404).body(Map.of("error", "not_found")));
    }

}


