package org.steam5.job;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.quartz.DisallowConcurrentExecution;
import org.quartz.JobDataMap;
import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;
import org.springframework.stereotype.Component;
import org.steam5.domain.LeaderboardType;
import org.steam5.service.DomainCacheEvictor;
import org.steam5.service.LeaderboardRefreshService;

import java.util.concurrent.TimeUnit;

/**
 * Refreshes one leaderboard materialized view per firing, driven by the "type" JobDataMap
 * entry set on each job detail.
 */
@Component
@Slf4j
@DisallowConcurrentExecution
@RequiredArgsConstructor
public class LeaderboardRefreshJob extends SteamJob {

    private final LeaderboardRefreshService refreshService;
    private final DomainCacheEvictor cacheEvictor;

    @Override
    public void execute(JobExecutionContext context) throws JobExecutionException {
        final long start = System.nanoTime();
        final JobDataMap map = context.getMergedJobDataMap();
        final LeaderboardType type = LeaderboardType.valueOf(String.valueOf(map.get("type")));
        Exception caughtException = null;
        try {
            refreshService.refresh(type);
        } catch (Exception e) {
            log.error("LeaderboardRefreshJob[{}] failed", type, e);
            caughtException = e;
        } finally {
            cacheEvictor.evictLeaderboardStatic();
            if (type == LeaderboardType.HARDEST_GAMES) {
                cacheEvictor.evictStatsHourlyKeys("hardest-games-");
            } else if (type == LeaderboardType.PERFECT_DAYS) {
                cacheEvictor.evictStatsHourlyKeys("perfect-days");
            }
            final long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            log.info("LeaderboardRefreshJob[{}] completed in {}ms", type, ms);
            if (caughtException != null) {
                throw new JobExecutionException(caughtException, false);
            }
        }
    }

    @Override
    protected void executeJob(JobExecutionContext context) {
        throw new UnsupportedOperationException();
    }
}
