package org.steam5.job;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.quartz.DisallowConcurrentExecution;
import org.quartz.JobExecutionContext;
import org.springframework.stereotype.Component;
import org.steam5.service.SteamAppListFetcher;

@Component
@Slf4j
@DisallowConcurrentExecution
@RequiredArgsConstructor
public class SteamAppListJob extends SteamJob {

    private final SteamAppListFetcher fetcher;

    @Override
    protected void executeJob(final JobExecutionContext context) throws Exception {
        fetcher.ingest();
    }
}
