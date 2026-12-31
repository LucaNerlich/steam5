package org.steam5.config;

import org.quartz.CronScheduleBuilder;
import org.quartz.Job;
import org.quartz.JobBuilder;
import org.quartz.JobDetail;
import org.quartz.JobKey;
import org.quartz.Trigger;
import org.quartz.TriggerBuilder;
import org.springframework.boot.quartz.autoconfigure.SchedulerFactoryBeanCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.steam5.domain.LeaderboardType;
import org.steam5.job.BlurhashAvatarJob;
import org.steam5.job.BlurhashScreenshotsJob;
import org.steam5.job.LeaderboardRefreshJob;
import org.steam5.job.PlayerSpotlightJob;
import org.steam5.job.ReviewGameStateJob;
import org.steam5.job.SeasonBackfillJob;
import org.steam5.job.SeasonFinalizerJob;
import org.steam5.job.SteamAppDetailJob;
import org.steam5.job.SteamAppListJob;
import org.steam5.job.SteamAppReviewsJob;
import org.steam5.job.SteamAppReviewsRefreshJob;
import org.steam5.job.YearRewindJob;

import java.time.Instant;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;

import static org.quartz.SimpleScheduleBuilder.simpleSchedule;

@Configuration
public class QuartzConfig {

    private static final TimeZone UTC = TimeZone.getTimeZone("UTC");

    private sealed interface Schedule permits Cron, Interval, Intraday, Delayed {}
    private record Cron(String expression) implements Schedule {}
    private record Interval(int hours) implements Schedule {}
    private record Intraday() implements Schedule {}
    private record Delayed(int seconds) implements Schedule {}

    record JobSpec(String name, Class<? extends Job> type, String dataValue) {}

    record TriggerSpec(String name, String jobName, String propertyPrefix, String propertyName,
                       boolean defaultValue, Schedule schedule) {
        TriggerSpec(String name, String jobName, String propertyPrefix, boolean defaultValue, Schedule schedule) {
            this(name, jobName, propertyPrefix, "enabled", defaultValue, schedule);
        }
    }

    private static final List<JobSpec> JOBS = List.of(
            new JobSpec("SteamAppDetailJob", SteamAppDetailJob.class, null),
            new JobSpec("SteamAppListJob", SteamAppListJob.class, null),
            new JobSpec("SteamAppReviewsJob", SteamAppReviewsJob.class, null),
            new JobSpec("ReviewGameStateJob", ReviewGameStateJob.class, null),
            new JobSpec("BlurhashScreenshotsJob", BlurhashScreenshotsJob.class, null),
            new JobSpec("BlurhashAvatarJob", BlurhashAvatarJob.class, null),
            new JobSpec("SteamAppReviewsRefreshJob", SteamAppReviewsRefreshJob.class, null),
            new JobSpec("SeasonFinalizerJob", SeasonFinalizerJob.class, null),
            new JobSpec("SeasonBackfillJob", SeasonBackfillJob.class, null),
            new JobSpec("PlayerSpotlightJob", PlayerSpotlightJob.class, null),
            new JobSpec("YearRewindJob", YearRewindJob.class, null),
            leaderboard("AllTime", LeaderboardType.ALL_TIME),
            leaderboard("Weekly", LeaderboardType.WEEKLY),
            leaderboard("Season", LeaderboardType.SEASON),
            leaderboard("HardestGames", LeaderboardType.HARDEST_GAMES),
            leaderboard("PerfectDays", LeaderboardType.PERFECT_DAYS)
    );

