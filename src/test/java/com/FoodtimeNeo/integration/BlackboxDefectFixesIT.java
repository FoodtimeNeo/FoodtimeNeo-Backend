package com.FoodtimeNeo.integration;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.imageio.ImageIO;
import static org.assertj.core.api.Assertions.assertThat;

/** End-to-end HTTP + DB verification for blackbox defect fixes B04, B05, B07, B08, B09, B12, B14, and B17. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class BlackboxDefectFixesIT extends IntegrationApiSupport {

    @Test
    void dishSubmissionEnforcesStrictTypesAndTrimsBeforeLengthValidation() throws Exception {
        Browser user = login(owner);
        String img = uploadPng(user);

        // B04: numeric / boolean text fields rejected
        assertThat(user.call("POST", "/api/v1/stalls/" + stall + "/submissions",
                Map.of("name", 12, "imageUrl", img)).statusCode()).isEqualTo(400);
        assertThat(user.call("POST", "/api/v1/stalls/" + stall + "/submissions",
                Map.of("name", true, "imageUrl", img)).statusCode()).isEqualTo(400);
        assertThat(user.call("POST", "/api/v1/stalls/" + stall + "/submissions",
                Map.of("name", "菜品", "description", 12, "imageUrl", img)).statusCode()).isEqualTo(400);

        // B05: string and empty-string price rejected
        assertThat(user.call("POST", "/api/v1/stalls/" + stall + "/submissions",
                Map.of("name", "菜品", "price", "12.30", "imageUrl", img)).statusCode()).isEqualTo(400);
        assertThat(user.call("POST", "/api/v1/stalls/" + stall + "/submissions",
                Map.of("name", "菜品", "price", "", "imageUrl", img)).statusCode()).isEqualTo(400);

        // B17: 120 chars wrapped with spaces succeeds and persists trimmed 120-char name
        String exact120 = "菜".repeat(120);
        var created = user.call("POST", "/api/v1/stalls/" + stall + "/submissions",
                Map.of("name", " " + exact120 + " ", "price", 12.30, "imageUrl", img));
        assertThat(created.statusCode()).isEqualTo(202);
        UUID id = UUID.fromString(body(created).path("data").path("id").asString());
        assertThat(jdbc.queryForObject("SELECT name FROM foodtime.dish_submissions WHERE id = ?", String.class, id))
                .isEqualTo(exact120);
    }

    @Test
    void moderationRejectsEmptyStatusOverlongReasonAndInvalidTypes() throws Exception {
        Browser user = login(owner), admin = login(account("admin"));
        String img = uploadPng(user);
        var created = user.call("POST", "/api/v1/stalls/" + stall + "/submissions",
                Map.of("name", "待审菜", "imageUrl", img));
        assertThat(created.statusCode()).isEqualTo(202);
        UUID id = UUID.fromString(body(created).path("data").path("id").asString());

        // B07: explicit empty status rejected, omitting status/type still works
        assertThat(admin.call("GET", "/api/v1/admin/moderation?type=dish&status=", null).statusCode()).isEqualTo(400);
        assertThat(admin.call("GET", "/api/v1/admin/moderation?type=dish", null).statusCode()).isEqualTo(200);
        assertThat(admin.call("GET", "/api/v1/admin/moderation", null).statusCode()).isEqualTo(200);

        // B04 & B05: non-string reason & string price rejected; item stays pending
        assertThat(admin.call("POST", "/api/v1/admin/moderation/dish/" + id,
                Map.of("action", "reject", "reason", 12)).statusCode()).isEqualTo(400);
        assertThat(admin.call("POST", "/api/v1/admin/moderation/dish/" + id,
                Map.of("action", "approve", "price", "12.30")).statusCode()).isEqualTo(400);

        // B08: 501-char reason rejected; item stays pending; 500-char trimmed reason succeeds
        assertThat(admin.call("POST", "/api/v1/admin/moderation/dish/" + id,
                Map.of("action", "reject", "reason", "因".repeat(501))).statusCode()).isEqualTo(400);
        assertThat(jdbc.queryForObject("SELECT status FROM foodtime.dish_submissions WHERE id = ?", String.class, id))
                .isEqualTo("pending");
        assertThat(admin.call("POST", "/api/v1/admin/moderation/dish/" + id,
                Map.of("action", "reject", "reason", " " + "因".repeat(500) + " ")).statusCode()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT status FROM foodtime.dish_submissions WHERE id = ?", String.class, id))
                .isEqualTo("rejected");
    }

    @Test
    void reviewRejectsDecimalAndStringRatingsAndNonStringContent() throws Exception {
        Browser user = login(owner);

        // B09: decimals & numeric strings rejected
        assertThat(user.call("POST", dishPath("/reviews"), Map.of("rating", 3.5, "content", "味道好")).statusCode()).isEqualTo(400);
        assertThat(user.call("POST", dishPath("/reviews"), Map.of("rating", 4.0, "content", "味道好")).statusCode()).isEqualTo(400);
        assertThat(user.call("POST", dishPath("/reviews"), Map.of("rating", 5.01, "content", "味道好")).statusCode()).isEqualTo(400);
        assertThat(user.call("POST", dishPath("/reviews"), Map.of("rating", "5", "content", "味道好")).statusCode()).isEqualTo(400);

        // B04: numeric/boolean content rejected
        assertThat(user.call("POST", dishPath("/reviews"), Map.of("rating", 5, "content", 12)).statusCode()).isEqualTo(400);
        assertThat(user.call("POST", dishPath("/reviews"), Map.of("rating", 5, "content", true)).statusCode()).isEqualTo(400);

        // Valid integer rating succeeds
        assertThat(user.call("POST", dishPath("/reviews"), Map.of("rating", 5, "content", "味道好")).statusCode()).isEqualTo(202);
    }

    @Test
    void communityEnforcesStrictPostFieldsDishIdAndCursorSizeBounds() throws Exception {
        Browser user = login(owner);
        String img = uploadPng(user);

        // B04: non-string title/content rejected
        assertThat(user.call("POST", "/api/v1/community/posts",
                Map.of("title", 12, "content", "正文", "clientRequestId", UUID.randomUUID(), "imageUrls", List.of(img))).statusCode()).isEqualTo(400);
        assertThat(user.call("POST", "/api/v1/community/posts",
                Map.of("title", "标题", "content", true, "clientRequestId", UUID.randomUUID(), "imageUrls", List.of(img))).statusCode()).isEqualTo(400);

        // B12: empty string, bad UUID, nonexistent UUID dishId rejected
        var payload = new HashMap<String, Object>();
        payload.put("title", "标题");
        payload.put("content", "正文");
        payload.put("clientRequestId", UUID.randomUUID());
        payload.put("imageUrls", List.of(img));
        payload.put("dishId", "");
        assertThat(user.call("POST", "/api/v1/community/posts", payload).statusCode()).isEqualTo(400);
        payload.put("dishId", "bad");
        assertThat(user.call("POST", "/api/v1/community/posts", payload).statusCode()).isEqualTo(400);
        payload.put("dishId", UUID.randomUUID());
        assertThat(user.call("POST", "/api/v1/community/posts", payload).statusCode()).isEqualTo(404);

        // B14: feed/cursor size bounds [1, 50]
        assertThat(user.call("GET", "/api/v1/community/feed/cursor?size=-1", null).statusCode()).isEqualTo(400);
        assertThat(user.call("GET", "/api/v1/community/feed/cursor?size=0", null).statusCode()).isEqualTo(400);
        assertThat(user.call("GET", "/api/v1/community/feed/cursor?size=51", null).statusCode()).isEqualTo(400);
        assertThat(user.call("GET", "/api/v1/community/feed/cursor?size=1", null).statusCode()).isEqualTo(200);
        assertThat(user.call("GET", "/api/v1/community/feed/cursor?size=50", null).statusCode()).isEqualTo(200);
    }

    private String uploadPng(Browser browser) throws Exception {
        var out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB), "png", out);
        var upload = browser.upload(out.toByteArray());
        assertThat(upload.statusCode()).isEqualTo(201);
        return body(upload).path("data").path("imageUrl").asString();
    }
}
