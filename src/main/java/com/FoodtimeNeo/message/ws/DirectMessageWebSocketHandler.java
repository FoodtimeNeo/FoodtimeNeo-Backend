package com.FoodtimeNeo.message.ws;

import com.FoodtimeNeo.common.exception.BusinessException;
import com.FoodtimeNeo.common.exception.RateLimitedException;
import com.FoodtimeNeo.message.DirectMessageDtos;
import com.FoodtimeNeo.message.DirectMessageService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.UUID;

/** Bidirectional WebSocket handler for 1:1 direct messages (ping, send, read, real-time push). */
@Component
public class DirectMessageWebSocketHandler extends TextWebSocketHandler {
    private static final Logger LOG = LoggerFactory.getLogger(DirectMessageWebSocketHandler.class);

    private final DirectMessageService messages;
    private final DirectMessageRealtimeHub hub;
    private final JsonMapper json;

    public DirectMessageWebSocketHandler(DirectMessageService messages, DirectMessageRealtimeHub hub,
                                         JsonMapper json) {
        this.messages = messages;
        this.hub = hub;
        this.json = json;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        UUID userId = userId(session);
        if (userId == null) {
            closeUnauthorized(session);
            return;
        }
        hub.register(userId, session);
        long unread = messages.unreadCount(userId).unreadCount();
        hub.sendConnected(session, userId, unread);
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        UUID userId = userId(session);
        if (userId == null) {
            closeUnauthorized(session);
            return;
        }
        String role = String.valueOf(session.getAttributes()
                .getOrDefault(DirectMessageHandshakeInterceptor.ATTR_USER_ROLE, "user"));
        String remoteAddr = String.valueOf(session.getAttributes()
                .getOrDefault(DirectMessageHandshakeInterceptor.ATTR_REMOTE_ADDR, "0.0.0.0"));
        JsonNode root;
        try {
            root = json.readTree(message.getPayload());
        } catch (RuntimeException malformed) {
            hub.sendError(session, "VALIDATION_ERROR", "消息格式不合法", null, 0);
            return;
        }
        String type = root.path("type").asString("");
        String clientRequestIdRaw = root.path("clientRequestId").asString("");
        switch (type) {
            case "ping" -> hub.sendPong(session);
            case "send" -> handleSend(session, userId, role, remoteAddr, root, clientRequestIdRaw);
            case "read" -> handleRead(session, userId, root);
            default -> hub.sendError(session, "UNSUPPORTED_TYPE", "不支持的指令类型", clientRequestIdRaw, 0);
        }
    }

    private void handleSend(WebSocketSession session, UUID userId, String role, String remoteAddr,
                            JsonNode root, String clientRequestIdRaw) {
        if ("visitor".equals(role)) {
            hub.sendError(session, "VISITOR_READ_ONLY", "访客账号只能浏览，绑定学校邮箱后可发布内容",
                    clientRequestIdRaw, 0);
            return;
        }
        UUID conversationId = parseUuid(root.path("conversationId").asString(""));
        UUID clientRequestId = parseUuid(clientRequestIdRaw);
        String content = root.path("content").asString("");
        if (conversationId == null || clientRequestId == null) {
            hub.sendError(session, "VALIDATION_ERROR", "会话或请求编号不合法", clientRequestIdRaw, 0);
            return;
        }
        if (content.strip().isEmpty() || content.length() > 1000) {
            hub.sendError(session, "VALIDATION_ERROR", "消息长度需在1到1000字之间", clientRequestIdRaw, 0);
            return;
        }
        try {
            DirectMessageDtos.MessageResponse created = messages.send(
                    userId,
                    conversationId,
                    new DirectMessageDtos.SendMessageRequest(content, clientRequestId),
                    remoteAddr);
            hub.sendAck(session, clientRequestIdRaw, created);
        } catch (RateLimitedException limited) {
            hub.sendError(session, limited.getCode(), limited.getMessage(), clientRequestIdRaw, limited.getRetryAfter());
        } catch (BusinessException business) {
            hub.sendError(session, business.getCode(), business.getMessage(), clientRequestIdRaw, 0);
        } catch (RuntimeException unexpected) {
            LOG.warn("Unexpected error processing DM WebSocket send for {}: {}", userId, unexpected.getMessage());
            hub.sendError(session, "INTERNAL_ERROR", "发送失败，请重试", clientRequestIdRaw, 0);
        }
    }

    private void handleRead(WebSocketSession session, UUID userId, JsonNode root) {
        UUID conversationId = parseUuid(root.path("conversationId").asString(""));
        if (conversationId == null) {
            hub.sendError(session, "VALIDATION_ERROR", "会话编号不合法", null, 0);
            return;
        }
        try {
            messages.markRead(userId, conversationId);
        } catch (BusinessException business) {
            hub.sendError(session, business.getCode(), business.getMessage(), null, 0);
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        UUID userId = userId(session);
        hub.unregister(userId, session.getId());
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        UUID userId = userId(session);
        hub.unregister(userId, session.getId());
        LOG.debug("DM WebSocket transport error on session {}: {}", session.getId(), exception.getMessage());
    }

    private static UUID userId(WebSocketSession session) {
        Object value = session.getAttributes().get(DirectMessageHandshakeInterceptor.ATTR_USER_ID);
        return value instanceof UUID uuid ? uuid : null;
    }

    private static UUID parseUuid(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return UUID.fromString(raw.strip());
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private static void closeUnauthorized(WebSocketSession session) {
        try {
            if (session.isOpen()) session.close(CloseStatus.POLICY_VIOLATION);
        } catch (Exception ignored) {
            /* Best-effort close. */
        }
    }
}
