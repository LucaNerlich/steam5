package org.steam5.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.steam5.config.ReviewGameConfig;
import org.steam5.domain.GameDate;
import org.steam5.domain.ReviewGamePick;
import org.steam5.domain.SteamAppReviews;
import org.steam5.http.SteamApiException;
import org.steam5.job.blurhash.BlurhashEnqueueListener;
import org.steam5.job.events.BlurhashEncodeRequested;
import org.steam5.repository.ExcludedAppRepository;
import org.steam5.repository.ReviewGamePickRepository;
import org.steam5.repository.SteamAppReviewsRepository;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.function.IntToDoubleFunction;
import java.util.stream.IntStream;

@Service
@Slf4j
@RequiredArgsConstructor
public class ReviewGameStateService {

    public static final int MIN_BUCKET_BOUND = 1;

    /**
     * One in-JVM generator at a time: the DB advisory lock only guards the short persist.
     * Concurrent callers join the in-flight generation so they get its real result instead
     * of polling on a fixed timeout while 1s-spaced Steam calls are still running.
     */
    private static final Object FLIGHT_KEY = new Object();
    private final Cache<Object, InFlight> generationFlight = Caffeine.newBuilder().maximumSize(1).build();

    /** The generation result waiters can join, tagged with the UTC day it produces. */
    private record InFlight(LocalDate day, FutureTask<List<ReviewGamePick>> result) {
    }

    // Owned here, not by the Quartz job: /today and /weekly also generate picks,
    // and the Steam5DailyPicksMissing alert means "picks are available", not "the job ran".
    private final java.util.concurrent.atomic.AtomicLong lastSuccessEpochSeconds = new java.util.concurrent.atomic.AtomicLong(0L);
    private final java.util.concurrent.atomic.AtomicLong lastSuccessSize = new java.util.concurrent.atomic.AtomicLong(0L);

    @jakarta.annotation.PostConstruct
    public void registerPicksGauges() {
        io.micrometer.core.instrument.Gauge.builder("steam5.daily.picks.last.success.epoch.seconds", lastSuccessEpochSeconds, java.util.concurrent.atomic.AtomicLong::doubleValue)
                .description("Unix timestamp of the last successful daily-picks generation")
                .register(meterRegistry);
        io.micrometer.core.instrument.Gauge.builder("steam5.daily.picks.last.success.size", lastSuccessSize, java.util.concurrent.atomic.AtomicLong::doubleValue)
                .description("Number of picks produced by the last successful daily-picks generation")
                .register(meterRegistry);

        // A restart starts both values at 0 and would trip the alert even when today's picks
        // exist; seed from the newest generated day. Every later generation updates them.
        pickRepository.findTopByOrderByCreatedAtDesc().ifPresent(latest -> {
            if (latest.getCreatedAt() != null) {
                lastSuccessEpochSeconds.set(latest.getCreatedAt().toEpochSecond());
                lastSuccessSize.set(pickRepository.findByPickDate(latest.getPickDate()).size());
            }
        });
    }

    /**
     * Advance the "picks are available" gauges from an actual generation — never from a plain
     * read of rows that already existed, or a generation outage would stay green all day.
     */
    private void recordPicksAvailable(List<ReviewGamePick> picks) {
        if (picks.isEmpty()) return;
        final OffsetDateTime created = picks.getFirst().getCreatedAt();
        lastSuccessEpochSeconds.set(created != null
                ? created.toEpochSecond()
                : System.currentTimeMillis() / 1000L);
        lastSuccessSize.set(picks.size());
    }

