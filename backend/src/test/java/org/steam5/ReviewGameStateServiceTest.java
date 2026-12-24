package org.steam5;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.data.domain.PageRequest;
import org.steam5.config.ReviewGameConfig;
import org.steam5.domain.GameDate;
import org.steam5.domain.ReviewGamePick;
import org.steam5.domain.SteamAppReviews;
import org.steam5.http.SteamApiException;
import org.steam5.job.events.BlurhashEncodeRequested;
import org.steam5.repository.ExcludedAppRepository;
import org.steam5.repository.ReviewGamePickRepository;
import org.steam5.repository.SteamAppReviewsRepository;
import org.steam5.service.DomainCacheEvictor;
import org.steam5.service.ReviewGameStateService;
import org.steam5.service.SteamAppDetailsFetcher;
import org.steam5.service.SteamAppReviewsFetcher;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

public class ReviewGameStateServiceTest {

    private SteamAppReviewsRepository reviewsRepository;
    private SteamAppReviewsFetcher reviewsFetcher;
    private SteamAppDetailsFetcher detailsFetcher;
    private ReviewGamePickRepository pickRepository;
    private ExcludedAppRepository excludedAppRepository;
    private ReviewGameConfig config;
    private DomainCacheEvictor cacheEvictor;
    private ApplicationEventPublisher eventPublisher;
    private PlatformTransactionManager transactionManager;

    private ReviewGameStateService service;
    private io.micrometer.core.instrument.simple.SimpleMeterRegistry registry;

    @BeforeEach
    void setUp() throws Exception {
        reviewsRepository = mock(SteamAppReviewsRepository.class);
        reviewsFetcher = mock(SteamAppReviewsFetcher.class);
        detailsFetcher = mock(SteamAppDetailsFetcher.class);
        pickRepository = mock(ReviewGamePickRepository.class);
        excludedAppRepository = mock(ExcludedAppRepository.class);
        config = new ReviewGameConfig();
        cacheEvictor = mock(DomainCacheEvictor.class);
        eventPublisher = mock(ApplicationEventPublisher.class);
        transactionManager = mock(PlatformTransactionManager.class);
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());

        registry = new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
        service = new ReviewGameStateService(
                registry,
                reviewsRepository,
                reviewsFetcher,
                detailsFetcher,
                pickRepository,
                excludedAppRepository,
                config,
                cacheEvictor,
                eventPublisher,
                transactionManager
        );

        // Defaults for config
        config.setBucketBoundaries(List.of(100, 1000, 10000, 100000)); // yields 5 buckets
        config.setDoNotRepeatDays(3650);
        config.setMinReviewsFreshDays(0);

        // Lock acquired
        when(pickRepository.tryAcquire(any())).thenReturn(true);

        // No existing picks
        when(pickRepository.findByPickDate(any(LocalDate.class))).thenReturn(List.of());

        // Percentiles
        SteamAppReviewsRepository.ReviewThresholds thresholds = mock(SteamAppReviewsRepository.ReviewThresholds.class);
        when(thresholds.getLowThreshold()).thenReturn(100);
        when(thresholds.getHighThreshold()).thenReturn(10000);
        when(reviewsRepository.findPercentileThresholds(anyDouble(), anyDouble())).thenReturn(thresholds);

        // Candidates per bucket (simple distinct ids)
        when(reviewsRepository.findRandomAppIds(any(LocalDate.class), eq(1), eq(100), any(PageRequest.class)))
                .thenReturn(List.of(1L, 2L, 3L));
        when(reviewsRepository.findRandomAppIds(any(LocalDate.class), eq(101), eq(1000), any(PageRequest.class)))
                .thenReturn(List.of(4L, 5L, 6L));
        when(reviewsRepository.findRandomAppIds(any(LocalDate.class), eq(1001), eq(10000), any(PageRequest.class)))
                .thenReturn(List.of(7L, 8L, 9L));
        when(reviewsRepository.findRandomAppIds(any(LocalDate.class), eq(10001), eq(100000), any(PageRequest.class)))
                .thenReturn(List.of(10L, 11L, 12L));
        when(reviewsRepository.findRandomAppIds(any(LocalDate.class), eq(100001), eq(Integer.MAX_VALUE), any(PageRequest.class)))
                .thenReturn(List.of(13L, 14L, 15L));

        // ANY fallback
        when(reviewsRepository.findRandomAppIds(any(LocalDate.class), eq(1), eq(Integer.MAX_VALUE), any(PageRequest.class)))
                .thenReturn(List.of(1000L, 1001L, 1002L));

