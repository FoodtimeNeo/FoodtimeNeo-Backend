package com.FoodtimeNeo.integration;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class UserCountsIT extends IntegrationApiSupport {
    @Test
    void returnsAggregatedProfileCountsAndUpdatesAfterMutations() throws Exception {
        Browser user = login(owner);
        var beforeResp = user.call("GET", "/api/v1/users/me/profile/counts", null);
        assertThat(beforeResp.statusCode()).isEqualTo(200);
        var before = body(beforeResp).path("data");
        assertThat(before.path("followingCount").asLong()).isZero();
        assertThat(before.path("favoriteDishCount").asLong()).isZero();
        assertThat(before.path("myReviewCount").asLong()).isZero();

        user.csrf();
        assertThat(user.call("PUT", "/api/v1/users/me/dish-favorites/" + dish, null).statusCode()).isEqualTo(200);
        assertThat(user.call("PUT", "/api/v1/users/" + other.id() + "/follow", null).statusCode()).isEqualTo(200);
        assertThat(user.call("POST", "/api/v1/dishes/" + dish + "/reviews",
                Map.of("rating", 5, "content", "本地缓存计数验证美味好评")).statusCode()).isEqualTo(202);

        var afterResp = user.call("GET", "/api/v1/users/me/profile/counts", null);
        assertThat(afterResp.statusCode()).isEqualTo(200);
        var after = body(afterResp).path("data");
        assertThat(after.path("favoriteDishCount").asLong()).isEqualTo(1L);
        assertThat(after.path("followingCount").asLong()).isEqualTo(1L);
        assertThat(after.path("generatedAtMs").asLong()).isPositive();
    }
}
