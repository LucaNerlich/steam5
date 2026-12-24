package org.steam5.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.util.UriComponentsBuilder;
import org.steam5.config.JobsConfig;
import org.steam5.config.SteamAppsConfig;
import org.steam5.domain.details.SteamAppDetailService;
import org.steam5.http.JsonHttpClient;
import org.steam5.repository.IngestStateRepository;
import org.steam5.repository.SteamAppIndexRepository;
import tools.jackson.databind.JsonNode;

import java.io.IOException;

@Slf4j
@Service
public class SteamAppDetailsFetcher implements Fetcher {

    private final SteamAppsConfig properties;
    private final JsonHttpClient jsonHttpClient;
    private final IngestStateRepository ingestStateRepository;
    private final SteamAppIndexRepository appIndexRepository;
    private final SteamAppDetailService service;
    private final DomainCacheEvictor cacheEvictor;
    private final JobsConfig jobsConfig;

    public SteamAppDetailsFetcher(final SteamAppsConfig properties, final JsonHttpClient jsonHttpClient, final IngestStateRepository ingestStateRepository, final SteamAppIndexRepository appIndexRepository, final SteamAppDetailService service, final DomainCacheEvictor cacheEvictor, final JobsConfig jobsConfig) {
        this.properties = properties;
        this.jsonHttpClient = jsonHttpClient;
        this.ingestStateRepository = ingestStateRepository;
        this.appIndexRepository = appIndexRepository;
        this.service = service;
        this.cacheEvictor = cacheEvictor;
        this.jobsConfig = jobsConfig;
    }

    @Override
    public void ingest() throws IOException {
        AppIndexBatchIngest.requireApiKey(properties);
        final int batchLimit = Math.max(1, jobsConfig.getSteamAppDetails().getBatchLimit());
        final int pageSize = 500; // single HTTP call per app, moderate batch size

        final AppIndexBatchIngest.RunResult result = AppIndexBatchIngest.run(
                "steam_app_details", appIndexRepository, ingestStateRepository, batchLimit, pageSize,
                // Bail out immediately on any HTTP error such as 429: the cursor is deliberately
                // NOT advanced by the helper when this throws, so the failed app is retried next run.
                // Bulk path: skip the aggregate cache clear per app; the cache is cleared once below.
                appId -> fetchForAppId(appId, false),
                // Clear even when a mid-loop HTTP error aborts the batch: the apps already
                // upserted are visible, so serving the pre-ingest aggregates for 24h is wrong.
                (processed, persisted) -> {
                    if (processed > 0) {
                        cacheEvictor.evictReviewGameState();
                    }
                });
        log.info("Details ingestion finished. processed={} batchLimit={} starting_after={}",
                result.processed(), batchLimit, result.startingAfter());
    }

    public boolean fetchForAppId(final Long appId) throws IOException {
        return fetchForAppId(appId, true);
    }

    /**
     * @param clearReviewGameAggregates when true, clears the whole {@code review-game} cache after
     *                                  the upsert (single-app path). The bulk ingest passes false
     *                                  and clears once after the loop.
     */
    public boolean fetchForAppId(final Long appId, final boolean clearReviewGameAggregates) throws IOException {
        final String url = UriComponentsBuilder.fromUriString("https://store.steampowered.com/api/appdetails")
                .queryParam("appids", appId)
                .queryParam("key", properties.getApiKey())
                .build(true)
                .toUriString();

        final JsonNode root = jsonHttpClient.getJson(url);
        final JsonNode appNode = root.path(String.valueOf(appId));
        if (!"true".equals(appNode.path("success").asString())) {
            log.debug("Details API returned non-success for appId {}", appId);
            return false;
        }

        final JsonNode data = appNode.path("data");
        if (data == null || data.isMissingNode() || data.isNull()) {
            log.debug("Details API missing data for appId {}", appId);
            return false;
        }

        service.upsertFromJson(appId, data, clearReviewGameAggregates);
        return true;
    }
}
