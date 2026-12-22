package com.FoodtimeNeo.integration;

import com.FoodtimeNeo.notice.NoticeRolloutService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import tools.jackson.databind.JsonNode;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class NoticeSseAndRolloutIT extends IntegrationApiSupport {
    @Autowired private NoticeRolloutService rolloutService;

    @AfterEach
    void cleanupNotices() {
        jdbc.update("UPDATE foodtime.config SET notice_id = NULL WHERE id = 1");
        for (UUID user : users) {
            jdbc.update("DELETE FROM foodtime.notice_reads WHERE user_id = ?", user);
            jdbc.update("DELETE FROM foodtime.notices WHERE created_by = ?", user);
        }
    }

    @Test
    void progressiveRolloutPushesSseInBatchesAndRecallHidesEverywhere() throws Exception {
        Browser admin = login(account("superadmin"));
        Account third = account("user");
        SseStream s1 = openSse(owner);
        SseStream s2 = openSse(other);
        SseStream s3 = openSse(third);
        try {
            assertThat(s1.next("snapshot").event()).isEqualTo("snapshot");
            assertThat(s2.next("snapshot").event()).isEqualTo("snapshot");
            assertThat(s3.next("snapshot").event()).isEqualTo("snapshot");

            var health = body(admin.call("GET", "/api/v1/admin/notices/rollout-health", null)).path("data");
            assertThat(health.path("activeConnections").asInt()).isGreaterThanOrEqualTo(3);

            Map<String, Object> schedule = new HashMap<>();
            schedule.put("published", true);
            schedule.put("enabled", true);
            schedule.put("isUpdate", false);
            schedule.put("rolloutBatchSize", 1);
            schedule.put("rolloutIntervalMs", 100);
            var createdResp = admin.call("POST", "/api/v1/admin/notices/markdown",
                    Map.of("content", "# 分批与撤回测试\n\n请按时查看", "schedule", schedule));
            assertThat(createdResp.statusCode()).isEqualTo(201);
            JsonNode created = body(createdResp).path("data");
            String noticeId = created.path("id").asString();
            // Only Batch 1 (1 user) dispatched on initial publish when batchSize=1.
            assertThat(created.path("rollout").path("dispatchedCount").asInt()).isEqualTo(1);
            assertThat(created.path("rollout").path("state").asString()).isEqualTo("in_progress");

            // Advance remaining batches step-by-step past rolloutIntervalMs.
            int guard = 0;
            while (guard++ < 20) {
                var detail = body(admin.call("GET", "/api/v1/admin/notices/" + noticeId, null)).path("data");
                if ("completed".equals(detail.path("rollout").path("state").asString())) break;
                Thread.sleep(110L);
                rolloutService.dispatchDueBatches();
            }

            JsonNode finalDetail = body(admin.call("GET", "/api/v1/admin/notices/" + noticeId, null)).path("data");
            assertThat(finalDetail.path("rollout").path("state").asString()).isEqualTo("completed");
            assertThat(s1.next("notice").data().path("notice").path("id").asString()).isEqualTo(noticeId);
            assertThat(s2.next("notice").data().path("notice").path("id").asString()).isEqualTo(noticeId);
            assertThat(s3.next("notice").data().path("notice").path("id").asString()).isEqualTo(noticeId);

            // User1 dismisses with dontShowAgain=true; editing without refreshPopup preserves opt-out,
            // while editing with refreshPopup=true clears opt-out and pushes popupRevision=2.
            assertThat(s1.browser.call("POST", "/api/v1/users/me/notices/" + noticeId + "/confirm",
                    Map.of("dontShowAgain", true)).statusCode()).isEqualTo(200);
            assertThat(body(s1.browser.call("GET", "/api/v1/users/me/notices/current-set", null))
                    .path("data").toString()).doesNotContain(noticeId);

            Map<String, Object> keepOptOut = new HashMap<>(schedule);
            keepOptOut.put("refreshPopup", false);
            var keptResp = admin.call("PUT", "/api/v1/admin/notices/" + noticeId + "/markdown",
                    Map.of("content", "# 不刷新弹窗的修改\n\n仅改文字", "schedule", keepOptOut));
            assertThat(keptResp.statusCode()).isEqualTo(200);
            assertThat(body(keptResp).path("data").path("popupRevision").asLong()).isEqualTo(1L);
            for (int i = 0; i < 6; i++) {
                var detail = body(admin.call("GET", "/api/v1/admin/notices/" + noticeId, null)).path("data");
                if ("completed".equals(detail.path("rollout").path("state").asString())) break;
                Thread.sleep(110L);
                rolloutService.dispatchDueBatches();
            }
            assertThat(body(s1.browser.call("GET", "/api/v1/users/me/notices/current-set", null))
                    .path("data").toString()).doesNotContain(noticeId);
            SseFrame pushedRev1 = s1.next("notice");
            assertThat(pushedRev1.data().path("suppressed").asBoolean()).isTrue();

            Map<String, Object> forceRefresh = new HashMap<>(schedule);
            forceRefresh.put("refreshPopup", true);
            var refreshedResp = admin.call("PUT", "/api/v1/admin/notices/" + noticeId + "/markdown",
                    Map.of("content", "# 确认刷新弹窗\n\n已勾选不再弹出的用户也重新收到", "schedule", forceRefresh));
            assertThat(refreshedResp.statusCode()).isEqualTo(200);
            assertThat(body(refreshedResp).path("data").path("popupRevision").asLong()).isEqualTo(2L);
            for (int i = 0; i < 6; i++) {
                var detail = body(admin.call("GET", "/api/v1/admin/notices/" + noticeId, null)).path("data");
                if ("completed".equals(detail.path("rollout").path("state").asString())) break;
                Thread.sleep(110L);
                rolloutService.dispatchDueBatches();
            }
            SseFrame pushedRev2 = s1.next("notice");
            assertThat(pushedRev2.data().path("suppressed").asBoolean()).isFalse();
            assertThat(pushedRev2.data().path("notice").path("popupRevision").asLong()).isEqualTo(2L);
            assertThat(body(s1.browser.call("GET", "/api/v1/users/me/notices/current-set", null))
                    .path("data").toString()).contains(noticeId);

            // Recall immediately notifies connected clients and hides notice from all user endpoints.
            var recallResp = admin.call("POST", "/api/v1/admin/notices/" + noticeId + "/recall", Map.of());
            assertThat(recallResp.statusCode()).isEqualTo(200);
            assertThat(body(recallResp).path("data").path("status").asString()).isEqualTo("recalled");

            assertThat(s1.next("notice-recall").data().path("noticeId").asString()).isEqualTo(noticeId);
            assertThat(s2.next("notice-recall").data().path("noticeId").asString()).isEqualTo(noticeId);
            assertThat(s3.next("notice-recall").data().path("noticeId").asString()).isEqualTo(noticeId);

            // Confirm user endpoints no longer expose recalled notice, while admin list retains it.
            assertThat(body(s1.browser.call("GET", "/api/v1/users/me/notices?page=1&size=20", null))
                    .path("data").toString()).doesNotContain(noticeId);
            assertThat(body(s1.browser.call("GET", "/api/v1/users/me/notices/current-set", null))
                    .path("data").toString()).doesNotContain(noticeId);
            assertThat(body(s1.browser.call("GET", "/api/v1/users/me/notices/unread-count", null))
                    .path("data").path("unreadCount").asLong()).isZero();
            assertThat(s1.browser.call("POST", "/api/v1/users/me/notices/" + noticeId + "/read", Map.of())
                    .statusCode()).isEqualTo(404);
            assertThat(body(admin.call("GET", "/api/v1/admin/notices/" + noticeId, null))
                    .path("data").path("status").asString()).isEqualTo("recalled");
        } finally {
            s1.close();
            s2.close();
            s3.close();
        }
    }

    private SseStream openSse(Account account) throws Exception {
        CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        HttpClient client = HttpClient.newBuilder().cookieHandler(cookies).build();
        String csrf1 = body(sendJson(client, "GET", "/api/v1/auth/csrf", null, null))
                .path("data").path("token").asString();
        assertThat(sendJson(client, "POST", "/api/v1/auth/login",
                Map.of("account", account.email(), "password", PASSWORD), csrf1).statusCode()).isEqualTo(200);
        String csrf2 = body(sendJson(client, "GET", "/api/v1/auth/csrf", null, null))
                .path("data").path("token").asString();

        BlockingQueue<SseFrame> events = new LinkedBlockingQueue<>();
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/users/me/notices/stream"))
                .header("Accept", "text/event-stream")
                .GET()
                .build();
        HttpResponse<InputStream> response = client.send(req, HttpResponse.BodyHandlers.ofInputStream());
        assertThat(response.statusCode()).isEqualTo(200);
        InputStream stream = response.body();
        Thread readerThread = new Thread(() -> {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                String event = "message";
                StringBuilder data = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.isEmpty()) {
                        if (!data.isEmpty()) {
                            events.offer(new SseFrame(event, json.readTree(data.toString())));
                            data.setLength(0);
                            event = "message";
                        }
                    } else if (line.startsWith("event:")) {
                        event = line.substring(6).trim();
                    } else if (line.startsWith("data:")) {
                        if (!data.isEmpty()) data.append('\n');
                        data.append(line.substring(5).trim());
                    }
                }
            } catch (Exception ignored) {
                /* Stream closed cleanly on teardown. */
            }
        }, "test-sse-reader");
        readerThread.setDaemon(true);
        readerThread.start();
        return new SseStream(new CookieBrowser(client, csrf2), stream, events);
    }

    private HttpResponse<String> sendJson(HttpClient client, String method, String path, Object data, String csrf)
            throws Exception {
        var req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
        if (data != null) req.header("Content-Type", "application/json");
        if (csrf != null) req.header("X-CSRF-TOKEN", csrf);
        req.method(method, data == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(data)));
        return client.send(req.build(), HttpResponse.BodyHandlers.ofString());
    }

    private record SseFrame(String event, JsonNode data) { }

    private final class CookieBrowser {
        private final HttpClient client;
        private final String csrf;
        CookieBrowser(HttpClient client, String csrf) {
            this.client = client;
            this.csrf = csrf;
        }
        HttpResponse<String> call(String method, String path, Object data) throws Exception {
            return sendJson(client, method, path, data, csrf);
        }
    }

    private record SseStream(CookieBrowser browser, InputStream stream, BlockingQueue<SseFrame> events) {
        SseFrame next(String eventName) throws Exception {
            long deadline = System.currentTimeMillis() + 10_000L;
            while (System.currentTimeMillis() < deadline) {
                SseFrame frame = events.poll(Math.max(100L, deadline - System.currentTimeMillis()), TimeUnit.MILLISECONDS);
                if (frame != null && eventName.equals(frame.event())) return frame;
            }
            throw new AssertionError("Timed out waiting for SSE event=" + eventName + " at " + Instant.now());
        }
        void close() {
            try {
                stream.close();
            } catch (Exception ignored) {
                /* Best-effort close. */
            }
        }
    }
}
