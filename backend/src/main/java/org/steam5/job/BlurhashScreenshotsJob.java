package org.steam5.job;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.quartz.*;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.steam5.config.JobsConfig;
import org.steam5.domain.IngestState;
import org.steam5.domain.details.Screenshot;
import org.steam5.repository.IngestStateRepository;
import org.steam5.repository.details.ScreenshotRepository;
import org.steam5.service.BlurhashService;
import org.steam5.service.DomainCacheEvictor;

import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Component
@Slf4j
@DisallowConcurrentExecution
@RequiredArgsConstructor
public class BlurhashScreenshotsJob extends SteamJob {

    private static final String CURSOR_ID = "blurhash_screenshots";

    private final BlurhashService service;
    private final ScreenshotRepository screenshotRepository;
    private final DomainCacheEvictor cacheEvictor;
    private final JobsConfig jobsConfig;
    private final IngestStateRepository ingestStateRepository;

    /**
     * Encodes missing screenshots for a given application into BlurHash format.
     *
     * This method processes all missing screenshots associated with the specified
     * application ID. It scans each screenshot, and if conditions are met (i.e.,
     * paths are available and BlurHash values are unset), it encodes them using
     * the BlurhashService to generate compact image representations. The encoded
     * data is then stored in the database.
     *
     */
    int encodeForApp(Long appId) {
        int scanned = 0, encoded = 0, failed = 0;
        final List<Screenshot> list = screenshotRepository.findMissingForApp(appId);
        for (Screenshot s : list) {
            scanned++;
            final Counters c = handleScreenshot(s);
            encoded += c.encoded;
            failed += c.failed;
        }
        log.info("Blurhash immediate finished for appId={} scanned={} encoded={} failed={}", appId, scanned, encoded, failed);
        return encoded;
    }

    @Override
    protected void executeJob(JobExecutionContext context) {

        // When executed programmatically, we can optionally specify an appId to limit the scope of the job.
        final Object appIdObj = context.getMergedJobDataMap() != null ? context.getMergedJobDataMap().get("appId") : null;
        if (appIdObj != null) {
            final Long appId = toLong(appIdObj);
            if (appId != null) {
                int encoded = encodeForApp(appId);
                if (encoded > 0) {
                    cacheEvictor.evictAppDetail(appId);
                }
                log.info("Targeted BlurhashScreenshotsJob finished for appId={} encoded={}", appId, encoded);
                return;
            }
        }

        // Fallback 'full-run' job, which encodes screenshots up to the configured batch limit.
        long start = System.nanoTime();
        int scanned = 0, encoded = 0, failed = 0;
        final Set<Long> processedAppIds = new HashSet<>();
        final int batchLimit = Math.max(1, jobsConfig.getBlurhash().getBatchLimit());
        try {
            final int pageSize = 10; // small batch to limit memory
            long cursorId = ingestStateRepository.findById(CURSOR_ID)
                    .map(IngestState::getLastAppId)
                    .orElse(0L);
            boolean more = true;
            boolean exhaustedShortPage = false;
            while (more && scanned < batchLimit) {
                final List<Screenshot> batch = screenshotRepository.findPageWithoutBlurhash(cursorId, PageRequest.of(0, pageSize));
                if (batch.isEmpty()) {
                    if (cursorId > 0L) {
                        ingestStateRepository.upsert(CURSOR_ID, 0L, OffsetDateTime.now());
                    }
                    break;
                }
                int processedInPage = 0;
                for (Screenshot screenshot : batch) {
                    if (scanned >= batchLimit) {
                        break;
                    }
                    scanned++;
                    processedInPage++;
                    cursorId = screenshot.getId();
                    ingestStateRepository.upsert(CURSOR_ID, cursorId, OffsetDateTime.now());
                    if (screenshot.getAppId() != null) {
                        processedAppIds.add(screenshot.getAppId().getAppId());
                    }
                    final Counters c = handleScreenshot(screenshot);
                    encoded += c.encoded;
                    failed += c.failed;
                }
                if (batch.size() < pageSize && processedInPage == batch.size()) {
                    if (cursorId > 0L) {
                        ingestStateRepository.upsert(CURSOR_ID, 0L, OffsetDateTime.now());
                    }
                    exhaustedShortPage = true;
                    break;
                }
                more = (batch.size() == pageSize) && scanned < batchLimit;
            }
            if (scanned >= batchLimit && !exhaustedShortPage) {
                log.info("BlurhashScreenshotsJob batch limit reached ({}); remaining work deferred to next run", batchLimit);
            }
        } finally {
            final long ms = (System.nanoTime() - start) / 1_000_000L;
            log.info("BlurhashScreenshotsJob finished scanned={} encoded={} failed={} batchLimit={} durationMs={}",
                    scanned, encoded, failed, batchLimit, ms);
            if (encoded > 0) {
                cacheEvictor.evictReviewGameState();
                for (final Long appId : processedAppIds) {
                    cacheEvictor.evictAppDetailEntry(appId);
                }
            }
        }
    }

    private Long toLong(Object obj) {
        try {
            if (obj instanceof Number) return ((Number) obj).longValue();
            if (obj instanceof String s) return Long.parseLong(s);
        } catch (Exception ignored) {
            log.trace("Could not parse long from: {}", obj);
        }
        return null;
    }

    private Counters handleScreenshot(Screenshot screenshot) {
        final Counters counters = new Counters();
        if (BlurhashJobSupport.needsEncode(screenshot.getBlurhashThumb(), screenshot.getPathThumbnail())) {
            counters.encoded += BlurhashJobSupport.encode(
                    () -> service.readAndEncode(screenshot.getPathThumbnail(), BlurhashService.Type.THUMBNAIL),
                    enc -> {
                        screenshot.setBlurhashThumb(enc.hash());
                        if (enc.dataUrl() != null) screenshot.setBlurdataThumb(enc.dataUrl());
                    },
                    () -> counters.failed++);
        }
        if (BlurhashJobSupport.needsEncode(screenshot.getBlurhashFull(), screenshot.getPathFull())) {
            counters.encoded += BlurhashJobSupport.encode(
                    () -> service.readAndEncode(screenshot.getPathFull(), BlurhashService.Type.FULL),
                    enc -> {
                        screenshot.setBlurhashFull(enc.hash());
                        if (enc.dataUrl() != null) screenshot.setBlurdataFull(enc.dataUrl());
                    },
                    () -> counters.failed++);
        }
        if (counters.encoded > 0) {
            screenshotRepository.save(screenshot);
        }
        return counters;
    }

    private static class Counters {
        int encoded;
        int failed;
    }
}
