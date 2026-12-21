package com.FoodtimeNeo.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Progressive notice rollout thresholds and bounds. */
@ConfigurationProperties(prefix = "app.notice.rollout")
public record NoticeRolloutProperties(
        boolean schedulingEnabled,
        int minBatchSize,
        int defaultBatchSize,
        int maxBatchSize,
        long minIntervalMs,
        long defaultIntervalMs,
        long maxIntervalMs,
        double mediumCpuThreshold,
        double highCpuThreshold,
        double mediumMemoryThreshold,
        double highMemoryThreshold
) {
    public NoticeRolloutProperties {
        if (minBatchSize < 1) minBatchSize = 5;
        if (defaultBatchSize < minBatchSize) defaultBatchSize = Math.max(minBatchSize, 30);
        if (maxBatchSize < defaultBatchSize) maxBatchSize = Math.max(defaultBatchSize, 100);
        if (minIntervalMs < 50) minIntervalMs = 200L;
        if (defaultIntervalMs < minIntervalMs) defaultIntervalMs = Math.max(minIntervalMs, 1000L);
        if (maxIntervalMs < defaultIntervalMs) maxIntervalMs = Math.max(defaultIntervalMs, 5000L);
        if (mediumCpuThreshold <= 0) mediumCpuThreshold = 0.45;
        if (highCpuThreshold <= mediumCpuThreshold) highCpuThreshold = Math.max(mediumCpuThreshold + 0.1, 0.75);
        if (mediumMemoryThreshold <= 0) mediumMemoryThreshold = 0.60;
        if (highMemoryThreshold <= mediumMemoryThreshold) highMemoryThreshold = Math.max(mediumMemoryThreshold + 0.1, 0.80);
    }

    public static NoticeRolloutProperties defaults() {
        return new NoticeRolloutProperties(true, 5, 30, 100, 200L, 1000L, 5000L, 0.45, 0.75, 0.60, 0.80);
    }
}
