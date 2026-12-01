package org.steam5.job;

import lombok.extern.slf4j.Slf4j;
import org.quartz.DisallowConcurrentExecution;
import org.quartz.Job;
import org.quartz.JobBuilder;
import org.quartz.JobDetail;
import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;
import org.steam5.service.YearRewindService;

/**
 * Materializes frozen "Your Year in Steam5" snapshots for eligible players.
 * Idempotent: existing (steamId, year) rows are never recomputed.
 */
@Component
@Slf4j
@DisallowConcurrentExecution
public class YearRewindJob implements Job {

    private final YearRewindService yearRewindService;

    public YearRewindJob(final YearRewindService yearRewindService) {
        this.yearRewindService = yearRewindService;
    }

    @Override
    public void execute(final JobExecutionContext context) throws JobExecutionException {
        try {
            final YearRewindService.MaterializeResult result = yearRewindService.materializeFrozenWindows();
            log.info("YearRewindJob finished: created={}, skipped={}", result.created(), result.skipped());
        } catch (Exception ex) {
            log.error("Year rewind materialization failed", ex);
            throw new JobExecutionException(ex, false);
        }
    }

    @Bean("YearRewindJob")
    public JobDetail jobDetail() {
        return JobBuilder.newJob().ofType(YearRewindJob.class)
                .storeDurably()
                .withIdentity("YearRewindJob")
                .build();
    }
}
