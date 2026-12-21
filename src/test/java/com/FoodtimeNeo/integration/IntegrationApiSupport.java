package com.FoodtimeNeo.integration;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.net.*;
import java.net.http.*;
import java.util.*;
import static org.assertj.core.api.Assertions.assertThat;

/** Real HTTP/cookies/CSRF, with independently owned users and catalog fixtures. */
// Local .env may enable real AI triage; the suite stays hermetic on these flags
// (AiTriageIT opts back in via its own dynamic properties, which take precedence).
@TestPropertySource(properties = {"app.participation.school-email-required=true", "app.ai.triage.enabled=false",
        "app.ai.triage.auto-approve-above=0.95", "app.ai.triage.auto-reject-above=0.9"})
abstract class IntegrationApiSupport {
    private static final String PREFIX = "foodtime:integration:api:" + UUID.randomUUID();
    // Never let destructive staging cleanup tests share a developer's configured upload directory.
    private static final java.nio.file.Path STORAGE = java.nio.file.Path.of(
            System.getProperty("java.io.tmpdir"), "foodtime-api-integration-" + UUID.randomUUID());
    protected static java.nio.file.Path integrationStorageDirectory() { return STORAGE; }
    static final String PASSWORD = "Foodtime2026!";
    @Value("${local.server.port}") protected int port;
    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected PasswordEncoder passwords;
    @Autowired private StringRedisTemplate redis;
    protected final JsonMapper json = JsonMapper.builder().build();
    protected final List<UUID> users = new ArrayList<>();
    protected final List<UUID> additionalHalls = new ArrayList<>();
    protected UUID hall, stall, dish;
    protected Account owner, other;
    protected record Account(UUID id, String email) { }

    @DynamicPropertySource
    static void namespaces(DynamicPropertyRegistry properties) {
        properties.add("app.storage.directory", () -> STORAGE.toString());
        properties.add("spring.session.redis.namespace", () -> PREFIX + ":sessions");
        properties.add("app.auth.redis-namespace", () -> PREFIX + ":limits");
        properties.add("app.auth.registration.redis-namespace", () -> PREFIX + ":registration");
        properties.add("app.review.actions.redis-namespace", () -> PREFIX + ":review-actions");
        properties.add("app.follow.actions.redis-namespace", () -> PREFIX + ":follow-actions");
    }

    @BeforeEach
    void fixtures() {
        owner = account("user"); other = account("user");
        hall = UUID.randomUUID(); stall = UUID.randomUUID(); dish = UUID.randomUUID();
        jdbc.update("INSERT INTO foodtime.dining_halls(id,name) VALUES (?, 'integration hall')", hall);
        jdbc.update("INSERT INTO foodtime.stalls(id,dining_hall_id,name) VALUES (?, ?, 'integration stall')", stall, hall);
        jdbc.update("INSERT INTO foodtime.dishes(id,stall_id,name,price) VALUES (?, ?, 'integration dish', 12.30)", dish, stall);
    }

    protected Account account(String role) {
        UUID id = UUID.randomUUID(); users.add(id);
        String email = Long.toUnsignedString(id.getMostSignificantBits()) + "@bjtu.edu.cn";
        jdbc.update("""
                INSERT INTO foodtime.users(id,email,password_hash,display_name,role,email_verified_at)
                VALUES (?, ?, ?, 'integration user', ?, now())
                """, id, email, passwords.encode(PASSWORD), role);
        return new Account(id, email);
    }