    private static final List<TriggerSpec> TRIGGERS = List.of(
            new TriggerSpec("SteamAppDetailJob_Trigger", "SteamAppDetailJob", "jobs.steam-app-details", false, new Interval(48)),
            new TriggerSpec("SteamAppListJob_Trigger", "SteamAppListJob", "jobs.steam-app-list", true, new Interval(24)),
            new TriggerSpec("SteamAppReviewsJob_Trigger", "SteamAppReviewsJob", "jobs.steam-app-reviews", true, new Interval(48)),
            new TriggerSpec("ReviewGameStateJob_Trigger", "ReviewGameStateJob", "jobs.review-game-state", false, new Cron("0 1 0 * * ?")),
            new TriggerSpec("BlurhashScreenshotsJob_Trigger", "BlurhashScreenshotsJob", "jobs.blurhash", false, new Interval(24)),
            new TriggerSpec("SteamAppReviewsRefreshJob_Trigger", "SteamAppReviewsRefreshJob", "jobs.reviews-refresh", true, new Cron("0 0 2 * * ?")),
            new TriggerSpec("SeasonFinalizerJob_Trigger", "SeasonFinalizerJob", "jobs.seasons-finalizer", true, new Cron("0 25 0 * * ?")),
            new TriggerSpec("SeasonBackfillJob_Trigger", "SeasonBackfillJob", "jobs.seasons-backfill", true, new Cron("0 20 0 * * ?")),
            new TriggerSpec("PlayerSpotlightJob_Trigger", "PlayerSpotlightJob", "jobs.player-spotlight", false, new Cron("0 35 0 * * ?")),
            leaderboardNightly("AllTime", "jobs.leaderboard-refresh-all-time", "0 40 0 * * ?"),
            leaderboardIntraday("AllTime", "jobs.leaderboard-refresh-all-time"),
            leaderboardNightly("Weekly", "jobs.leaderboard-refresh-weekly", "0 44 0 * * ?"),
            leaderboardIntraday("Weekly", "jobs.leaderboard-refresh-weekly"),
            leaderboardNightly("Season", "jobs.leaderboard-refresh-season", "0 46 0 * * ?"),
            leaderboardIntraday("Season", "jobs.leaderboard-refresh-season"),
            leaderboardNightly("HardestGames", "jobs.leaderboard-refresh-hardest-games", "0 48 0 * * ?"),
            leaderboardIntraday("HardestGames", "jobs.leaderboard-refresh-hardest-games"),
            leaderboardNightly("PerfectDays", "jobs.leaderboard-refresh-perfect-days", "0 50 0 * * ?"),
            leaderboardIntraday("PerfectDays", "jobs.leaderboard-refresh-perfect-days"),
            new TriggerSpec("YearRewindJob_Yearly_Trigger", "YearRewindJob", "jobs.year-rewind", false, new Cron("0 30 0 1 12 ?")),
            new TriggerSpec("YearRewindJob_Backfill_Trigger", "YearRewindJob", "jobs.year-rewind", "backfill-on-startup", false, new Delayed(120))
    );

    private static JobSpec leaderboard(String suffix, LeaderboardType type) {
        return new JobSpec("LeaderboardRefreshJob_" + suffix, LeaderboardRefreshJob.class, type.name());
    }

    private static TriggerSpec leaderboardNightly(String suffix, String propertyPrefix, String cron) {
        return new TriggerSpec("LeaderboardRefreshJob_" + suffix + "_Nightly_Trigger",
                "LeaderboardRefreshJob_" + suffix, propertyPrefix, false, new Cron(cron));
    }

    private static TriggerSpec leaderboardIntraday(String suffix, String propertyPrefix) {
        return new TriggerSpec("LeaderboardRefreshJob_" + suffix + "_Intraday_Trigger",
                "LeaderboardRefreshJob_" + suffix, propertyPrefix, false, new Intraday());
    }

    @Bean
    public SchedulerFactoryBeanCustomizer steam5QuartzSchedule(final Environment environment) {
        return factory -> {
            final Map<JobKey, JobDetail> details = new HashMap<>();
            for (JobSpec spec : JOBS) {
                final JobDetail detail = buildJob(spec);
                details.put(detail.getKey(), detail);
            }
            final List<Trigger> triggers = TRIGGERS.stream()
                    .filter(spec -> isEnabled(environment, spec))
                    .map(spec -> buildTrigger(spec, details.get(JobKey.jobKey(spec.jobName()))))
                    .toList();
            factory.setJobDetails(details.values().toArray(JobDetail[]::new));
            factory.setTriggers(triggers.toArray(Trigger[]::new));
        };
    }

    static JobDetail buildJob(JobSpec spec) {
        final var builder = JobBuilder.newJob(spec.type())
                .storeDurably()
                .withIdentity(spec.name());
        if (spec.dataValue() != null) {
            builder.usingJobData("type", spec.dataValue());
        }
        return builder.build();
    }

    static Trigger buildTrigger(TriggerSpec spec, JobDetail job) {
        final var builder = TriggerBuilder.newTrigger()
                .forJob(job)
                .withIdentity(spec.name());
        switch (spec.schedule()) {
            case Cron cron -> builder.withSchedule(CronScheduleBuilder.cronSchedule(cron.expression()).inTimeZone(UTC));
            case Interval interval -> builder.startNow()
                    .withSchedule(simpleSchedule().repeatForever().withIntervalInHours(interval.hours()));
            case Intraday ignored -> builder.startAt(Date.from(Instant.now().plusSeconds(60)))
                    .withSchedule(simpleSchedule().repeatForever().withIntervalInMinutes(10));
            case Delayed delayed -> builder.startAt(Date.from(Instant.now().plusSeconds(delayed.seconds())))
                    .withSchedule(simpleSchedule().withRepeatCount(0));
        }
        return builder.build();
    }

    static boolean isEnabled(Environment environment, TriggerSpec spec) {
        final String value = environment.getProperty(spec.propertyPrefix() + "." + spec.propertyName());
        return value == null ? spec.defaultValue() : Boolean.parseBoolean(value);
    }

    static List<JobSpec> jobs() {
        return JOBS;
    }

    static List<TriggerSpec> triggerSpecs() {
        return TRIGGERS;
    }
}
