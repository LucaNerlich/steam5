package org.steam5.job;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.quartz.DisallowConcurrentExecution;
import org.quartz.JobExecutionContext;
import org.springframework.stereotype.Component;
import org.steam5.service.DomainCacheEvictor;
import org.steam5.service.PlayerSpotlightService;

@Component
@Slf4j
@DisallowConcurrentExecution
@RequiredArgsConstructor
public class PlayerSpotlightJob extends SteamJob {

    private final PlayerSpotlightService playerSpotlightService;
    private final DomainCacheEvictor cacheEvictor;

    @Override
    protected void executeJob(JobExecutionContext context) {
        playerSpotlightService.computeAndPersistForToday();
        cacheEvictor.evictPlayerSpotlights();
    }
}
