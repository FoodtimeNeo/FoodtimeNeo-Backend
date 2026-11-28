package com.FoodtimeNeo.integration;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

import java.math.BigDecimal;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SmartDishRecommendationIT extends IntegrationApiSupport {

    @Test
    void listsCanonicalDishTagsAndRecommendsWithExactRelaxedAndAdminOverride() throws Exception {
        Browser admin = login(account("admin"));
        Browser student = login(owner);

        // 1. Tag catalog endpoint works with public catalog header
        var tagsResp = student.call("GET", "/api/v1/dishes/tags", null);
        assertThat(tagsResp.statusCode()).isEqualTo(200);
        assertThat(tagsResp.headers().firstValue("X-Foodtime-Public-Catalog")).contains("1");
        var tagList = body(tagsResp).path("data");
        assertThat(tagList.size()).isGreaterThanOrEqualTo(19);

        // 2. Admin creates dishes -> auto tags assigned and returned
        var createdHealthy = admin.call("POST", "/api/v1/admin/catalog/dishes", Map.of(
                "parentId", stall,
                "name", "清蒸鸡胸肉饭",
                "description", "少油低脂",
                "price", new BigDecimal("14.00"),
                "priceUnit", "serving"));
        assertThat(createdHealthy.statusCode()).isEqualTo(201);
        UUID healthyId = UUID.fromString(body(createdHealthy).path("data").path("id").asString());
        assertThat(body(createdHealthy).path("data").path("tagsCustomized").asBoolean()).isFalse();
        List<String> autoTags = new ArrayList<>();
        body(createdHealthy).path("data").path("tags").forEach(n -> autoTags.add(n.asString()));
        assertThat(autoTags).contains("rice", "poultry", "steamed", "healthy");

        var createdSpicy = admin.call("POST", "/api/v1/admin/catalog/dishes", Map.of(
                "parentId", stall,
                "name", "麻辣牛肉拌面",
                "price", new BigDecimal("13.00"),
                "priceUnit", "bowl"));
        assertThat(createdSpicy.statusCode()).isEqualTo(201);

        var createdExpensive = admin.call("POST", "/api/v1/admin/catalog/dishes", Map.of(
                "parentId", stall,
                "name", "黑椒烤牛排饭",
                "price", new BigDecimal("18.50"),
                "priceUnit", "serving"));
        assertThat(createdExpensive.statusCode()).isEqualTo(201);

        // 3. Dish detail exposes tags
        var detail = student.call("GET", "/api/v1/dishes/" + healthyId, null);
        assertThat(detail.statusCode()).isEqualTo(200);
        assertThat(body(detail).path("data").path("tags").toString()).contains("healthy");

        // 4. Exact smart recommendation with portionOnly + tags + excludeTags
        var exactResp = student.call("POST", "/api/v1/recommendations/dishes/query", Map.of(
                "diningHallIds", List.of(hall),
                "maxPrice", 15,
                "portionOnly", true,
                "includeTags", List.of("rice", "healthy"),
                "excludeTags", List.of("spicy"),
                "seed", 3));
        assertThat(exactResp.statusCode()).isEqualTo(200);
        var exactData = body(exactResp).path("data");
        assertThat(exactData.path("exactMode").asBoolean()).isTrue();
        assertThat(exactData.path("exactTotal").asInt()).isEqualTo(1);
        assertThat(exactData.path("picked").path("id").asString()).isEqualTo(healthyId.toString());

        // 5. Relaxed fallback when budget is tight (<=15 for beef_lamb while excluding spicy -> picks 18.50 beef steak rice, NEVER spicy noodle)
        var relaxedResp = student.call("POST", "/api/v1/recommendations/dishes/query", Map.of(
                "diningHallIds", List.of(hall),
                "maxPrice", 15,
                "portionOnly", true,
                "includeTags", List.of("beef_lamb"),
                "excludeTags", List.of("spicy")));
        assertThat(relaxedResp.statusCode()).isEqualTo(200);
        var relaxedData = body(relaxedResp).path("data");
        assertThat(relaxedData.path("exactMode").asBoolean()).isFalse();
        assertThat(relaxedData.path("relaxedHints").size()).isGreaterThan(0);
        assertThat(relaxedData.path("items").get(0).path("name").asString()).isEqualTo("黑椒烤牛排饭");
        assertThat(relaxedData.toString()).doesNotContain("麻辣牛肉拌面");

        // 6. Admin manual tag override persists across subsequent name updates and can reset to auto
        var overrideResp = admin.call("PUT", "/api/v1/admin/catalog/dishes/" + healthyId, Map.of(
                "name", "清蒸鸡胸肉饭",
                "price", new BigDecimal("14.00"),
                "priceUnit", "serving",
                "tags", List.of("western", "healthy")));
        assertThat(overrideResp.statusCode()).isEqualTo(200);
        assertThat(body(overrideResp).path("data").path("tagsCustomized").asBoolean()).isTrue();

        var renameResp = admin.call("PUT", "/api/v1/admin/catalog/dishes/" + healthyId, Map.of(
                "name", "香辣水煮鱼",
                "price", new BigDecimal("14.00"),
                "priceUnit", "serving"));
        assertThat(renameResp.statusCode()).isEqualTo(200);
        assertThat(body(renameResp).path("data").path("tags").toString()).contains("western").doesNotContain("spicy");

        var resetResp = admin.call("PUT", "/api/v1/admin/catalog/dishes/" + healthyId, Map.of(
                "name", "香辣水煮鱼",
                "price", new BigDecimal("14.00"),
                "priceUnit", "serving",
                "resetAutoTags", true));
        assertThat(resetResp.statusCode()).isEqualTo(200);
        assertThat(body(resetResp).path("data").path("tagsCustomized").asBoolean()).isFalse();
        assertThat(body(resetResp).path("data").path("tags").toString()).contains("spicy", "seafood");
    }
}