    public List<ReviewGamePick> generateDailyPicks() {
        final LocalDate today = GameDate.todayUtc();
        final List<ReviewGamePick> existing = pickRepository.findByPickDate(today);
        if (!existing.isEmpty()) {
            return existing;
        }

        // The advisory lock is taken only after Steam selection, so serialize the whole
        // generation in this JVM; concurrent callers join the in-flight generation so they
        // get its actual result instead of polling on a fixed timeout.
        final InFlight candidate = new InFlight(today, new FutureTask<>(() -> generateTodayPicks(today)));
        final InFlight flight = generationFlight.get(FLIGHT_KEY, ignored -> candidate);
        final boolean leader = flight == candidate;
        if (leader) {
            flight.result().run();
        }
        try {
            final List<ReviewGamePick> concurrent = flight.result().get();
            if (!flight.day().equals(today)) {
                // A generation for a previous UTC day is still running; wait for it so
                // generation stays serialized, then retry today instead of returning yesterday's picks.
                return generateDailyPicks();
            }
            if (!leader) {
                recordPicksAvailable(concurrent);
            }
            return concurrent;
        } catch (InterruptedException e) {
            // Poll with the interrupt flag cleared, then restore it so the caller still sees it.
            try {
                return waitForPicks(today);
            } finally {
                Thread.currentThread().interrupt();
            }
        } catch (ExecutionException e) {
            if (!flight.day().equals(today)) {
                // The leader's failure belongs to that day's callers; we just retry our own day.
                return generateDailyPicks();
            }
            final Throwable cause = e.getCause();
            if (cause instanceof RuntimeException runtime) throw runtime;
            if (cause instanceof Error error) throw error;
            throw new IllegalStateException("Pick generation failed", cause);
        } finally {
            if (leader) {
                generationFlight.invalidate(FLIGHT_KEY);
            }
        }
    }

    /** Generates today's picks; only the in-JVM leader runs this. */
    private List<ReviewGamePick> generateTodayPicks(final LocalDate today) {
        final List<ReviewGamePick> recheck = pickRepository.findByPickDate(today);
        if (!recheck.isEmpty()) {
            // Another instance (or an earlier caller) generated the day; its rows are the
            // success signal this instance must also report, or its gauge never advances.
            recordPicksAvailable(recheck);
            return recheck;
        }

        // Exclusion window parameterized
        final int doNotRepeatDays = Math.max(0, config.getDoNotRepeatDays());
        final LocalDate excludeSince = doNotRepeatDays >= 36500 ? LocalDate.of(1970, MIN_BUCKET_BOUND, MIN_BUCKET_BOUND) : today.minusDays(doNotRepeatDays);

        // Candidate selection and Steam validation run without a transaction: a slow
        // details/reviews API must not pin a Hikari connection or hold the day lock.
        final List<ReviewGamePick> picks = selectPicks(today, excludeSince);
        if (picks.isEmpty()) {
            // A full generation pass produced no picks (e.g. Steam API outage). Do
            // NOT record the daily lock row — later requests can retry the day.
            log.warn("Pick generation produced no picks for {}; day remains unlocked for later retry", today);
            return List.of();
        }

        // Shuffle picks to avoid deterministic bucket order per round, then assign
        // the player-visible round index (1..n) AFTER the shuffle so statistics
        // round labels match the order actually served to players.
        Collections.shuffle(picks);
        for (int i = 0; i < picks.size(); i++) {
            final ReviewGamePick pick = picks.get(i);
            pick.setRoundIndex(i + 1);
            final int totalReviews = getTotalReviewCountForApp(pick.getAppId());
            pick.recordAnswer(totalReviews, inferBucket(totalReviews));
        }

        // Short transaction: acquire the advisory lock, re-check for a concurrent
        // winner, then write the picks and the lock row. No HTTP call runs in here.
        final TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        final List<ReviewGamePick> saved = transaction.execute(status -> {
            if (!pickRepository.tryAcquire(today.toString())) {
                return null;
            }
            final List<ReviewGamePick> concurrent = pickRepository.findByPickDate(today);
            if (!concurrent.isEmpty()) {
                return concurrent;
            }
            final List<ReviewGamePick> inserted = pickRepository.saveAll(picks);
            return inserted;
        });
        if (saved == null) {
            // Another instance holds the lock; wait outside any transaction. Its rows are
            // this instance's success signal too, or this replica's gauge never advances.
            final List<ReviewGamePick> peer = waitForPicks(today);
            recordPicksAvailable(peer);
            return peer;
        }

        log.info("Generated {} review-game picks for {}", saved.size(), today);
        saved.forEach(this::enrichPickedApp);
        // The details refresh above replaces the screenshot rows, so enqueue the blurhash
        // pass only after it has written them. The listener is AFTER_COMMIT, hence the
        // short surrounding transaction.
        transaction.executeWithoutResult(status -> saved.forEach(p ->
                eventPublisher.publishEvent(new BlurhashEncodeRequested(p.getAppId(), null, BlurhashEnqueueListener.Type.SCREENSHOT))));
        cacheEvictor.evictReviewGameState();
        // Only a real generation advances the "picks are available" gauges: reads that
        // return today's existing picks (every /today and /guess-auth call) must not
        // keep Steam5DailyPicksMissing green through a generation outage.
        recordPicksAvailable(saved);
        return saved;
    }

