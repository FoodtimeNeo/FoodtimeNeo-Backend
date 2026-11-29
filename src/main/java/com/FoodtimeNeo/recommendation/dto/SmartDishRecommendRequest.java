package com.FoodtimeNeo.recommendation.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** High-freedom dish recommendation query; transient coordinates never enter public catalog caches. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SmartDishRecommendRequest(
        List<UUID> diningHallIds,
        BigDecimal minPrice,
        BigDecimal maxPrice,
        Boolean portionOnly,
        BigDecimal minRating,
        List<String> includeTags,
        List<String> excludeTags,
        List<UUID> excludeDishIds,
        String sort,
        Double latitude,
        Double longitude,
        Integer limit,
        Long seed) { }
