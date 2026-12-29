package org.steam5.job;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.quartz.DisallowConcurrentExecution;
import org.quartz.JobExecutionContext;
import org.springframework.stereotype.Component;
import org.steam5.domain.GameDate;
import org.steam5.domain.LeaderboardType;
import org.steam5.domain.Season;
import org.steam5.service.DomainCacheEvictor;
import org.steam5.service.LeaderboardRefreshService;
import org.steam5.service.SeasonService;

import java.time.LocalDate;
import java.util.List;

@Component
@Slf4j
@DisallowConcurrentExecution
@RequiredArgsConstructor
public class SeasonFinalizerJob extends SteamJob {

    private final SeasonService seasonService;
    private final LeaderboardRefreshService leaderboardRefreshService;
    private final DomainCacheEvictor cacheEvictor;

    @Override
    protected void executeJob(JobExecutionContext context) {
        final LocalDate todayUtc = GameDate.todayUtc();
        try {
            final Season current = seasonService.ensureSeasonForDate(todayUtc);
            final List<Season> activeSeasons = seasonService.findActiveSeasons();
            for (Season season : activeSeasons) {
                if (season.getEndDate().isBefore(todayUtc)) {
                    seasonService.finalizeSeason(season);
                }
            }
            leaderboardRefreshService.refresh(LeaderboardType.SEASON);
        } finally {
            // Always drop stale static entries, even when a refresh fails.
            cacheEvictor.evictLeaderboardStatic();
        }
    }
}