    /** Polls for another generator's picks without holding a transaction or connection. */
    private List<ReviewGamePick> waitForPicks(LocalDate today) {
        for (int i = 0; i < 20; i++) { // ~2s total
            final List<ReviewGamePick> concurrent = pickRepository.findByPickDate(today);
            if (!concurrent.isEmpty()) return concurrent;
            try {
                    Thread.sleep(100);
                } catch (InterruptedException ignored) {
                    break;
                }
            }
            return pickRepository.findByPickDate(today);
        }

        /** Selects and Steam-validates the day's candidates; deliberately non-transactional. */
        private List<ReviewGamePick> selectPicks(LocalDate today, LocalDate excludeSince) {
            final List<ReviewGamePick> picks = new ArrayList<>(5);
            final Set<Long> chosenIds = new HashSet<>();
            final List<int[]> bucketRanges = buildBucketRanges();
            final BUCKET_STRATEGY strategy = chooseStrategyForDate(today);
            log.info("Bucket strategy for {}: {}", today, strategy);
            final List<Integer> bucketOrder = planBucketSelection(strategy, bucketRanges.size(), bucketRanges.size(), today);
            final List<String> labels = getBucketLabels();

            for (int round = 1; round <= bucketOrder.size(); round++) {
                final int bucketIndex = bucketOrder.get(round - 1);
                final int[] range = bucketRanges.get(bucketIndex);
                final String label = labels.isEmpty() ? String.valueOf(bucketIndex) : labels.get(bucketIndex);
                final boolean added = tryAddPick(today,
                        reviewsRepository.findRandomAppIds(excludeSince, range[0], range[1], PageRequest.of(0, 8)),
                        chosenIds, picks);
                if (added) {
                    log.info("Round {}: bucket {} (range {}-{}) -> picked appId {}", round, label, range[0],
                            range[1] == Integer.MAX_VALUE ? "∞" : String.valueOf(range[1]), picks.getLast().getAppId());
                } else if (tryAddPick(today,
                        reviewsRepository.findRandomAppIds(excludeSince, 1, Integer.MAX_VALUE, PageRequest.of(0, 10)),
                        chosenIds, picks)) {
                    log.info("Round {}: bucket {} fallback ANY -> picked appId {}", round, label, picks.getLast().getAppId());
                }
            }
            return picks;
        }

        private boolean tryAddPick(final LocalDate today, final List<Long> candidates,
                                   final Set<Long> chosenIds, final List<ReviewGamePick> picks) {
            for (final Long id : candidates) {
                if (!chosenIds.contains(id) && validateAppOrExclude(id)) {
                    chosenIds.add(id);
                    picks.add(new ReviewGamePick(null, today, id, OffsetDateTime.now()));
                    return true;
                }
            }
            return false;
        }

        /**
         * Builds the review-count bucket ranges from configured boundaries (falling back
         * to defaults when unconfigured) and validates the resulting count: at least 5
         * buckets, and an odd count when more than 5.
         */
        private List<int[]> buildBucketRanges() {
            final List<Integer> bounds = config.getBucketBoundaries();
            final List<int[]> bucketRanges = new ArrayList<>(5);
            if (bounds != null && !bounds.isEmpty()) {
                int prev = MIN_BUCKET_BOUND;
                for (int b : bounds) {
                    bucketRanges.add(new int[]{prev, b});
                    prev = b + 1;
                }
                bucketRanges.add(new int[]{bounds.getLast() + 1, Integer.MAX_VALUE});
            } else {
                bucketRanges.add(new int[]{MIN_BUCKET_BOUND, 100});
                bucketRanges.add(new int[]{101, 1000});
                bucketRanges.add(new int[]{1001, 10000});
                bucketRanges.add(new int[]{10001, 100000});
                bucketRanges.add(new int[]{100001, Integer.MAX_VALUE});
            }

            final int bucketCount = bucketRanges.size();
            if (bucketCount < 5 || (bucketCount > 5 && bucketCount % 2 == 0)) {
                throw new IllegalStateException("Invalid bucket configuration: " + bucketCount + " buckets. Must be at least 5 and odd when > 5.");
            }
            return bucketRanges;
        }

