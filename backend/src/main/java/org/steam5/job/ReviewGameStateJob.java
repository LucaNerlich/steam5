package org.steam5.job;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.quartz.DisallowConcurrentExecution;
import org.quartz.JobExecutionContext;
import org.springframework.stereotype.Component;
import org.steam5.service.ReviewGameStateService;

@Component
@Slf4j
@DisallowConcurrentExecution
@RequiredArgsConstructor
public class ReviewGameStateJob extends SteamJob {

    private final ReviewGameStateService service;
    private final MeterRegistry meterRegistry;

    @Override
    protected void executeJob(JobExecutionContext context) throws Exception {
        try {
            final var picks = service.generateDailyPicks();
            if (picks == null || picks.isEmpty()) {
                // Recording this as success would silence the Steam5DailyPicksMissing alert.
                log.warn("ReviewGameState generation produced no picks; recording failure outcome");
                recordOutcome("failure");
            } else {
                recordOutcome("success");
            }
        } catch (Exception e) {
            recordOutcome("failure");
            throw e;
        }
    }

    private void recordOutcome(String outcome) {
        Counter.builder("steam5.daily.picks.generated")
                .description("Daily-picks generation runs by outcome")
                .tag("outcome", outcome)
                .register(meterRegistry)
                .increment();
    }
}
