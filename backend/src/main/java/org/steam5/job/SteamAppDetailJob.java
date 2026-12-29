package org.steam5.job;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.quartz.DisallowConcurrentExecution;
import org.quartz.JobExecutionContext;
import org.springframework.stereotype.Component;
import org.steam5.service.SteamAppDetailsFetcher;

@Component
@Slf4j
@DisallowConcurrentExecution
@RequiredArgsConstructor
public class SteamAppDetailJob extends SteamJob {

    private final SteamAppDetailsFetcher fetcher;

    @Override
    protected void executeJob(final JobExecutionContext context) throws Exception {
        fetcher.ingest();
    }
}