        /**
         * Validates an appId by fetching its details. Returns {@code true} if usable.
         * A Steam API 429 (rate limit) is never treated as an exclusion — it aborts
         * generation by propagating, so we respect the API rather than poisoning the
         * pool. Transient failures (5xx, network 599, or any non-Steam exception)
         * skip the app WITHOUT exclusion so an API outage window cannot permanently
         * shrink the candidate pool. Only definitive rejections are excluded: Steam
         * answering {@code success=false} (app gone/unavailable) or a 4xx response.
         */
        private boolean validateAppOrExclude(final Long appId) {
            try {
                boolean ok = detailsFetcher.fetchForAppId(appId);
                if (!ok) {
                    excludedAppRepository.save(new org.steam5.domain.ExcludedApp(appId, "details fetch failed or success=false", OffsetDateTime.now()));
                }
                return ok;
            } catch (SteamApiException sae) {
                if (sae.getStatusCode() == 429) {
                    log.warn("Steam API rate limited (429) while validating appId {}. Aborting pick generation without exclusion.", appId);
                    throw new RuntimeException(sae); // propagate to stop execution per policy
                }
                // Only "this app is gone" answers are permanent. Every other status is
                // transient (edge blocking 403, proxy 408, a rotated key's 401, an unfollowed
                // 3xx, an over-cap 413) and must not write a row nothing ever deletes.
                if (sae.getStatusCode() != 404 && sae.getStatusCode() != 410) {
                    log.warn("Transient Steam API failure (HTTP {}) while validating appId {}; skipping without exclusion", sae.getStatusCode(), appId);
                    return false;
                }
                excludedAppRepository.save(new org.steam5.domain.ExcludedApp(appId, "details fetch error: HTTP " + sae.getStatusCode(), OffsetDateTime.now()));
                return false;
            } catch (Exception e) {
                // Unknown failures (parsing, persistence) are treated as transient: a
                // permanent exclusion here could poison the pool and, during an
                // outage, lock a day to zero picks.
                log.warn("Non-Steam failure while validating appId {}; skipping without exclusion", appId, e);
                return false;
            }
        }

        /**
         * Refreshes a freshly picked app's data: conditionally re-fetches reviews when
         * they are stale beyond the configured freshness window and re-fetches details.
         * (Blurhash events are published separately inside the generation transaction.)
         * Failures are logged
         * and swallowed so one bad app cannot abort the rest of the day's enrichment.
         */
        private void enrichPickedApp(final ReviewGamePick p) {
            // Refresh reviews only if data is stale beyond configured threshold
            try {
                final int days = config.getMinReviewsFreshDays();
                if (days > 0) {
                    final OffsetDateTime cutoff = OffsetDateTime.now().minusDays(days);
                    final SteamAppReviews existingReviews = reviewsRepository.findById(p.getAppId()).orElse(null);
                    final boolean needsRefresh = existingReviews == null
                            || existingReviews.getUpdatedAt() == null
                            || existingReviews.getUpdatedAt().isBefore(cutoff);
                    if (needsRefresh) {
                        log.info("Refreshing reviews for picked appId {} (cutoff={}, existingAt={})", p.getAppId(), cutoff, existingReviews != null ? existingReviews.getUpdatedAt() : null);
                        if (reviewsFetcher.fetchForAppId(p.getAppId())) {
                            // The refresh rewrote the snapshot the review count is read from, so
                            // re-record the answer: guesses are scored against the new count and the
                            // stored answer must not disagree with them.
                            final int total = getTotalReviewCountForApp(p.getAppId());
                            p.recordAnswer(total, inferBucket(total));
                            pickRepository.save(p);
                        }
                    }
                }
            } catch (Exception e) {
                log.warn("Failed to conditionally refresh reviews for picked appId {}", p.getAppId(), e);
            }

            try {
                detailsFetcher.fetchForAppId(p.getAppId());
            } catch (Exception e) {
                log.warn("Failed to refresh details for picked appId {}", p.getAppId(), e);
            }
        }

