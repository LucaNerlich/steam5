package org.steam5.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.steam5.config.SteamAppsConfig;
import org.steam5.domain.IngestState;
import org.steam5.domain.SteamAppIndex;
import org.steam5.repository.IngestStateRepository;
import org.steam5.repository.SteamAppIndexRepository;

import java.io.IOException;
import java.time.OffsetDateTime;

/**
 * Shared paged keyset ingest over {@code steam_app_index} for the details and reviews fetchers:
 * API-key guard, cursor-at-end reset, page scan, and per-app cursor upsert.
 */
@Slf4j
final class AppIndexBatchIngest {

    @FunctionalInterface
    interface AppVisitor {
        /** Visits one app; returns true when it persisted data. Throwing aborts without advancing. */
        boolean visit(long appId) throws IOException;
    }

    @FunctionalInterface
    interface BatchSummary {
        void accept(long processed, long persisted);
    }

    /** The cursor the run started after plus its progress counters. */
    record RunResult(long startingAfter, long processed, long persisted) {
    }

    private AppIndexBatchIngest() {
    }

    static void requireApiKey(final SteamAppsConfig properties) {
        if (properties.getApiKey() == null || properties.getApiKey().isBlank()) {
            throw new IllegalStateException("STEAM_API_KEY must be configured");
        }
    }

    /**
     * Walks apps after the persisted cursor for {@code cursorId} up to {@code batchLimit},
     * resetting to 0 first when the cursor has reached/passed the last indexed app. Invokes
     * {@code afterBatch} in a finally block so callers can evict derived caches even when an
     * exception aborts the loop after some apps were processed.
     */
    static RunResult run(final String cursorId,
                         final SteamAppIndexRepository appIndexRepository,
                         final IngestStateRepository ingestStateRepository,
                         final int batchLimit,
                         final int pageSize,
                         final AppVisitor visitor,
                         final BatchSummary afterBatch) throws IOException {
        final long lastAppId = ingestStateRepository.findById(cursorId).map(IngestState::getLastAppId).orElse(0L);
        long effectiveLastAppId = lastAppId;
        if (effectiveLastAppId > 0) {
            final Page<SteamAppIndex> ahead = appIndexRepository.findByAppIdGreaterThan(
                    effectiveLastAppId, PageRequest.of(0, 1, Sort.by("appId").ascending()));
            if (ahead.isEmpty()) {
                log.info("Ingest cursor {} is at/after the last indexed appId; resetting to 0 for the next refresh pass", effectiveLastAppId);
                ingestStateRepository.upsert(cursorId, 0L, OffsetDateTime.now());
                effectiveLastAppId = 0L;
            }
        }
        log.info("Starting ingest for {} from appId > {} (batchLimit={})", cursorId, effectiveLastAppId, batchLimit);

        long processed = 0L;
        long persisted = 0L;
        Long cursor = effectiveLastAppId;
        boolean more = true;
        try {
            while (more && processed < batchLimit) {
                final Page<SteamAppIndex> page = appIndexRepository.findByAppIdGreaterThan(
                        cursor, PageRequest.of(0, pageSize, Sort.by("appId").ascending()));
                if (page.isEmpty()) {
                    break;
                }
                for (SteamAppIndex idx : page) {
                    if (processed >= batchLimit) {
                        break;
                    }
                    final Long appId = idx.getAppId();
                    if (appId == null) continue;
                    if (visitor.visit(appId)) {
                        persisted++;
                    }
                    ingestStateRepository.upsert(cursorId, appId, OffsetDateTime.now());
                    processed++;
                    cursor = appId;
                }
                more = page.hasNext() && processed < batchLimit;
            }
        } finally {
            afterBatch.accept(processed, persisted);
        }
        return new RunResult(effectiveLastAppId, processed, persisted);
    }
}
