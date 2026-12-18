package com.FoodtimeNeo.search.dto;

import com.FoodtimeNeo.catalog.cache.CacheBypassable;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** Location is transient request data. Never include this request in a persistent catalog cache. */
public record SearchRequest(String q, List<UUID> diningHallIds, BigDecimal minPrice,
        BigDecimal maxPrice, BigDecimal minRating, String sort, String type,
        Double latitude, Double longitude, UUID stallId, Integer page, Integer size,
        Integer previewSize, Boolean portionOnly, List<String> tags, List<String> excludeTags)
        implements CacheBypassable {
    @Override
    public boolean bypassCache() {
        return latitude != null || longitude != null || "distance".equals(sort);
    }
}
