package org.steam5.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.steam5.domain.Guess;
import org.steam5.domain.GuessStats;
import org.steam5.domain.LeaderboardType;
import org.steam5.domain.User;
import org.steam5.repository.GuessRepository;
import org.steam5.repository.LeaderboardMvRepository;
import org.steam5.repository.UserRepository;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class LeaderboardService {

    private final GuessRepository guessRepository;
    private final UserRepository userRepository;
    private final LeaderboardMvRepository leaderboardMvRepository;

    /**
     * Aggregates a set of guesses (already fetched for a specific day/range) into a
     * leaderboard: one entry per player, sorted by total points descending.
     */
    public List<LeaderEntry> buildLeaderboard(final List<Guess> guesses, final LocalDate asOfDate) {
        final Map<String, List<Guess>> byUser = guesses.stream().collect(Collectors.groupingBy(Guess::getSteamId));
        final Set<String> steamIds = byUser.keySet();
        if (steamIds.isEmpty()) {
            return List.of();
        }

        final Map<String, User> usersById = userRepository.findAllById(steamIds).stream()
                .collect(Collectors.toMap(User::getSteamId, user -> user));

        final Map<String, Integer> streakById = currentStreaks(List.copyOf(steamIds), asOfDate);

        return byUser.entrySet().stream()
                .map(entry -> buildEntry(entry, usersById, streakById))
                .sorted(Comparator.comparingLong(LeaderEntry::totalPoints).reversed()
                        .thenComparing(LeaderEntry::steamId))
                .toList();
    }

    /**
     * Builds a materialized-view-backed leaderboard (all-time, rolling weekly, or season),
     * overlaying each player's current streak from the live guesses table.
     */
    public List<LeaderEntry> buildLeaderboard(final LeaderboardType type, final LocalDate asOfDate) {
        final List<LeaderboardMvRepository.LeaderboardMvRow> rows = switch (type) {
            case ALL_TIME -> leaderboardMvRepository.findAllTime();
            case WEEKLY -> leaderboardMvRepository.findWeekly();
            case SEASON -> leaderboardMvRepository.findSeason();
            default -> throw new IllegalArgumentException("Unsupported leaderboard type: " + type);
        };
        return buildFromMv(rows, asOfDate);
    }

    /**
     * Shared assembly step for the three materialized-view-backed leaderboards: overlays each
     * row's current streak (computed live from {@code findPlayerStreakStats}) onto the
     * pre-aggregated MV columns. Row order (total points descending) comes from the MV query.
     */
    private List<LeaderEntry> buildFromMv(final List<LeaderboardMvRepository.LeaderboardMvRow> rows, final LocalDate asOfDate) {
        if (rows.isEmpty()) {
            return List.of();
        }

        final List<String> steamIds = rows.stream().map(LeaderboardMvRepository.LeaderboardMvRow::getSteamId).toList();
        final Map<String, Integer> streakById = currentStreaks(steamIds, asOfDate);

        return rows.stream()
                .map(row -> {
                    final int streak = streakById.getOrDefault(row.getSteamId(), 0);
                    final String personaName = row.getPersonaName() != null && !row.getPersonaName().isBlank()
                            ? row.getPersonaName() : row.getSteamId();
                    return new LeaderEntry(
                            row.getSteamId(),
                            personaName,
                            row.getTotalPoints() != null ? row.getTotalPoints() : 0L,
                            row.getRounds() != null ? row.getRounds() : 0L,
                            row.getHits() != null ? row.getHits() : 0L,
                            row.getFlops() != null ? row.getFlops() : 0L,
                            row.getTooHigh() != null ? row.getTooHigh() : 0L,
                            row.getTooLow() != null ? row.getTooLow() : 0L,
                            row.getAvgPoints() != null ? row.getAvgPoints() : 0.0,
                            streak,
                            blankToNull(row.getAvatarFull()),
                            blankToNull(row.getProfileUrl())
                    );
                })
                .toList();
    }

    private static String blankToNull(final String value) {
        return value != null && !value.isBlank() ? value : null;
    }

    /**
     * Loads the active streak for each player on the board. Players without an active run
     * are absent from the returned map, so callers should default to 0.
     */
    private Map<String, Integer> currentStreaks(final List<String> steamIds, final LocalDate asOfDate) {
        return guessRepository.findPlayerStreakStats(steamIds, asOfDate).stream()
                .collect(Collectors.toMap(GuessRepository.PlayerStreakRow::getSteamId,
                        GuessRepository.PlayerStreakRow::getCurrentStreak));
    }

    /**
     * Builds a leaderboard entry from a user's guesses and activity dates.
     *
     */
    private LeaderEntry buildEntry(final Map.Entry<String, List<Guess>> entry,
                                    final Map<String, User> usersById,
                                    final Map<String, Integer> streakById) {
        final String steamId = entry.getKey();
        final GuessStats stats = GuessStats.from(entry.getValue());
        final User user = usersById.get(steamId);
        final int streak = streakById.getOrDefault(steamId, 0);
        return getLeaderEntry(steamId, stats.totalPoints(), stats.rounds(), stats.hits(),
                stats.flops(), stats.tooHigh(), stats.tooLow(), stats.avgPoints(), streak, user);
    }

    /**
     * Builds a leaderboard entry with resolved user profile details and statistics.
     *
     * @param steamId the user's Steam ID, used as the persona name when no name is available
     * @param user the user's profile data, if available
     */
    private LeaderEntry getLeaderEntry(final String steamId, final long totalPoints, final long rounds, final long hits, final long flops, final long tooHigh, final long tooLow, final double avgPoints, final int streak, final User user) {
        final String personaName = user != null ? user.displayName() : steamId;
        final String avatar = user != null ? blankToNull(user.getAvatarFull()) : null;
        final String profileUrl = user != null ? blankToNull(user.getProfileUrl()) : null;
        return new LeaderEntry(steamId, personaName, totalPoints, rounds, hits, flops, tooHigh, tooLow, avgPoints, streak, avatar, profileUrl);
    }

    public record LeaderEntry(String steamId,
                              String personaName,
                              long totalPoints, long rounds,
                              long hits, long flops, long tooHigh, long tooLow,
                              double avgPoints,
                              int streak,
                              String avatar,
                              String profileUrl) {
    }
}