    @AfterEach
    void cleanFixtures() {
        for (UUID user : users) {
            jdbc.update("DELETE FROM foodtime.catalog_corrections WHERE submitter_id = ?", user);
            jdbc.update("DELETE FROM foodtime.content_moderation_logs WHERE dish_review_reply_id IN"
                    + " (SELECT c.id FROM foodtime.dish_review_replies c JOIN foodtime.dish_reviews r ON r.id=c.review_id WHERE c.user_id=? OR r.user_id=?)",user,user);
            jdbc.update("DELETE FROM foodtime.ai_moderation_results WHERE submission_type='dish-review-reply' AND submission_id IN"
                    + " (SELECT c.id FROM foodtime.dish_review_replies c JOIN foodtime.dish_reviews r ON r.id=c.review_id WHERE c.user_id=? OR r.user_id=?)",user,user);
            jdbc.update("DELETE FROM foodtime.dish_review_reply_likes WHERE user_id=? OR reply_id IN"
                    + " (SELECT c.id FROM foodtime.dish_review_replies c JOIN foodtime.dish_reviews r ON r.id=c.review_id WHERE c.user_id=? OR r.user_id=?)",user,user,user);
            jdbc.update("DELETE FROM foodtime.dish_review_likes WHERE user_id=? OR review_id IN"
                    + " (SELECT id FROM foodtime.dish_reviews WHERE user_id=?)",user,user);
            jdbc.update("DELETE FROM foodtime.content_moderation_logs WHERE moderator_user_id = ?", user);
            // AI auto-decisions log with a null moderator; drop those rows before their submissions.
            jdbc.update("DELETE FROM foodtime.content_moderation_logs WHERE review_submission_id IN"
                    + " (SELECT id FROM foodtime.dish_review_submissions WHERE user_id = ?)", user);
            jdbc.update("DELETE FROM foodtime.content_moderation_logs WHERE dish_image_id IN"
                    + " (SELECT id FROM foodtime.dish_images WHERE uploaded_by_user_id = ?)", user);
            jdbc.update("DELETE FROM foodtime.content_moderation_logs WHERE dish_submission_id IN"
                    + " (SELECT id FROM foodtime.dish_submissions WHERE submitted_by_user_id = ?)", user);
            jdbc.update("DELETE FROM foodtime.ai_moderation_results WHERE submission_type='dish' AND submission_id IN"
                    + " (SELECT id FROM foodtime.dish_submissions WHERE submitted_by_user_id = ?)", user);
            jdbc.update("DELETE FROM foodtime.ai_moderation_results WHERE submission_id IN"
                    + " (SELECT id FROM foodtime.dish_review_submissions WHERE user_id = ?)", user);
            jdbc.update("DELETE FROM foodtime.ai_moderation_results WHERE submission_type = 'photo' AND submission_id IN"
                    + " (SELECT id FROM foodtime.dish_images WHERE uploaded_by_user_id = ?)", user);
            // Community rows: logs and verdicts first, then content, then the user.
            jdbc.update("DELETE FROM foodtime.content_moderation_logs WHERE community_post_id IN"
                    + " (SELECT id FROM foodtime.community_posts WHERE user_id = ?)", user);
            jdbc.update("DELETE FROM foodtime.content_moderation_logs WHERE community_comment_id IN"
                    + " (SELECT id FROM foodtime.community_comments WHERE user_id = ?)", user);
            jdbc.update("DELETE FROM foodtime.ai_moderation_results WHERE submission_type = 'community-post' AND submission_id IN"
                    + " (SELECT id FROM foodtime.community_posts WHERE user_id = ?)", user);
            jdbc.update("DELETE FROM foodtime.ai_moderation_results WHERE submission_type = 'community-image' AND submission_id IN"
                    + " (SELECT i.id FROM foodtime.community_post_images i JOIN foodtime.community_posts p ON p.id = i.post_id WHERE p.user_id = ?)", user);
        }
        int removed;
        do {
            removed=0;
            for(UUID user:users) removed+=jdbc.update("DELETE FROM foodtime.dish_review_replies c WHERE"
                    + " (c.user_id=? OR c.review_id IN(SELECT id FROM foodtime.dish_reviews WHERE user_id=?))"
                    + " AND NOT EXISTS(SELECT 1 FROM foodtime.dish_review_replies child WHERE child.reply_to_id=c.id)",user,user);
        } while(removed>0);
        for (UUID user : users) {
            jdbc.update("DELETE FROM foodtime.dish_reviews WHERE user_id = ?", user);
            jdbc.update("DELETE FROM foodtime.dish_images WHERE uploaded_by_user_id = ?", user);
            jdbc.update("DELETE FROM foodtime.dish_review_submissions WHERE user_id = ?", user);
            jdbc.update("DELETE FROM foodtime.dish_submissions WHERE submitted_by_user_id = ?", user);
            jdbc.update("DELETE FROM foodtime.community_poll_votes WHERE user_id = ? OR poll_id IN (SELECT pl.id FROM foodtime.community_post_polls pl JOIN foodtime.community_posts p ON p.id = pl.post_id WHERE p.user_id = ?)", user, user);
            jdbc.update("DELETE FROM foodtime.community_post_likes WHERE user_id=? OR post_id IN(SELECT id FROM foodtime.community_posts WHERE user_id=?)",user,user);
            jdbc.update("DELETE FROM foodtime.community_comment_likes WHERE user_id=? OR comment_id IN(SELECT id FROM foodtime.community_comments WHERE user_id=?)",user,user);
            jdbc.update("DELETE FROM foodtime.community_favorites WHERE user_id = ?", user);

        }
        do {
            removed=0;
            for(UUID user:users)removed+=jdbc.update("DELETE FROM foodtime.community_comments c WHERE c.user_id=? AND NOT EXISTS(SELECT 1 FROM foodtime.community_comments child WHERE child.reply_to_comment_id=c.id OR child.root_comment_id=c.id)",user);
        }while(removed>0);
        // Reposts reference origin posts across users; drop all reposts before any origin.
        for (UUID user : users) {
            jdbc.update("DELETE FROM foodtime.community_posts WHERE user_id = ? AND repost_of_id IS NOT NULL", user);
        }
        for (UUID user : users) {
            jdbc.update("DELETE FROM foodtime.community_posts WHERE user_id = ?", user);
            jdbc.update("DELETE FROM foodtime.stall_submissions WHERE submitted_by_user_id = ?", user);
        }
        var ownedHalls = new ArrayList<>(additionalHalls); ownedHalls.add(hall);
        for (UUID hallId : ownedHalls) {
            jdbc.update("DELETE FROM foodtime.stall_images WHERE stall_id IN (SELECT id FROM foodtime.stalls WHERE dining_hall_id = ?)", hallId);
            jdbc.update("DELETE FROM foodtime.dishes WHERE stall_id IN (SELECT id FROM foodtime.stalls WHERE dining_hall_id = ?)", hallId);
            jdbc.update("DELETE FROM foodtime.stalls WHERE dining_hall_id = ?", hallId);
            jdbc.update("DELETE FROM foodtime.dining_halls WHERE id = ?", hallId);
        }
        for (UUID user : users) { jdbc.update("DELETE FROM foodtime.messages WHERE user_id = ?", user); }
        for (UUID user : users) {
            jdbc.update("DELETE FROM foodtime.conversations WHERE user_low = ? OR user_high = ?", user, user);
        }
        for (UUID user : users) { jdbc.update("DELETE FROM foodtime.users WHERE id = ?", user); }
        Set<String> keys = redis.keys(PREFIX + ":*");
        if (keys != null && !keys.isEmpty()) { redis.delete(keys); }
    }

