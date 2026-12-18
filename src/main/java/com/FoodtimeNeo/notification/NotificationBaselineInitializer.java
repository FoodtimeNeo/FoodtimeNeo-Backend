package com.FoodtimeNeo.notification;

import java.util.Set;
import java.util.UUID;

/** Materializes currently eligible visible notices for one user before reading notification events. */
@FunctionalInterface
public interface NotificationBaselineInitializer {
    Set<UUID> ensureVisible(UUID userId);
}
