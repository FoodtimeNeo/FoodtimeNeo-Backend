package com.FoodtimeNeo.recommendation.service;

import com.FoodtimeNeo.common.exception.BusinessException;
import com.FoodtimeNeo.recommendation.service.SmartDishRecommendationEngine.Candidate;
import com.FoodtimeNeo.recommendation.dto.SmartDishRecommendRequest;
import com.FoodtimeNeo.recommendation.dto.SmartDishRecommendResponse;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;

class SmartDishRecommendationEngineTest {
    private final UUID hallA = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private final UUID hallB = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private final UUID stallA = UUID.fromString("00000000-0000-0000-0000-000000000011");
    private final UUID stallB = UUID.fromString("00000000-0000-0000-0000-000000000012");

    private Candidate dish(String name, String price, String unit, UUID hallId, String avg, long count,
            Double dist, List<String> tags) {
        return new Candidate(
                UUID.nameUUIDFromBytes(name.getBytes()),
                name,
                price == null ? null : new BigDecimal(price),
                unit,
                null,
                hallId.equals(hallA) ? stallA : stallB,
                hallId.equals(hallA) ? "一楼风味" : "二楼轻食",
                hallId,
                hallId.equals(hallA) ? "留园" : "明湖",
                avg == null ? null : new BigDecimal(avg),
                count,
                dist,
                tags);
    }

    @Test
    void enforcesSinglePortionBudgetIncludingZeroPriceAndExcludingWeightOrUnknown() {
        List<Candidate> all = List.of(
                dish("牛肉拉面", "12.00", "bowl", hallA, "4.6", 20, 120.0, List.of("noodle", "beef_lamb")),
                dish("香菇滑鸡饭", "14.50", "serving", hallA, "4.4", 15, 120.0, List.of("rice", "poultry", "steamed")),
                dish("免费例汤", "0.00", "bowl", hallA, "4.0", 3, 120.0, List.of("home_dish", "healthy")),
                dish("称重红烧肉", "6.80", "100g", hallA, "4.9", 50, 120.0, List.of("home_dish", "pork")),
                dish("未标价米线", null, "serving", hallA, "4.8", 40, 120.0, List.of("noodle")),
                dish("未标单位套餐", "11.00", "unspecified", hallA, "4.8", 40, 120.0, List.of("rice")),
                dish("超预算牛排", "28.00", "serving", hallA, "4.9", 40, 120.0, List.of("western", "beef_lamb"))
        );

        var query = SmartDishRecommendationEngine.normalize(new SmartDishRecommendRequest(
                List.of(hallA), null, new BigDecimal("15"), true, null,
                null, null, null, "price_asc", null, null, 10, 0L));

        SmartDishRecommendResponse res = SmartDishRecommendationEngine.recommend(all, query);
        assertThat(res.exactMode()).isTrue();
        assertThat(res.exactTotal()).isEqualTo(3);
        assertThat(res.items()).extracting(SmartDishRecommendResponse.RecommendedDish::name)
                .containsExactly("免费例汤", "牛肉拉面", "香菇滑鸡饭");
        assertThat(res.picked()).isNotNull();
        assertThat(res.picked().name()).isEqualTo("免费例汤");
    }

    @Test
    void matchesSameDimensionOrAndCrossDimensionAnd() {
        List<Candidate> all = List.of(
                dish("清蒸鸡胸肉饭", "15", "serving", hallA, "4.5", 10, null, List.of("rice", "poultry", "steamed", "healthy")),
                dish("清汤鸡丝面", "13", "bowl", hallA, "4.4", 8, null, List.of("noodle", "poultry", "stewed", "healthy")),
                dish("香辣炒面", "12", "serving", hallA, "4.7", 30, null, List.of("noodle", "pork", "stir_fried", "spicy")),
                dish("烤鸭腿饭", "16", "serving", hallA, "4.6", 20, null, List.of("rice", "poultry", "roasted"))
        );

        // (rice OR noodle) AND poultry AND (steamed OR stewed)
        var query = SmartDishRecommendationEngine.normalize(new SmartDishRecommendRequest(
                null, null, new BigDecimal("20"), true, null,
                List.of("rice", "noodle", "poultry", "steamed", "stewed"),
                null, null, "match", null, null, 10, 0L));

        SmartDishRecommendResponse res = SmartDishRecommendationEngine.recommend(all, query);
        assertThat(res.exactMode()).isTrue();
        assertThat(res.exactTotal()).isEqualTo(2);
        assertThat(res.items()).extracting(SmartDishRecommendResponse.RecommendedDish::name)
                .containsExactlyInAnyOrder("清蒸鸡胸肉饭", "清汤鸡丝面");
        assertThat(res.items().get(0).reasons()).anyMatch(r -> r.contains("命中："));
    }

