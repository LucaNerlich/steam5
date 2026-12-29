package org.steam5.job;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.quartz.DisallowConcurrentExecution;
import org.quartz.JobExecutionContext;
import org.springframework.stereotype.Component;
import org.steam5.service.YearRewindService;

/**
 * Materializes frozen "Your Year in Steam5" snapshots for eligible players.
 * Idempotent: existing (steamId, year) rows are never recomputed.
 */
@Component
@Slf4j
@DisallowConcurrentExecution
@RequiredArgsConstructor
public class YearRewindJob extends SteamJob {

    private final YearRewindService yearRewindService;

    @Override
    protected void executeJob(final JobExecutionContext context) {
        final YearRewindService.MaterializeResult result = yearRewindService.materializeFrozenWindows();
        log.info("YearRewindJob finished: created={}, skipped={}", result.created(), result.skipped());
    }
}
