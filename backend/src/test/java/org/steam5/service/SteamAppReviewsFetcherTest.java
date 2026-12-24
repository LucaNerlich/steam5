package org.steam5.service;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.steam5.config.JobsConfig;
import org.steam5.config.SteamAppsConfig;
import org.steam5.domain.SteamAppIndex;
import org.steam5.domain.SteamAppReviews;
import org.steam5.http.JsonHttpClient;
import org.steam5.repository.IngestStateRepository;
import org.steam5.repository.SteamAppIndexRepository;
import org.steam5.repository.SteamAppReviewsRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SteamAppReviewsFetcherTest {

    private final SteamAppsConfig properties = mock(SteamAppsConfig.class);
    private final JsonHttpClient jsonHttpClient = mock(JsonHttpClient.class);
    private final SteamAppIndexRepository appIndexRepository = mock(SteamAppIndexRepository.class);
    private final SteamAppReviewsRepository reviewsRepository = mock(SteamAppReviewsRepository.class);
    private final IngestStateRepository ingestStateRepository = mock(IngestStateRepository.class);
    private final DomainCacheEvictor cacheEvictor = mock(DomainCacheEvictor.class);
    private final JobsConfig jobsConfig = mock(JobsConfig.class);
    private final SteamAppReviewsFetcher fetcher = new SteamAppReviewsFetcher(properties, jsonHttpClient,
            appIndexRepository, reviewsRepository, ingestStateRepository, cacheEvictor, jobsConfig);

    @Test
    void readsTotalsFromTheWrappedGetAppReviewsResponse() throws Exception {
        when(properties.getApiKey()).thenReturn("key");
        final JsonNode root = new ObjectMapper().readTree("""
                {"response":{"query_summary":{"total_positive":276832,"total_negative":6788}}}
                """);
        when(jsonHttpClient.getJson(anyString())).thenReturn(root);

        assertTrue(fetcher.fetchForAppId(220L, false));

        final ArgumentCaptor<SteamAppReviews> saved = ArgumentCaptor.forClass(SteamAppReviews.class);
        verify(reviewsRepository).save(saved.capture());
        assertEquals(220L, saved.getValue().getAppId());
        assertEquals(276832, saved.getValue().getTotalPositive());
        assertEquals(6788, saved.getValue().getTotalNegative());
    }

    @Test
    void requestsTheSupportedEndpointWithAnInputJsonFilter() throws Exception {
        final String url = SteamAppReviewsFetcher.reviewsUrl("key", 220L);

        assertTrue(url.contains("IUserReviewsService/GetAppReviews/v1/"), url);
        assertTrue(url.contains("key=key"), url);
        final String inputJson = URLDecoder.decode(
                url.substring(url.indexOf("input_json=") + "input_json=".length(), url.indexOf("&key=")),
                StandardCharsets.UTF_8);
        assertTrue(inputJson.contains("\"appid\":220"), inputJson);
        assertTrue(inputJson.contains("\"review_type\":0"), inputJson);
        assertTrue(inputJson.contains("\"filter_offtopic_activity\":false"), inputJson);
    }

    @Test
    void treatsEmptyResponseAsNoPublicReviewsWithoutSaving() throws Exception {
        when(properties.getApiKey()).thenReturn("key");
        // Live Steam answer for apps with no public review dump (e.g. 4013100, 228980).
        when(jsonHttpClient.getJson(anyString()))
                .thenReturn(new ObjectMapper().readTree("{\"response\":{}}"));

        assertFalse(fetcher.fetchForAppId(4013100L, false));
        verify(reviewsRepository, never()).save(any());
        verify(cacheEvictor, never()).evictReviewGameState();
    }

    @Test
    void treatsEmptyQuerySummaryAsNoPublicReviewsWithoutSaving() throws Exception {
        when(properties.getApiKey()).thenReturn("key");
        when(jsonHttpClient.getJson(anyString()))
                .thenReturn(new ObjectMapper().readTree("{\"response\":{\"query_summary\":{}}}"));

        assertFalse(fetcher.fetchForAppId(220L, false));
        verify(reviewsRepository, never()).save(any());
    }

    @Test
    void treatsPartialQuerySummaryWithoutTotalsAsFailureWithoutSaving() throws Exception {
        when(properties.getApiKey()).thenReturn("key");
        when(jsonHttpClient.getJson(anyString()))
                .thenReturn(new ObjectMapper().readTree(
                        "{\"response\":{\"query_summary\":{\"num_reviews\":1,\"review_score_desc\":\"Mixed\"}}}"));

        assertFalse(fetcher.fetchForAppId(220L, false));
        verify(reviewsRepository, never()).save(any());
    }

    @Test
    void bulkIngestClearsCacheOnlyWhenAtLeastOneAppPersisted() throws Exception {
        when(properties.getApiKey()).thenReturn("key");
        final JobsConfig.SteamAppReviews reviewsCfg = mock(JobsConfig.SteamAppReviews.class);
        when(jobsConfig.getSteamAppReviews()).thenReturn(reviewsCfg);
        when(reviewsCfg.getBatchLimit()).thenReturn(10);
        when(ingestStateRepository.findById("steam_app_reviews")).thenReturn(Optional.empty());

        final Page<SteamAppIndex> firstPage = pageOf(4013100L, 228980L);
        when(appIndexRepository.findByAppIdGreaterThan(any(), any(PageRequest.class)))
                .thenReturn(firstPage, Page.empty());
        when(jsonHttpClient.getJson(anyString()))
                .thenReturn(new ObjectMapper().readTree("{\"response\":{}}"));

        fetcher.ingest();

        verify(reviewsRepository, never()).save(any());
        verify(cacheEvictor, never()).evictReviewGameState();
        verify(ingestStateRepository, times(2)).upsert(eq("steam_app_reviews"), anyLong(), any());
    }

    @Test
    void bulkIngestEvictsCacheWhenALaterAppAbortsTheBatch() throws Exception {
        when(properties.getApiKey()).thenReturn("key");
        final JobsConfig.SteamAppReviews reviewsCfg = mock(JobsConfig.SteamAppReviews.class);
        when(jobsConfig.getSteamAppReviews()).thenReturn(reviewsCfg);
        when(reviewsCfg.getBatchLimit()).thenReturn(10);
        when(ingestStateRepository.findById("steam_app_reviews")).thenReturn(Optional.empty());

        final Page<SteamAppIndex> firstPage = pageOf(220L, 221L);
        when(appIndexRepository.findByAppIdGreaterThan(any(), any(PageRequest.class)))
                .thenReturn(firstPage);
        when(jsonHttpClient.getJson(anyString()))
                .thenReturn(new ObjectMapper().readTree(
                        "{\"response\":{\"query_summary\":{\"total_positive\":10,\"total_negative\":2}}}"))
                .thenThrow(new IOException("boom"));

        assertThrows(IOException.class, fetcher::ingest);

        verify(reviewsRepository, times(1)).save(any());
        verify(cacheEvictor).evictReviewGameState();
    }

    private static Page<SteamAppIndex> pageOf(Long... ids) {
        final List<SteamAppIndex> rows = java.util.Arrays.stream(ids).map(id -> {
            final SteamAppIndex row = mock(SteamAppIndex.class);
            when(row.getAppId()).thenReturn(id);
            return row;
        }).toList();
        return new PageImpl<>(rows);
    }
}
