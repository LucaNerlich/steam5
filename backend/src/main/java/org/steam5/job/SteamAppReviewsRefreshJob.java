package org.steam5.job;

import lombok.extern.slf4j.Slf4j;
import org.quartz.DisallowConcurrentExecution;
import org.quartz.JobDataMap;
import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.steam5.http.SteamApiException;
import org.steam5.repository.SteamAppReviewsRepository;
import org.steam5.service.DomainCacheEvictor;
import org.steam5.service.SteamAppReviewsFetcher;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Component
@Slf4j
@DisallowConcurrentExecution
public class SteamAppReviewsRefreshJob extends SteamJob {

    private static final int DEFAULT_NIGHTLY_REFRESH = 2500;
    private static final int MAX_REFRESH_LIMIT = 10_000;

    private final SteamAppReviewsFetcher fetcher;
    private final SteamAppReviewsRepository reviewsRepository;
    private final DomainCacheEvictor cacheEvictor;
    private final int configuredNightlyLimit;

    public SteamAppReviewsRefreshJob(SteamAppReviewsFetcher fetcher,
                                     SteamAppReviewsRepository reviewsRepository,
                                     DomainCacheEvictor cacheEvictor,
                                     @Value("${jobs.reviews-refresh.nightly-limit:2500}") int configuredNightlyLimit) {
        this.fetcher = fetcher;
        this.reviewsRepository = reviewsRepository;
        this.cacheEvictor = cacheEvictor;
        this.configuredNightlyLimit = configuredNightlyLimit;
    }

    @Override
    protected void executeJob(JobExecutionContext context) throws Exception {
        final long start = System.nanoTime();
        int refreshed = 0;
        try {
            int limit = configuredNightlyLimit > 0 ? configuredNightlyLimit : DEFAULT_NIGHTLY_REFRESH;
            final JobDataMap map = context.getMergedJobDataMap();
            if (map != null && map.containsKey("limit")) {
                try {
                    limit = Integer.parseInt(String.valueOf(map.get("limit")));
                } catch (Exception ignored) {
                }
            }
            limit = Math.max(1, Math.min(limit, MAX_REFRESH_LIMIT));
            log.info("SteamAppReviewsRefreshJob starting with limit={}", limit);
            final List<Long> ids = reviewsRepository.findIdsOrderByUpdatedAtAsc(PageRequest.of(0, limit));
            for (Long appId : ids) {
                try {
                    final boolean success = fetcher.fetchForAppId(appId, false);
                    if (success) {
                        refreshed++;
                    } else {
                        // Rotate apps with no totals so delisted apps cannot starve the queue.
                        reviewsRepository.touchUpdatedAt(appId, OffsetDateTime.now());
                    }
                } catch (SteamApiException sae) {
                    if (sae.getStatusCode() == 429) {
                        log.warn("Rate limited (429) while refreshing reviews for appId {} - aborting job", appId);
                        throw new JobExecutionException(sae, false);
                    }
                    log.warn("Failed refreshing reviews for appId {}: HTTP {}", appId, sae.getStatusCode());
                } catch (Exception e) {
                    log.warn("Failed refreshing reviews for appId {}", appId, e);
                }
            }
        } finally {
            if (refreshed > 0) {
                cacheEvictor.evictReviewGameState();
                log.info("Cleared review-game cache after refreshing {} apps", refreshed);
            }
            final long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            log.info("SteamAppReviewsRefreshJob refreshed={} durationMs={}", refreshed, ms);
        }
    }
}
