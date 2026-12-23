package org.steam5.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.web.util.UriComponentsBuilder;
import org.steam5.config.JobsConfig;
import org.steam5.config.SteamAppsConfig;
import org.steam5.domain.IngestState;
import org.steam5.domain.SteamAppIndex;
import org.steam5.domain.SteamAppReviews;
import org.steam5.http.JsonHttpClient;
import org.steam5.repository.IngestStateRepository;
import org.steam5.repository.SteamAppIndexRepository;
import org.steam5.repository.SteamAppReviewsRepository;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.time.OffsetDateTime;

@Slf4j
@Service
public class SteamAppReviewsFetcher implements Fetcher {

    private final SteamAppsConfig properties;
    private final JsonHttpClient jsonHttpClient;
    private final SteamAppIndexRepository appIndexRepository;
    private final SteamAppReviewsRepository reviewsRepository;
    private final IngestStateRepository ingestStateRepository;
    private final DomainCacheEvictor cacheEvictor;
    private final JobsConfig jobsConfig;

    public SteamAppReviewsFetcher(SteamAppsConfig properties,
                                  JsonHttpClient jsonHttpClient,
                                  SteamAppIndexRepository appIndexRepository,
                                  SteamAppReviewsRepository reviewsRepository,
                                  IngestStateRepository ingestStateRepository,
                                  DomainCacheEvictor cacheEvictor,
                                  JobsConfig jobsConfig) {
        this.properties = properties;
        this.jsonHttpClient = jsonHttpClient;
        this.appIndexRepository = appIndexRepository;
        this.reviewsRepository = reviewsRepository;
        this.ingestStateRepository = ingestStateRepository;
        this.cacheEvictor = cacheEvictor;
        this.jobsConfig = jobsConfig;
    }

    @Override
    public void ingest() throws IOException {
        if (properties.getApiKey() == null || properties.getApiKey().isBlank()) {
            throw new IllegalStateException("STEAM_API_KEY must be configured");
        }

        final long lastAppId = ingestStateRepository.findById("steam_app_reviews").map(IngestState::getLastAppId).orElse(0L);
        final int batchLimit = Math.max(1, jobsConfig.getSteamAppReviews().getBatchLimit());

        // Same cursor reset as details ingest: once the pointer is past the last
        // indexed app every run would be a permanent no-op, leaving review counts
        // stale forever. Reset to 0 so the next run re-walks as a refresh pass.
        long effectiveLastAppId = lastAppId;
        if (effectiveLastAppId > 0) {
            final Page<SteamAppIndex> ahead = appIndexRepository.findByAppIdGreaterThan(effectiveLastAppId, PageRequest.of(0, 1, Sort.by("appId").ascending()));
            if (ahead.isEmpty()) {
                log.info("Reviews ingest cursor {} is at/after the last indexed appId; resetting to 0 for the next refresh pass", effectiveLastAppId);
                ingestStateRepository.upsert("steam_app_reviews", 0L, OffsetDateTime.now());
                effectiveLastAppId = 0L;
            }
        }

        log.info("Starting reviews ingestion from appId > {} (batchLimit={})", effectiveLastAppId, batchLimit);

        long processed = 0L;
        long persisted = 0L;
        long withoutTotals = 0L;
        Long cursor = effectiveLastAppId;
        final int pageSize = 1000; // large batches; single HTTP call per app
        boolean more = true;
        try {
            while (more && processed < batchLimit) {
                final Page<SteamAppIndex> page = appIndexRepository.findByAppIdGreaterThan(cursor, PageRequest.of(0, pageSize, Sort.by("appId").ascending()));
                if (page.isEmpty()) {
                    break;
                }
                for (SteamAppIndex idx : page) {
                    if (processed >= batchLimit) {
                        break;
                    }
                    final Long appId = idx.getAppId();
                    if (appId == null) continue;
                    // Bulk path: skip the aggregate cache clear per app (it would
                    // thrash the whole review-game cache up to batchLimit times per
                    // run); the cache is cleared once at the end of the job below.
                    if (fetchForAppId(appId, false)) {
                        persisted++;
                    } else {
                        // Common for index entries with no public reviews — Steam
                        // answers HTTP 200 with an empty response wrapper.
                        withoutTotals++;
                    }
                    ingestStateRepository.upsert("steam_app_reviews", appId, OffsetDateTime.now());
                    processed++;
                    cursor = appId;
                }
                more = page.hasNext() && processed < batchLimit;
            }
        } finally {
            // Evict even when a mid-loop error aborts the batch: the apps already
            // persisted are visible, so serving the pre-ingest cache for 24h is wrong.
            if (persisted > 0) {
                cacheEvictor.evictReviewGameState();
                log.info("Cleared review-game cache after bulk reviews ingestion of {} apps", persisted);
            }
        }

        log.info("Reviews ingestion finished. processed={} persisted={} withoutTotals={} batchLimit={} starting_after={}",
                processed, persisted, withoutTotals, batchLimit, effectiveLastAppId);
    }