        private final io.micrometer.core.instrument.MeterRegistry meterRegistry;
        private final SteamAppReviewsRepository reviewsRepository;
        private final SteamAppReviewsFetcher reviewsFetcher;
        private final SteamAppDetailsFetcher detailsFetcher;
        private final ReviewGamePickRepository pickRepository;
        private final ExcludedAppRepository excludedAppRepository;
        private final ReviewGameConfig config;
        private final DomainCacheEvictor cacheEvictor;
        private final ApplicationEventPublisher eventPublisher;
        private final PlatformTransactionManager transactionManager;

        private static String bucketLabel(final int prevBound, final int upperBound) {
            return (prevBound == MIN_BUCKET_BOUND ? "1" : String.valueOf(prevBound + MIN_BUCKET_BOUND)) + "-" + upperBound;
        }

        public List<String> getBucketLabels() {
            final List<Integer> bounds = config.getBucketBoundaries();
            if (bounds == null || bounds.isEmpty()) return List.of();

            final ArrayList<String> labels = new ArrayList<>(bounds.size() + MIN_BUCKET_BOUND);
            int prev = MIN_BUCKET_BOUND;
            for (Integer b : bounds) {
                labels.add(bucketLabel(prev, b));
                prev = b;
            }
            labels.add(bounds.getLast() + "+");
            return labels;
        }

        // Deliberately not @Cacheable: this is a primary-key lookup, and caching it under a
        // client-supplied appId let anonymous /guess calls mint one entry per id in the shared
        // 500-entry `review-game` cache, evicting the page entries (today-picks, days, answers)
        // and forcing every later visitor through full regeneration.
        public int getTotalReviewCountForApp(Long appId) {
            return reviewsRepository.findById(appId).map(r -> r.getTotalPositive() + r.getTotalNegative()).orElse(0);
        }

        public String inferBucket(int totalReviews) {
            final List<Integer> bounds = config.getBucketBoundaries();
            if (bounds == null || bounds.isEmpty()) {
                return totalReviews + "+"; // fallback, shouldn't happen with defaults
            }

            int prev = MIN_BUCKET_BOUND;
            for (int b : bounds) {
                if (totalReviews <= b) {
                    return bucketLabel(prev, b);
                }
                prev = b;
            }
            return bounds.getLast() + "+";
        }

        public List<String> getBucketTitles() {
            final List<String> labels = getBucketLabels();
            final List<String> titles = config.getBucketTitles();
            if (labels.isEmpty()) return List.of();
            if (titles == null || titles.isEmpty()) {
                // default to empty strings of same length
                return IntStream.range(0, labels.size()).mapToObj(i -> "").toList();
            }
            if (titles.size() == labels.size()) return titles;
            // normalize size by truncating or padding with empty strings
            final ArrayList<String> out = new ArrayList<>(labels.size());
            for (int i = 0; i < labels.size(); i++) {
                out.add(i < titles.size() ? (titles.get(i) == null ? "" : titles.get(i)) : "");
            }
            return out;
        }

        /**
         * 0. Validate that we have at least 5 buckets; if there are more than 5, the total number of buckets must be odd. Abort with an exception otherwise.
         * 1. Pick a random bucket strategy
         * 2. Pick a random appId for each round according to the chosen bucket strategy
         * 3. Save picks.
         * 4. Refresh reviews and details for the picked appIds.
         * 5. Publish an event to enqueue BlurhashScreenshotsJob asynchronously for each appId.
         * 6. Clear game cache.
         *
         * The bucket strategies are:
         * - RANDOM: For each round, choose a bucket uniformly at random, then pick a random app from that bucket.
         * - EQUAL: Aim for an equal number of picks per bucket across the rounds (exactly one per bucket when rounds == bucket count).
         * - LEAN_HIGH: Assign higher selection probability to higher buckets (e.g., skew toward the top buckets when there are five).
         * - LEAN_LOW: Assign higher selection probability to lower buckets (e.g., skew toward the bottom buckets when there are five).
         * - LEAN_CENTER: Assign higher selection probability to the center bucket (e.g., skew toward the middle when there are five).
         * - HIGH: Reserve multiple focused picks from the top two buckets; select remaining rounds according to the baseline distribution.
         * - LOW: Reserve multiple focused picks from the bottom two buckets; select remaining rounds according to the baseline distribution.
         * - CENTER: Reserve multiple focused picks from the single center bucket (odd number of buckets is enforced); select remaining rounds according to the baseline distribution.
         */
        public enum BUCKET_STRATEGY {
            RANDOM,
            EQUAL,
            LEAN_HIGH,
            LEAN_LOW,
            LEAN_CENTER,
            HIGH,
            LOW,
            CENTER
        }

