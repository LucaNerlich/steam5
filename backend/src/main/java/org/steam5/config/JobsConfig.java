package org.steam5.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Per-run batch limits for background ingest/maintenance jobs. Limits how much work
 * each scheduled execution performs so small VPS heaps are not exhausted in one pass.
 * Cursors in {@code ingest_state} resume on the next run.
 */
@Getter
@Setter
@Configuration
@ConfigurationProperties(prefix = "jobs")
public class JobsConfig {

    private BatchLimit steamAppList = new BatchLimit(1);
    private BatchLimit steamAppReviews = new BatchLimit(1000);
    private BatchLimit steamAppDetails = new BatchLimit(500);
    private BatchLimit blurhash = new BatchLimit(100);

    @Getter
    @Setter
    public static class BatchLimit {
        private int batchLimit;

        public BatchLimit() {
        }

        public BatchLimit(int batchLimit) {
            this.batchLimit = batchLimit;
        }
    }
}
