package com.FoodtimeNeo.recommendation.dto;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public record SmartDishRecommendResponse(
        boolean exactMode,
        long exactTotal,
        int returnedCount,
        List<String> relaxedHints,
        RecommendedDish picked,
        List<RecommendedDish> items) {

    public SmartDishRecommendResponse {
        relaxedHints = relaxedHints == null ? List.of() : List.copyOf(relaxedHints);
        items = items == null ? List.of() : List.copyOf(items);
    }

    public record RecommendedDish(
            UUID id,
            String name,
            BigDecimal price,
            String priceUnit,
            String imageUrl,
            UUID stallId,
            String stallName,
            UUID diningHallId,
            String diningHallName,
            BigDecimal averageScore,
            long reviewCount,
            Double distanceMeters,
            List<String> tags,
            List<String> matchedTags,
            List<String> missedRequirements,
            List<String> reasons,
            double matchScore) {
        public RecommendedDish {
            tags = tags == null ? List.of() : List.copyOf(tags);
            matchedTags = matchedTags == null ? List.of() : List.copyOf(matchedTags);
            missedRequirements = missedRequirements == null ? List.of() : List.copyOf(missedRequirements);
            reasons = reasons == null ? List.of() : List.copyOf(reasons);
        }
    }
}
