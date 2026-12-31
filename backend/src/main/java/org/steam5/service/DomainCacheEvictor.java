package org.steam5.service;

import com.github.benmanes.caffeine.cache.Cache;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.caffeine.CaffeineCache;
import org.springframework.cache.CacheManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.function.Predicate;

/**
 * Single owner of the domain cache topology: which Caffeine caches exist and which
 * entries must be evicted when underlying data changes.
 *
 * <p>Cache names mirror the beans declared in
 * {@link org.steam5.config.CacheConfig}.</p>
 */
@Component
@RequiredArgsConstructor
public class DomainCacheEvictor {

    static final String REVIEW_GAME = "review-game";
    static final String ONE_DAY = "one-day";
    static final String LEADERBOARD_STATIC = "leaderboard-static";
    static final String STATS_HOURLY = "stats-hourly";
    static final String COMMENTS_FOR_DAY = "comments-for-day";
    static final String PLAYER_SPOTLIGHTS = "player-spotlights";

    private final CacheManager cacheManager;

    public void evictReviewGameState() {
        clear(REVIEW_GAME);
    }

    public void evictPlayerSpotlights() {
        clear(PLAYER_SPOTLIGHTS);
    }

    public void evictAppDetail(final Long appId) {
        evictEntry(ONE_DAY, appId);
        clear(REVIEW_GAME);
    }

    public void evictAppDetailEntry(final Long appId) {
        evictEntry(ONE_DAY, appId);
    }

    public void evictLeaderboardStatic() {
        clear(LEADERBOARD_STATIC);
    }

    public void evictStatsHourlyKeys(final String... keyPrefixes) {
        evictMatching(STATS_HOURLY, key -> Arrays.stream(keyPrefixes).anyMatch(key::startsWith));
    }

    public void evictCommentsForDay(final LocalDate day) {
        final String prefix = day.toString() + ":";
        evictMatching(COMMENTS_FOR_DAY, key -> key.startsWith(prefix));
    }

    /**
     * Runs a cache eviction after the surrounding transaction commits, or immediately
     * when no transaction synchronization is active.
     */
    public static void afterCommit(final Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    private void evictEntry(final String cacheName, final Object key) {
        final org.springframework.cache.Cache cache = cacheManager.getCache(cacheName);
        if (cache != null) {
            cache.evict(key);
        }
    }

    private void evictMatching(final String cacheName, final Predicate<String> matches) {
        final org.springframework.cache.Cache cache = cacheManager.getCache(cacheName);
        if (cache == null) {
            return;
        }
        if (!(cache instanceof CaffeineCache caffeineCache)) {
            cache.clear();
            return;
        }
        final Cache<Object, Object> nativeCache = caffeineCache.getNativeCache();
        for (final Object key : nativeCache.asMap().keySet().toArray()) {
            if (key instanceof String s && matches.test(s)) {
                caffeineCache.evict(key);
            }
        }
    }

    private void clear(final String cacheName) {
        final org.springframework.cache.Cache cache = cacheManager.getCache(cacheName);
        if (cache != null) {
            cache.clear();
        }
    }
}
