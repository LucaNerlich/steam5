package org.steam5.config;

import org.junit.jupiter.api.Test;
import org.quartz.CronTrigger;
import org.quartz.JobDetail;
import org.quartz.SimpleTrigger;
import org.quartz.Trigger;
import org.springframework.core.env.Environment;
import org.steam5.domain.LeaderboardType;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.TimeZone;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class QuartzConfigTest {

    private static Map<String, JobDetail> jobsByName() {
        return QuartzConfig.jobs().stream()
                .map(QuartzConfig::buildJob)
                .collect(Collectors.toMap(j -> j.getKey().getName(), Function.identity()));
    }

    private static Trigger triggerByName(String name) {
        final Map<String, JobDetail> jobs = jobsByName();
        final QuartzConfig.TriggerSpec spec = QuartzConfig.triggerSpecs().stream()
                .filter(t -> t.name().equals(name))
                .findFirst()
                .orElseThrow();
        final JobDetail job = jobs.get(spec.jobName());
        assertNotNull(job, "trigger " + name + " references missing job " + spec.jobName());
        return QuartzConfig.buildTrigger(spec, job);
    }

    @Test
    void scheduleTableDefinesEveryDurableJobDetail() {
        final Map<String, JobDetail> jobs = jobsByName();
        assertEquals(16, jobs.size());
        assertTrue(jobs.values().stream().allMatch(JobDetail::isDurable));
        assertEquals(LeaderboardType.PERFECT_DAYS.name(),
                jobs.get("LeaderboardRefreshJob_PerfectDays").getJobDataMap().getString("type"));
        assertTrue(QuartzConfig.triggerSpecs().stream().allMatch(t -> jobs.containsKey(t.jobName())));
        assertEquals(21, QuartzConfig.triggerSpecs().size());
    }

    @Test
    void triggerLeaderboardRefreshHardestGamesNightly_targetsTheHardestGamesJob() {
        Trigger trigger = triggerByName("LeaderboardRefreshJob_HardestGames_Nightly_Trigger");

        assertEquals("LeaderboardRefreshJob_HardestGames_Nightly_Trigger", trigger.getKey().getName());
        assertEquals("LeaderboardRefreshJob_HardestGames", trigger.getJobKey().getName());
    }

    @Test
    void triggerLeaderboardRefreshHardestGamesNightly_isADailyCronScheduleAtZeroFortyEightUtc() {
        CronTrigger cronTrigger = assertInstanceOf(CronTrigger.class,
                triggerByName("LeaderboardRefreshJob_HardestGames_Nightly_Trigger"));
        assertEquals("0 48 0 * * ?", cronTrigger.getCronExpression());
        assertEquals(TimeZone.getTimeZone("UTC"), cronTrigger.getTimeZone());
    }

    @Test
    void triggerLeaderboardRefreshHardestGamesIntraday_targetsTheHardestGamesJob() {
        Trigger trigger = triggerByName("LeaderboardRefreshJob_HardestGames_Intraday_Trigger");

        assertEquals("LeaderboardRefreshJob_HardestGames_Intraday_Trigger", trigger.getKey().getName());
        assertEquals("LeaderboardRefreshJob_HardestGames", trigger.getJobKey().getName());
    }

    @Test
    void triggerLeaderboardRefreshHardestGamesIntraday_isASimpleTriggerAtTenMinuteIntervalForever() {
        Instant before = Instant.now();
        Trigger trigger = triggerByName("LeaderboardRefreshJob_HardestGames_Intraday_Trigger");

        SimpleTrigger simpleTrigger = assertInstanceOf(SimpleTrigger.class, trigger);
        assertEquals(SimpleTrigger.REPEAT_INDEFINITELY, simpleTrigger.getRepeatCount());
        assertEquals(10L * 60L * 1000L, simpleTrigger.getRepeatInterval());

        long startDelay = Duration.between(before, trigger.getStartTime().toInstant()).toMillis();
        assertTrue(startDelay >= 50_000 && startDelay <= 90_000,
                "Expected start delay ~60s but was " + startDelay + "ms");
    }

    @Test
    void allLeaderboardTypesKeepTheirNightlyCronAndIntradayShape() {
        assertNightly("AllTime", "0 40 0 * * ?");
        assertNightly("Weekly", "0 44 0 * * ?");
        assertNightly("Season", "0 46 0 * * ?");
        assertNightly("HardestGames", "0 48 0 * * ?");
        assertNightly("PerfectDays", "0 50 0 * * ?");

        assertIntraday("AllTime");
        assertIntraday("Weekly");
        assertIntraday("Season");
        assertIntraday("HardestGames");
        assertIntraday("PerfectDays");
    }

    @Test
    void triggerDefaultsAreCheckedOnlyWhenPropertyIsMissing() {
        final Environment environment = mock(Environment.class);
        final QuartzConfig.TriggerSpec defaultOn = triggerSpec("SteamAppListJob_Trigger");
        final QuartzConfig.TriggerSpec defaultOff = triggerSpec("PlayerSpotlightJob_Trigger");
        final QuartzConfig.TriggerSpec backfill = triggerSpec("YearRewindJob_Backfill_Trigger");

        assertTrue(QuartzConfig.isEnabled(environment, defaultOn));
        assertFalse(QuartzConfig.isEnabled(environment, defaultOff));
        assertFalse(QuartzConfig.isEnabled(environment, backfill));

        when(environment.getProperty("jobs.steam-app-list.enabled")).thenReturn("false");
        when(environment.getProperty("jobs.player-spotlight.enabled")).thenReturn("true");
        when(environment.getProperty("jobs.year-rewind.backfill-on-startup")).thenReturn("true");
        assertFalse(QuartzConfig.isEnabled(environment, defaultOn));
        assertTrue(QuartzConfig.isEnabled(environment, defaultOff));
        assertTrue(QuartzConfig.isEnabled(environment, backfill));
    }

    private static QuartzConfig.TriggerSpec triggerSpec(String name) {
        return QuartzConfig.triggerSpecs().stream()
                .filter(t -> t.name().equals(name))
                .findFirst()
                .orElseThrow();
    }

    private static void assertNightly(String suffix, String cron) {
        final Trigger trigger = triggerByName("LeaderboardRefreshJob_" + suffix + "_Nightly_Trigger");
        assertEquals("LeaderboardRefreshJob_" + suffix, trigger.getJobKey().getName());
        final CronTrigger cronTrigger = assertInstanceOf(CronTrigger.class, trigger);
        assertEquals(cron, cronTrigger.getCronExpression());
        assertEquals(TimeZone.getTimeZone("UTC"), cronTrigger.getTimeZone());
    }

    private static void assertIntraday(String suffix) {
        final Instant before = Instant.now();
        final Trigger trigger = triggerByName("LeaderboardRefreshJob_" + suffix + "_Intraday_Trigger");
        assertEquals("LeaderboardRefreshJob_" + suffix, trigger.getJobKey().getName());
        final SimpleTrigger simpleTrigger = assertInstanceOf(SimpleTrigger.class, trigger);
        assertEquals(SimpleTrigger.REPEAT_INDEFINITELY, simpleTrigger.getRepeatCount());
        assertEquals(10L * 60L * 1000L, simpleTrigger.getRepeatInterval());
        final long startDelay = Duration.between(before, trigger.getStartTime().toInstant()).toMillis();
        assertTrue(startDelay >= 50_000 && startDelay <= 90_000);
    }
}
