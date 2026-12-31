package org.steam5.web;

import org.springframework.http.ResponseEntity;
import org.steam5.domain.LeaderboardType;
import org.steam5.repository.LeaderboardRefreshStateRepository;

final class RefreshedAtHeader {

    private RefreshedAtHeader() {
    }

    static void apply(final ResponseEntity.BodyBuilder builder,
                      final LeaderboardRefreshStateRepository repository,
                      final LeaderboardType type) {
        repository.findById(type)
                .ifPresent(state -> builder.header("X-Leaderboard-Refreshed-At", state.getRefreshedAt().toString()));
    }
}