    protected Browser login(Account account) throws Exception {
        Browser browser = new Browser(); browser.csrf();
        assertThat(browser.call("POST", "/api/v1/auth/login", Map.of("account", account.email(), "password", PASSWORD)).statusCode()).isEqualTo(200);
        browser.csrf(); return browser;
    }

    protected class Browser {
        private final HttpClient client = HttpClient.newBuilder()
                .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        private String token;
        void csrf() throws Exception {
            token = body(call("GET", "/api/v1/auth/csrf", null)).path("data").path("token").asString();
        }
        HttpResponse<String> call(String method, String path, Object data) throws Exception {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
            if (data != null) { request.header("Content-Type", "application/json"); }
            if (token != null) { request.header("X-CSRF-TOKEN", token); }
            request.method(method, data == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(data)));
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }

        HttpResponse<String> upload(byte[] image) throws Exception {
            return upload(image,"/uploads/images");
        }
        HttpResponse<String> upload(byte[] image,String uploadPath) throws Exception {
            return upload(image,uploadPath,true);
        }
        HttpResponse<String> upload(byte[] image,String uploadPath,boolean withCsrf) throws Exception {
            String boundary = "foodtime" + UUID.randomUUID();
            var payload = new java.io.ByteArrayOutputStream();
            payload.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"image.png\"\r\nContent-Type: image/png\r\n\r\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            payload.write(image);
            payload.write(("\r\n--" + boundary + "--\r\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1"+uploadPath))
                    .header("Content-Type", "multipart/form-data; boundary=" + boundary);
            if (withCsrf && token != null) request.header("X-CSRF-TOKEN", token);
            return client.send(request.POST(HttpRequest.BodyPublishers.ofByteArray(payload.toByteArray())).build(), HttpResponse.BodyHandlers.ofString());
        }

        HttpResponse<byte[]> image(String path) throws Exception {
            return client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
        }

        HttpResponse<byte[]> imageIfNoneMatch(String path, String etag) throws Exception {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).GET()
                    .header("If-None-Match", etag);
            if (token != null) { request.header("X-CSRF-TOKEN", token); }
            return client.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
        }
    }

    protected Map<String,Object> communityPost(Browser author,String content) throws Exception {
        var image=new java.awt.image.BufferedImage(3,5,java.awt.image.BufferedImage.TYPE_INT_RGB);
        var bytes=new java.io.ByteArrayOutputStream();javax.imageio.ImageIO.write(image,"png",bytes);
        var uploaded=author.upload(bytes.toByteArray());assertThat(uploaded.statusCode()).isEqualTo(201);
        return Map.of("title","食记", "content",content,"clientRequestId",UUID.randomUUID(),
                "imageUrls",List.of(body(uploaded).path("data").path("imageUrl").asString()));
    }

    protected JsonNode body(HttpResponse<String> response) { return json.readTree(response.body()); }
    protected String dishPath(String suffix) { return "/api/v1/dishes/" + dish + suffix; }
    protected UUID formal(Account account, int rating) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO foodtime.dish_reviews(id,dish_id,user_id,rating,content) VALUES (?, ?, ?, ?, 'published')",
                id, dish, account.id(), rating);
        return id;
    }
}