        // Details validation succeeds; do not write anything in test
        doReturn(true).when(detailsFetcher).fetchForAppId(anyLong());

        // Save picks returns the same list with ids
        when(pickRepository.saveAll(anyList())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void generateDailyPicks_evictsReviewGameCacheWhenPicksCreated() {
        // Regenerating the day's picks must invalidate the review-game cache so the
        // fresh round is served immediately rather than a previously cached one.
        final List<ReviewGamePick> picks = service.generateDailyPicks();
        assertFalse(picks.isEmpty());
        verify(cacheEvictor).evictReviewGameState();
    }

    @Test
    void enrichmentReRecordsTheAnswerAfterRefreshingStaleReviews() throws Exception {
        config.setMinReviewsFreshDays(1);
        final SteamAppReviews stale = new SteamAppReviews(1L, 100, 0, OffsetDateTime.now().minusDays(10));
        final SteamAppReviews fresh = new SteamAppReviews(1L, 800, 0, OffsetDateTime.now());
        final AtomicBoolean refreshed = new AtomicBoolean(false);
        when(reviewsRepository.findById(anyLong()))
                .thenAnswer(invocation -> Optional.of(refreshed.get() ? fresh : stale));
        when(reviewsFetcher.fetchForAppId(anyLong())).thenAnswer(invocation -> {
            refreshed.set(true);
            return true;
        });

        final List<ReviewGamePick> picks = service.generateDailyPicks();

        // The refreshed app's stored answer must match what /guess now scores (800 -> 101-1000),
        // not the stale snapshot recorded before enrichment.
        assertTrue(picks.stream().anyMatch(p -> Integer.valueOf(800).equals(p.getTotalReviews())
                && "101-1000".equals(p.getActualBucket())));
        verify(pickRepository, atLeastOnce()).save(any(ReviewGamePick.class));
    }

    @Test
    void concurrentCallersDoNotRepeatTheSteamSelection() throws Exception {
        final CountDownLatch validationStarted = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final java.util.Set<String> selectingThreads = java.util.concurrent.ConcurrentHashMap.newKeySet();
        final String callerThread = Thread.currentThread().getName();
        doAnswer(invocation -> {
            selectingThreads.add(Thread.currentThread().getName());
            if (validationStarted.getCount() > 0) {
                validationStarted.countDown();
                release.await(2, TimeUnit.SECONDS);
            }
            return true;
        }).when(detailsFetcher).fetchForAppId(anyLong());

        final ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            final Future<List<ReviewGamePick>> first = executor.submit(service::generateDailyPicks);
            assertTrue(validationStarted.await(2, TimeUnit.SECONDS));
            // The second caller must not start another Steam selection.
            service.generateDailyPicks();
            release.countDown();
            assertFalse(first.get(3, TimeUnit.SECONDS).isEmpty());
            assertFalse(selectingThreads.contains(callerThread));
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void concurrentCallerReceivesTheInFlightGenerationResult() throws Exception {
        final CountDownLatch validationStarted = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        doAnswer(invocation -> {
            if (validationStarted.getCount() > 0) {
                validationStarted.countDown();
                release.await(5, TimeUnit.SECONDS);
            }
            return true;
        }).when(detailsFetcher).fetchForAppId(anyLong());

        final ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            final Future<List<ReviewGamePick>> winner = executor.submit(service::generateDailyPicks);
            assertTrue(validationStarted.await(2, TimeUnit.SECONDS));
            final Future<List<ReviewGamePick>> waiter = executor.submit(service::generateDailyPicks);
            // Let the waiter reach the in-flight join before the leader finishes.
            Thread.sleep(200);
            release.countDown();
            final List<ReviewGamePick> winnerPicks = winner.get(3, TimeUnit.SECONDS);
            final List<ReviewGamePick> waiterPicks = waiter.get(3, TimeUnit.SECONDS);
            assertFalse(winnerPicks.isEmpty());
            assertEquals(winnerPicks, waiterPicks);
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void waiterIsReleasedWhenTheLeaderAbortsWithAnError() throws Exception {
        final CountDownLatch validationStarted = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        doAnswer(invocation -> {
            if (validationStarted.getCount() > 0) {
                validationStarted.countDown();
                release.await(5, TimeUnit.SECONDS);
            }
            throw new AssertionError("leader aborted");
        }).when(detailsFetcher).fetchForAppId(anyLong());

        final ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            final Future<List<ReviewGamePick>> leader = executor.submit(service::generateDailyPicks);
            assertTrue(validationStarted.await(2, TimeUnit.SECONDS));
            final Future<List<ReviewGamePick>> waiter = executor.submit(service::generateDailyPicks);
            Thread.sleep(200);
            release.countDown();
            try {
                leader.get(3, TimeUnit.SECONDS);
                fail("leader should abort with the Error");
            } catch (ExecutionException expected) {
                assertTrue(expected.getCause() instanceof AssertionError);
            }
            try {
                waiter.get(3, TimeUnit.SECONDS);
                fail("waiter must not hang on the leader's Error");
            } catch (ExecutionException expected) {
                assertTrue(expected.getCause() instanceof AssertionError);
            }
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void generateDailyPicks_recordsSuccessWhenAnotherInstanceHoldsTheLock() throws Exception {
        // Every replica fires the 00:01 trigger; all but one lose the advisory lock. The
        // loser must still advance its gauge, or Steam5DailyPicksMissing fires on it daily.
        final ReviewGamePick peer = new ReviewGamePick(1L, GameDate.todayUtc(), 42L, OffsetDateTime.now());
        when(pickRepository.findByPickDate(any(LocalDate.class)))
                .thenReturn(List.of())
                .thenReturn(List.of())
                .thenReturn(List.of(peer));
        when(pickRepository.tryAcquire(anyString())).thenReturn(false);

        assertEquals(List.of(peer), service.generateDailyPicks());

        final java.lang.reflect.Field field = ReviewGameStateService.class.getDeclaredField("lastSuccessEpochSeconds");
        field.setAccessible(true);
        final java.util.concurrent.atomic.AtomicLong epoch =
                (java.util.concurrent.atomic.AtomicLong) field.get(service);
        assertTrue(epoch.get() > 0L, "the losing replica never recorded the peer's picks");
    }

    @Test
    void candidateValidationRunsBeforeThePersistenceLock() throws Exception {
        final java.util.concurrent.atomic.AtomicBoolean validated = new java.util.concurrent.atomic.AtomicBoolean(false);
        doAnswer(invocation -> {
            validated.set(true);
            return true;
        }).when(detailsFetcher).fetchForAppId(anyLong());
        when(pickRepository.tryAcquire(anyString())).thenAnswer(invocation -> {
            assertTrue(validated.get(), "the advisory lock was acquired before Steam validation finished");
            return true;
        });

        service.generateDailyPicks();

        verify(pickRepository).tryAcquire(anyString());
    }

    @Test
    void generateDailyPicks_anchorsToUtcDateNotJvmLocalDate() {
        // The daily round must resolve "today" in UTC so it aligns with the UTC-scheduled
        // Quartz job and the UTC frontend; a JVM-local date would roll over early/late and
        // serve the wrong day. Verify the existence check queries the UTC date.
        service.generateDailyPicks();
        verify(pickRepository, atLeastOnce()).findByPickDate(GameDate.todayUtc());
    }

    @Test
    void generatesFivePicksWithoutDbWritesInDryRunStyle() throws Exception {
        final List<ReviewGamePick> picks = service.generateDailyPicks();
        assertNotNull(picks);
        assertEquals(5, picks.size());
        // Ensure unique appIds
        assertEquals(picks.stream().map(ReviewGamePick::getAppId).distinct().count(), picks.size());

        // Verify details were called for each pick, but we don't assert on db writes beyond saveAll
        for (ReviewGamePick p : picks) {
            verify(detailsFetcher, atLeastOnce()).fetchForAppId(p.getAppId());
        }
        // The blurhash events must fire only after the details refresh has written the
        // screenshot rows they encode; publishing first makes the job scan stale rows.
        final var order = inOrder(detailsFetcher, eventPublisher);
        order.verify(detailsFetcher, atLeast(5)).fetchForAppId(anyLong());
        order.verify(eventPublisher, atLeast(5)).publishEvent(any(BlurhashEncodeRequested.class));
    }

    @Test
    void generateDailyPicks_assignsPlayerVisibleRoundIndexes() {
        // Round numbers must match the order players actually see (post-shuffle
        // order), so statistics round labels can rely on them.
        final List<ReviewGamePick> picks = service.generateDailyPicks();
        assertEquals(5, picks.size());
        final List<Integer> indexes = picks.stream().map(ReviewGamePick::getRoundIndex).toList();
        assertEquals(List.of(1, 2, 3, 4, 5), indexes);
    }

    @Test
    void generateDailyPicks_transientSteamFailure_producesNoPicksNoLockNoExclusions() throws Exception {
        // A Steam API outage during generation must not permanently exclude
        // candidates nor lock the day to zero picks.
        doThrow(new SteamApiException(599, "https://store.steampowered.com/api/appdetails?appids=1&key=abc", "Network error"))
                .when(detailsFetcher).fetchForAppId(anyLong());

        final List<ReviewGamePick> picks = service.generateDailyPicks();

        assertTrue(picks.isEmpty());
        verify(excludedAppRepository, never()).save(any());
        verify(pickRepository, never()).saveAll(anyList());
    }

    @Test
    void generateDailyPicks_edgeBlockFromSteam_producesNoExclusions() throws Exception {
        // A 403 from Steam's edge (or a 401 for a rotated key) says nothing about the app;
        // excluding it writes a permanent row that no code deletes.
        doThrow(new SteamApiException(403, "https://store.steampowered.com/api/appdetails?appids=1&key=abc", "forbidden"))
                .when(detailsFetcher).fetchForAppId(anyLong());

        assertTrue(service.generateDailyPicks().isEmpty());
        verify(excludedAppRepository, never()).save(any());
    }

    @Test
    void generateDailyPicks_goneAppIsStillExcluded() throws Exception {
        doThrow(new SteamApiException(404, "https://store.steampowered.com/api/appdetails?appids=1&key=abc", "not found"))
                .when(detailsFetcher).fetchForAppId(anyLong());

        assertTrue(service.generateDailyPicks().isEmpty());
        verify(excludedAppRepository, atLeastOnce()).save(any());
    }

    @Test
    void readingExistingPicksDoesNotAdvanceTheLastSuccessGauges() {
        // /today and /guess-auth call generateDailyPicks on every request; if a read counted
        // as success the Steam5DailyPicksMissing alert could not fire through an outage.
        when(pickRepository.findByPickDate(GameDate.todayUtc())).thenReturn(List.of(
                new ReviewGamePick(1L, GameDate.todayUtc(), 42L, OffsetDateTime.now())));
        service.registerPicksGauges();

        service.generateDailyPicks();

        assertEquals(0.0, registry.get("steam5.daily.picks.last.success.size").gauge().value());
        assertEquals(0.0, registry.get("steam5.daily.picks.last.success.epoch.seconds").gauge().value());
    }

    @Test
    void registerPicksGaugesSeedsFromTheNewestGeneratedDay() {
        // A restart starts both values at 0 and would trip the missing-picks alert even when
        // today's picks already exist; seed from the newest generated day.
        final OffsetDateTime created = OffsetDateTime.now().minusHours(2);
        final var latest = new ReviewGamePick(1L, GameDate.todayUtc(), 42L, created);
        when(pickRepository.findTopByOrderByCreatedAtDesc()).thenReturn(java.util.Optional.of(latest));
        when(pickRepository.findByPickDate(GameDate.todayUtc())).thenReturn(List.of(latest));

        service.registerPicksGauges();

        assertEquals((double) created.toEpochSecond(),
                registry.get("steam5.daily.picks.last.success.epoch.seconds").gauge().value());
        assertEquals(1.0, registry.get("steam5.daily.picks.last.success.size").gauge().value());
    }

    private ReviewGameStateService stubbedServiceFor(ReviewGameStateService.BUCKET_STRATEGY strategy) {
        return new ReviewGameStateService(
                registry,
                reviewsRepository,
                reviewsFetcher,
                detailsFetcher,
                pickRepository,
                excludedAppRepository,
                config,
                cacheEvictor,
                eventPublisher,
                transactionManager
        ) {
            @Override
            public BUCKET_STRATEGY chooseStrategyForDate(LocalDate date) {
                return strategy;
            }
        };
    }

    @Test
    void strategyRandomProducesMixedBuckets() throws Exception {
        service = stubbedServiceFor(ReviewGameStateService.BUCKET_STRATEGY.RANDOM);
        final List<ReviewGamePick> picks = service.generateDailyPicks();
        assertEquals(5, picks.size());
    }

    @Test
    void strategyEqualCoversAllBuckets() throws Exception {
        service = stubbedServiceFor(ReviewGameStateService.BUCKET_STRATEGY.EQUAL);
        final var plan = service.planBucketSelection(ReviewGameStateService.BUCKET_STRATEGY.EQUAL, 5, 5, LocalDate.now());
        assertEquals(5, plan.size());
        assertEquals(5, plan.stream().distinct().count());
        // trigger logging for this strategy
        final List<ReviewGamePick> picks = service.generateDailyPicks();
        assertEquals(5, picks.size());
    }

    @Test
    void strategyLeanHighSkewsHigh() throws Exception {
        service = stubbedServiceFor(ReviewGameStateService.BUCKET_STRATEGY.LEAN_HIGH);
        final var plan = service.planBucketSelection(ReviewGameStateService.BUCKET_STRATEGY.LEAN_HIGH, 5, 1000, LocalDate.now());
        final long highish = plan.stream().filter(i -> i >= 3).count();
        assertTrue(highish > 500, "expected >50% from top 2 buckets");
        final List<ReviewGamePick> picks = service.generateDailyPicks();
        assertEquals(5, picks.size());
    }

    @Test
    void strategyLeanLowSkewsLow() throws Exception {
        service = stubbedServiceFor(ReviewGameStateService.BUCKET_STRATEGY.LEAN_LOW);
        final var plan = service.planBucketSelection(ReviewGameStateService.BUCKET_STRATEGY.LEAN_LOW, 5, 1000, LocalDate.now());
        final long lowish = plan.stream().filter(i -> i <= 1).count();
        assertTrue(lowish > 500, "expected >50% from bottom 2 buckets");
        final List<ReviewGamePick> picks = service.generateDailyPicks();
        assertEquals(5, picks.size());
    }

    @Test
    void strategyLeanCenterSkewsCenter() throws Exception {
        service = stubbedServiceFor(ReviewGameStateService.BUCKET_STRATEGY.LEAN_CENTER);
        final var plan = service.planBucketSelection(ReviewGameStateService.BUCKET_STRATEGY.LEAN_CENTER, 5, 1000, LocalDate.now());
        final long center = plan.stream().filter(i -> i == 2).count();
        assertTrue(center > 350, "expected noticeable mass at center bucket");
        final List<ReviewGamePick> picks = service.generateDailyPicks();
        assertEquals(5, picks.size());
    }

    @Test
    void strategyHighFocusesTopTwo() throws Exception {
        service = stubbedServiceFor(ReviewGameStateService.BUCKET_STRATEGY.HIGH);
        final var plan = service.planBucketSelection(ReviewGameStateService.BUCKET_STRATEGY.HIGH, 5, 5, LocalDate.now());
        // first two planned slots must be from top two buckets (3 or 4)
        assertTrue(plan.get(0) >= 3 && plan.get(0) <= 4);
        assertTrue(plan.get(1) >= 3 && plan.get(1) <= 4);
        final List<ReviewGamePick> picks = service.generateDailyPicks();
        assertEquals(5, picks.size());
    }

    @Test
    void strategyLowFocusesBottomTwo() throws Exception {
        service = stubbedServiceFor(ReviewGameStateService.BUCKET_STRATEGY.LOW);
        final var plan = service.planBucketSelection(ReviewGameStateService.BUCKET_STRATEGY.LOW, 5, 5, LocalDate.now());
        // first two planned slots must be from bottom two buckets (0 or 1)
        assertTrue(plan.get(0) >= 0 && plan.get(0) <= 1);
        assertTrue(plan.get(1) >= 0 && plan.get(1) <= 1);
        final List<ReviewGamePick> picks = service.generateDailyPicks();
        assertEquals(5, picks.size());
    }

    @Test
    void strategyCenterFocusesMiddle() throws Exception {
        service = stubbedServiceFor(ReviewGameStateService.BUCKET_STRATEGY.CENTER);
        final var plan = service.planBucketSelection(ReviewGameStateService.BUCKET_STRATEGY.CENTER, 5, 5, LocalDate.now());
        // first two planned slots should be the exact center index (2)
        assertEquals(2, plan.get(0));
        assertEquals(2, plan.get(1));
        final List<ReviewGamePick> picks = service.generateDailyPicks();
        assertEquals(5, picks.size());
    }

    @Test
    void strategyVariesAcrossDaysAndUsuallyDiffersDayToDay() {
        // Verify that over a reasonable window of days we observe multiple strategies
        // and that consecutive days most often have different strategies.
        final LocalDate start = LocalDate.of(2024, 1, 1);
        final int window = 256;
        final Set<ReviewGameStateService.BUCKET_STRATEGY> seen = new HashSet<>();
        int changes = 0;
        ReviewGameStateService.BUCKET_STRATEGY prev = null;
        for (int i = 0; i < window; i++) {
            final LocalDate d = start.plusDays(i);
            final var s = service.chooseStrategyForDate(d);
            seen.add(s);
            if (prev != null && s != prev) changes++;
            prev = s;
        }
        // Expect broad coverage of strategies over time
        assertTrue(seen.size() >= 6, "expected at least 6 distinct strategies across the window");
        // With 7 strategies, identical consecutive picks should be ~1/7; assert a healthy change rate
        final double changeRate = changes / (double) (window - 1);
        assertTrue(changeRate >= 0.7, "expected >=70% of consecutive days to differ, got " + changeRate);
    }
}