    @Test
    void relaxedFallbackNeverViolatesExcludeTagsAndExplainsMissedRequirements() {
        List<Candidate> all = List.of(
                dish("麻辣香锅牛肉饭", "14", "serving", hallA, "4.9", 80, null, List.of("rice", "beef_lamb", "spicy")),
                dish("清炖牛腩饭", "18", "serving", hallA, "4.7", 30, null, List.of("rice", "beef_lamb", "stewed")),
                dish("水煮蔬菜面", "10", "bowl", hallB, "4.2", 5, null, List.of("noodle", "vegetarian", "healthy"))
        );

        // Wants hallA, <=15元, rice + beef_lamb, strictly EXCLUDE spicy
        var query = SmartDishRecommendationEngine.normalize(new SmartDishRecommendRequest(
                List.of(hallA), null, new BigDecimal("15"), true, null,
                List.of("rice", "beef_lamb"), List.of("spicy"),
                null, "match", null, null, 10, 0L));

        SmartDishRecommendResponse res = SmartDishRecommendationEngine.recommend(all, query);
        assertThat(res.exactMode()).isFalse();
        assertThat(res.exactTotal()).isZero();
        // Spicy dish must NEVER be returned even in relaxed fallback; hallB must not leak either.
        assertThat(res.items()).extracting(SmartDishRecommendResponse.RecommendedDish::name)
                .containsExactly("清炖牛腩饭");
        assertThat(res.items().get(0).missedRequirements()).anyMatch(m -> m.contains("超出预算"));
        assertThat(res.relaxedHints())
                .anyMatch(h -> h.contains("预算上限"))
                .anyMatch(h -> h.contains("忌口"));
    }

    @Test
    void spotlightSupportsExcludeDishIdsAndWrapsGracefullyWhenExhausted() {
        Candidate d1 = dish("A饭", "12", "serving", hallA, "4.8", 40, null, List.of("rice"));
        Candidate d2 = dish("B饭", "13", "serving", hallA, "4.6", 20, null, List.of("rice"));
        List<Candidate> all = List.of(d1, d2);

        var first = SmartDishRecommendationEngine.recommend(all, SmartDishRecommendationEngine.normalize(
                new SmartDishRecommendRequest(null, null, null, true, null, List.of("rice"), null, null, "match", null, null, 10, 1L)));
        assertThat(first.picked()).isNotNull();

        UUID firstId = first.picked().id();
        var second = SmartDishRecommendationEngine.recommend(all, SmartDishRecommendationEngine.normalize(
                new SmartDishRecommendRequest(null, null, null, true, null, List.of("rice"), null, List.of(firstId), "match", null, null, 10, 2L)));
        assertThat(second.picked()).isNotNull();
        assertThat(second.picked().id()).isNotEqualTo(firstId);

        // Excluding all exact matches wraps around rather than returning empty
        var wrapped = SmartDishRecommendationEngine.recommend(all, SmartDishRecommendationEngine.normalize(
                new SmartDishRecommendRequest(null, null, null, true, null, List.of("rice"), null, List.of(d1.id(), d2.id()), "match", null, null, 10, 3L)));
        assertThat(wrapped.exactMode()).isTrue();
        assertThat(wrapped.items()).hasSize(2);
        assertThat(wrapped.picked()).isNotNull();
    }

    @Test
    void rejectsContradictoryTagsUnknownSortAndDistanceWithoutLocation() {
        assertThatThrownBy(() -> SmartDishRecommendationEngine.normalize(new SmartDishRecommendRequest(
                null, null, null, null, null, List.of("spicy"), List.of("spicy"), null, null, null, null, null, null)))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getStatus().value()).isEqualTo(400));

        assertThatThrownBy(() -> SmartDishRecommendationEngine.normalize(new SmartDishRecommendRequest(
                null, null, null, null, null, null, null, null, "distance", null, null, null, null)))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getCode()).isEqualTo("LOCATION_REQUIRED"));

        assertThatThrownBy(() -> SmartDishRecommendationEngine.normalize(new SmartDishRecommendRequest(
                null, null, null, null, null, null, null, null, "bad_sort", null, null, null, null)))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getStatus().value()).isEqualTo(400));
    }
}
