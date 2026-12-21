package com.FoodtimeNeo.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Server-Sent Events connection settings for live notice delivery. */
@ConfigurationProperties(prefix = "app.notice.sse")
public record NoticeSseProperties(
        long timeoutMs,
        long heartbeatMs,
        int maxConnectionsPerUser
) {
    public NoticeSseProperties {
        if (timeoutMs <= 0) timeoutMs = 1_800_000L;
        if (heartbeatMs <= 0) heartbeatMs = 25_000L;
        if (maxConnectionsPerUser <= 0) maxConnectionsPerUser = 10;
    }

    public static NoticeSseProperties defaults() {
        return new NoticeSseProperties(1_800_000L, 25_000L, 10);
    }
}
