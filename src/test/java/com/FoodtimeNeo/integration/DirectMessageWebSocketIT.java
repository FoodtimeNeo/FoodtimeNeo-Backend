package com.FoodtimeNeo.integration;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import tools.jackson.databind.JsonNode;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class DirectMessageWebSocketIT extends IntegrationApiSupport {

    @Test
    void anonymousWebSocketHandshakeIsRejected() {
        HttpClient anon = HttpClient.newHttpClient();
        assertThatThrownBy(() -> anon.newWebSocketBuilder()
                .buildAsync(URI.create("ws://127.0.0.1:" + port + "/api/v1/ws/direct-messages"),
                        new WebSocket.Listener() { })
                .get(10, TimeUnit.SECONDS))
                .isInstanceOf(Exception.class);
    }

    @Test
    void bidirectionalWebSocketDeliversMessagesWithTimestampsAndReadReceipts() throws Exception {
        WsClient author = connectWs(owner);
        WsClient friend = connectWs(other);
        try {
            assertThat(author.nextType("connected").path("userId").asString()).isEqualTo(owner.id().toString());
            assertThat(friend.nextType("connected").path("userId").asString()).isEqualTo(other.id().toString());

            var convResp = author.browser.call("POST", "/api/v1/users/me/conversations",
                    Map.of("userId", other.id()));
            assertThat(convResp.statusCode()).isEqualTo(200);
            UUID conversationId = UUID.fromString(body(convResp).path("data").path("id").asString());

            String reqId = UUID.randomUUID().toString();
            author.socket.sendText(json.writeValueAsString(Map.of(
                    "type", "send",
                    "conversationId", conversationId.toString(),
                    "content", "实时私信来了",
                    "clientRequestId", reqId)), true).get(5, TimeUnit.SECONDS);

            JsonNode ack = author.nextType("ack");
            assertThat(ack.path("clientRequestId").asString()).isEqualTo(reqId);
            assertThat(ack.path("message").path("content").asString()).isEqualTo("实时私信来了");
            assertThat(ack.path("message").path("sentAtMs").asLong()).isGreaterThan(0L);

            JsonNode incoming = friend.nextType("message");
            assertThat(incoming.path("message").path("content").asString()).isEqualTo("实时私信来了");
            assertThat(incoming.path("message").path("sentAtMs").asLong())
                    .isEqualTo(ack.path("message").path("sentAtMs").asLong());

            JsonNode unread = friend.nextType("unread");
            assertThat(unread.path("unreadCount").asLong()).isEqualTo(1L);

            friend.socket.sendText(json.writeValueAsString(Map.of(
                    "type", "read",
                    "conversationId", conversationId.toString())), true).get(5, TimeUnit.SECONDS);
            JsonNode cleared = friend.nextType("unread");
            assertThat(cleared.path("unreadCount").asLong()).isZero();
            assertThat(author.nextType("read").path("readerId").asString()).isEqualTo(other.id().toString());
        } finally {
            author.close();
            friend.close();
        }
    }

    @Test
    void visitorCanReceiveOverWebSocketButSendingIsRejectedAndBlockedUsersAreRejected() throws Exception {
        Account guestAccount = account("visitor");
        WsClient author = connectWs(owner);
        WsClient guest = connectWs(guestAccount);
        try {
            author.nextType("connected");
            guest.nextType("connected");

            UUID conv = UUID.fromString(body(author.browser.call("POST", "/api/v1/users/me/conversations",
                    Map.of("userId", guestAccount.id()))).path("data").path("id").asString());

            // Visitor send rejected via WS frame.
            String badReq = UUID.randomUUID().toString();
            guest.socket.sendText(json.writeValueAsString(Map.of(
                    "type", "send",
                    "conversationId", conv.toString(),
                    "content", "访客发消息",
                    "clientRequestId", badReq)), true).get(5, TimeUnit.SECONDS);
            JsonNode visitorErr = guest.nextType("error");
            assertThat(visitorErr.path("code").asString()).isEqualTo("VISITOR_READ_ONLY");
            assertThat(visitorErr.path("clientRequestId").asString()).isEqualTo(badReq);

            // HTTP fallback send still broadcasts to live WebSocket client.
            assertThat(author.browser.call("POST", "/api/v1/users/me/conversations/" + conv + "/messages",
                    Map.of("content", "欢迎加入", "clientRequestId", UUID.randomUUID())).statusCode()).isEqualTo(200);
            assertThat(guest.nextType("message").path("message").path("content").asString()).isEqualTo("欢迎加入");

            // Blocked user cannot send over WS.
            assertThat(guest.browser.call("PUT", "/api/v1/users/" + owner.id() + "/block", Map.of())
                    .statusCode()).isEqualTo(200);
            String blockedReq = UUID.randomUUID().toString();
            author.socket.sendText(json.writeValueAsString(Map.of(
                    "type", "send",
                    "conversationId", conv.toString(),
                    "content", "被拉黑",
                    "clientRequestId", blockedReq)), true).get(5, TimeUnit.SECONDS);
            assertThat(author.nextType("error").path("code").asString()).isEqualTo("DIRECT_MESSAGE_UNAVAILABLE");
        } finally {
            author.close();
            guest.close();
        }
    }

    private WsClient connectWs(Account account) throws Exception {
        CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        HttpClient client = HttpClient.newBuilder().cookieHandler(cookies).build();
        Browser browser = new Browser();
        // Reuse login helper flow over shared CookieManager for both HTTP & WebSocket.
        String csrfToken = loginWithCookies(client, account);
        BlockingQueue<JsonNode> frames = new LinkedBlockingQueue<>();
        StringBuilder buf = new StringBuilder();
        WebSocket socket = client.newWebSocketBuilder()
                .buildAsync(URI.create("ws://127.0.0.1:" + port + "/api/v1/ws/direct-messages"),
                        new WebSocket.Listener() {
                            @Override public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
                                buf.append(data);
                                if (last) {
                                    frames.offer(json.readTree(buf.toString()));
                                    buf.setLength(0);
                                }
                                ws.request(1);
                                return null;
                            }
                        })
                .get(10, TimeUnit.SECONDS);
        return new WsClient(new CookieBrowser(client, csrfToken), socket, frames);
    }

    private String loginWithCookies(HttpClient client, Account account) throws Exception {
        String csrf1 = body(sendJson(client, "GET", "/api/v1/auth/csrf", null, null))
                .path("data").path("token").asString();
        assertThat(sendJson(client, "POST", "/api/v1/auth/login",
                Map.of("account", account.email(), "password", PASSWORD), csrf1).statusCode()).isEqualTo(200);
        return body(sendJson(client, "GET", "/api/v1/auth/csrf", null, null))
                .path("data").path("token").asString();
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

    private record WsClient(CookieBrowser browser, WebSocket socket, BlockingQueue<JsonNode> frames) {
        JsonNode nextType(String expectedType) throws Exception {
            long deadline = System.currentTimeMillis() + 10_000L;
            while (System.currentTimeMillis() < deadline) {
                JsonNode node = frames.poll(Math.max(100L, deadline - System.currentTimeMillis()), TimeUnit.MILLISECONDS);
                if (node != null && expectedType.equals(node.path("type").asString())) {
                    return node;
                }
            }
            throw new AssertionError("Timed out waiting for WS frame type=" + expectedType);
        }
        void close() {
            try {
                socket.sendClose(WebSocket.NORMAL_CLOSURE, "done").get(2, TimeUnit.SECONDS);
            } catch (Exception ignored) {
                socket.abort();
            }
        }
    }
}
