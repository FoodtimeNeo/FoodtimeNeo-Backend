package com.FoodtimeNeo.common.web;

import java.util.UUID;

/** Best-effort tracker notified on each authenticated request. */
@FunctionalInterface
public interface UserPresenceTracker {
    void touch(UUID userId);
}