    /**
     * Builds the GetAppReviews request. The replacement for the retired
     * {@code store.steampowered.com/appreviews/<appid>?json=1} endpoint takes its
     * filters as a JSON {@code input_json} parameter.
     */
    static String reviewsUrl(String apiKey, long appId) {
        final String inputJson = "{\"appid\":" + appId
                + ",\"filter\":1"          // Recent, so totals are not narrowed by day_range
                + ",\"languages\":[\"all\"]"
                + ",\"num_per_page\":1"    // The totals ride on the first page; skip the rest
                + ",\"purchase_type\":1"   // All purchases
                + ",\"review_type\":0"     // All reviews, which is what populates the totals
                + ",\"filter_offtopic_activity\":false}";
        final UriComponentsBuilder builder = UriComponentsBuilder
                .fromUriString("https://api.steampowered.com/IUserReviewsService/GetAppReviews/v1/")
                .queryParam("input_json", inputJson);
        if (apiKey != null && !apiKey.isBlank()) {
            builder.queryParam("key", apiKey);
        }
        return builder.build().encode().toUriString();
    }

    public boolean fetchForAppId(Long appId) throws IOException {
        return fetchForAppId(appId, true);
    }

    /**
     * @param clearReviewGameAggregates when true, clears the whole {@code review-game} cache after
     *                                  saving (safe for single-app updates). Nightly bulk refresh
     *                                  should pass false and clear once at the end of the job to
     *                                  avoid thrashing caches under memory pressure.
     * @return true if the API response was successful and data was persisted, false otherwise
     */
    public boolean fetchForAppId(Long appId, boolean clearReviewGameAggregates) throws IOException {
        final JsonNode response = jsonHttpClient.getJson(reviewsUrl(properties.getApiKey(), appId)).path("response");
        final JsonNode summary = response.path("query_summary");
        // The Web API wraps the result in "response" and has no success flag.
        // Score totals appear only on the first page when review_type=All.
        // Apps with no public reviews (junk index rows, redistributables, unlisted)
        // return HTTP 200 with an empty {"response":{}} — expected, not an error.
        if (!hasQuerySummaryTotals(summary)) {
            if (summary.isMissingNode() || summary.isNull() || !summary.isObject() || summary.isEmpty()) {
                log.debug("Reviews API returned no query_summary totals for appId {} (no public reviews)", appId);
            } else {
                // Non-empty summary without totals is unexpected for our All/first-page query.
                log.warn("Reviews API query_summary for appId {} lacks total_positive/total_negative: {}",
                        appId, summary);
            }
            return false;
        }

        int totalPositive = summary.path("total_positive").asInt(0);
        int totalNegative = summary.path("total_negative").asInt(0);

        SteamAppReviews entity = new SteamAppReviews(appId, totalPositive, totalNegative, OffsetDateTime.now());
        reviewsRepository.save(entity);

        if (clearReviewGameAggregates) {
            // today/picks can change derived buckets if numbers shift
            cacheEvictor.evictReviewGameState();
        }
        return true;
    }

    static boolean hasQuerySummaryTotals(JsonNode summary) {
        return summary != null
                && summary.isObject()
                && summary.path("total_positive").isNumber()
                && summary.path("total_negative").isNumber();
    }
}