        private static long mix64(long z) {
            z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L;
            z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL;
            return z ^ (z >>> 31);
        }

        public BUCKET_STRATEGY chooseStrategyForDate(final LocalDate date) {
            final BUCKET_STRATEGY[] values = BUCKET_STRATEGY.values();
            // Use a mixed seed to avoid low-bit correlation issues from consecutive epochDay seeds
            final Random rng = new Random(mix64(date.toEpochDay()));
            return values[rng.nextInt(values.length)];
        }

        public int sampleIndex(final double[] weights, final Random rng) {
            double sum = 0.0;
            for (double w : weights) sum += w;
            double r = rng.nextDouble() * sum;
            for (int i = 0; i < weights.length; i++) {
                r -= weights[i];
                if (r <= 0) return i;
            }
            return weights.length - 1;
        }

        public List<Integer> planBucketSelection(final BUCKET_STRATEGY strategy, final int bucketCount, final int rounds, final LocalDate date) {
            final ArrayList<Integer> plan = new ArrayList<>(rounds);
            // Use a separately mixed seed for the plan to avoid correlation with strategy choice
            final Random rng = new Random(mix64(date.toEpochDay() * 31L + 7L));

            switch (strategy) {
                case EQUAL -> {
                    for (int i = 0; i < bucketCount && plan.size() < rounds; i++) plan.add(i);
                    // If more rounds than buckets (unlikely), fill uniformly
                    fillRemaining(plan, bucketCount, rounds, rng);
                }
                case RANDOM -> fillRemaining(plan, bucketCount, rounds, rng);
                case LEAN_HIGH -> addWeighted(plan, bucketCount, rounds, rng, i -> i + 1.0); // higher index = higher weight
                case LEAN_LOW -> addWeighted(plan, bucketCount, rounds, rng, i -> bucketCount - i);
                case LEAN_CENTER -> {
                    final int c = bucketCount / 2; // single center due to odd count enforcement
                    final double sigma = Math.max(1.0, bucketCount / 5.0); // tighter focus on center
                    addWeighted(plan, bucketCount, rounds, rng, i -> {
                        final double d = i - c;
                        return Math.exp(-(d * d) / (2 * sigma * sigma));
                    });
                }
                case HIGH -> {
                    final int k = Math.min(2, rounds);
                    for (int i = 0; i < k; i++)
                        plan.add(bucketCount - 1 - rng.nextInt(Math.min(2, bucketCount))); // top two
                    fillRemaining(plan, bucketCount, rounds, rng);
                }
                case LOW -> {
                    final int k = Math.min(2, rounds);
                    for (int i = 0; i < k; i++) plan.add(rng.nextInt(Math.min(2, bucketCount))); // bottom two
                    fillRemaining(plan, bucketCount, rounds, rng);
                }
                case CENTER -> {
                    final int c = bucketCount / 2; // single center due to odd count enforcement
                    final int k = Math.min(2, rounds);
                    for (int i = 0; i < k; i++) plan.add(c);
                    fillRemaining(plan, bucketCount, rounds, rng);
                }
            }

            // If we exactly have one per bucket for EQUAL, shuffle to avoid deterministic ordering
            if (strategy == BUCKET_STRATEGY.EQUAL && rounds >= bucketCount) Collections.shuffle(plan, rng);
            return plan;
        }

        private static void fillRemaining(final List<Integer> plan, final int bucketCount,
                                          final int rounds, final Random rng) {
            while (plan.size() < rounds) plan.add(rng.nextInt(bucketCount));
        }

        private void addWeighted(final List<Integer> plan, final int bucketCount, final int rounds,
                                 final Random rng, final IntToDoubleFunction weight) {
            final double[] weights = new double[bucketCount];
            for (int i = 0; i < bucketCount; i++) weights[i] = weight.applyAsDouble(i);
            for (int i = 0; i < rounds; i++) plan.add(sampleIndex(weights, rng));
        }
    }


