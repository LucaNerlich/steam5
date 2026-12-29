package org.steam5.job;

import lombok.extern.slf4j.Slf4j;
import org.quartz.Job;
import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;

@Slf4j
public abstract class SteamJob implements Job {

    @Override
    public void execute(JobExecutionContext context) throws JobExecutionException {
        try {
            executeJob(context);
        } catch (JobExecutionException e) {
            throw e;
        } catch (Exception e) {
            log.error("{} failed", getClass().getSimpleName(), e);
            throw new JobExecutionException(e, false);
        }
    }

    protected abstract void executeJob(JobExecutionContext context) throws Exception;
}
