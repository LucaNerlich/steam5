package org.steam5.job;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.quartz.DisallowConcurrentExecution;
import org.quartz.JobExecutionContext;
import org.springframework.stereotype.Component;
import org.steam5.service.SeasonService;

import java.util.List;

@Component
@Slf4j
@DisallowConcurrentExecution
@RequiredArgsConstructor
public class SeasonBackfillJob extends SteamJob {

    private final SeasonService seasonService;

    @Override
    protected void executeJob(JobExecutionContext context) {
        final List<?> created = seasonService.backfillHistoricalSeasons();
        if (created.isEmpty()) {
            log.info("SeasonBackfillJob found no missing seasons.");
        } else {
            log.info("SeasonBackfillJob created {} season(s).", created.size());
        }
    }
}
