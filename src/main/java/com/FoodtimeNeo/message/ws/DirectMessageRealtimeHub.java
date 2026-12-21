package com.FoodtimeNeo.message.ws;

import com.FoodtimeNeo.message.DirectMessageDtos;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** In-memory registry of authenticated direct-message WebSocket sessions keyed by user ID. */
@Component
public class DirectMessageRealtimeHub {
    private static final Logger LOG = LoggerFactory.getLogger(DirectMessageRealtimeHub.class);
    private static final int SEND_TIME_LIMIT_MS = 5_000;
    private static final int SEND_BUFFER_LIMIT_BYTES = 512 * 1024;
    private static final int MAX_SESSIONS_PER_USER = 10;

    private final JsonMapper json;
    private final Clock clock;
    private final ConcurrentHashMap<UUID, ConcurrentHashMap<String, WebSocketSession>> sessions = new ConcurrentHashMap<>();

    @Autowired
    public DirectMessageRealtimeHub(JsonMapper json, Clock clock) {
        this.json = json;
        this.clock = clock;
    }

    public static DirectMessageRealtimeHub noop() {
        return new DirectMessageRealtimeHub(JsonMapper.builder().build(), Clock.systemUTC());
    }

    public void register(UUID userId, WebSocketSession rawSession) {
        if (userId == null || rawSession == null) return;
        WebSocketSession wrapped = new ConcurrentWebSocketSessionDecorator(
                rawSession, SEND_TIME_LIMIT_MS, SEND_BUFFER_LIMIT_BYTES);
        ConcurrentHashMap<String, WebSocketSession> userSessions =
                sessions.computeIfAbsent(userId, ignored -> new ConcurrentHashMap<>());
        if (userSessions.size() >= MAX_SESSIONS_PER_USER) {
            userSessions.entrySet().stream().findFirst().ifPresent(oldest -> {
                if (userSessions.remove(oldest.getKey(), oldest.getValue())) {
                    closeQuietly(oldest.getValue());
                }
            });
        }
        userSessions.put(rawSession.getId(), wrapped);
    }

    public void unregister(UUID userId, String sessionId) {
        if (userId == null || sessionId == null) return;
        sessions.computeIfPresent(userId, (ignored, userSessions) -> {
            userSessions.remove(sessionId);
            return userSessions.isEmpty() ? null : userSessions;
        });
    }

    public int connectionCount() {
        return sessions.values().stream().mapToInt(Map::size).sum();
    }

    @PreDestroy
    public void shutdown() {
        for (Map.Entry<UUID, ConcurrentHashMap<String, WebSocketSession>> entry : sessions.entrySet()) {
            for (WebSocketSession session : entry.getValue().values()) {
                closeQuietly(session);
            }
        }
        sessions.clear();
    }

    public void sendConnected(WebSocketSession session, UUID userId, long unreadCount) {
        Instant now = clock.instant();
        Map<String, Object> frame = new LinkedHashMap<>();
        frame.put("type", "connected");
        frame.put("userId", userId);
        frame.put("unreadCount", unreadCount);
        frame.put("serverTime", now);
        frame.put("serverTimeMs", now.toEpochMilli());
        sendFrame(session, frame);
    }

    public void sendAck(WebSocketSession session, String clientRequestId, DirectMessageDtos.MessageResponse message) {
        Instant now = clock.instant();
        Map<String, Object> frame = new LinkedHashMap<>();
        frame.put("type", "ack");
        frame.put("clientRequestId", clientRequestId);
        frame.put("message", message);
        frame.put("serverTime", now);
        frame.put("serverTimeMs", now.toEpochMilli());
        sendFrame(session, frame);
    }

    public void sendPong(WebSocketSession session) {
        Instant now = clock.instant();
        Map<String, Object> frame = new LinkedHashMap<>();
        frame.put("type", "pong");
        frame.put("serverTime", now);
        frame.put("serverTimeMs", now.toEpochMilli());
        sendFrame(session, frame);
    }

    public void sendError(WebSocketSession session, String code, String message, String clientRequestId, long retryAfter) {
        Instant now = clock.instant();
        Map<String, Object> frame = new LinkedHashMap<>();
        frame.put("type", "error");
        frame.put("code", code);
        frame.put("message", message);
        if (clientRequestId != null && !clientRequestId.isBlank()) {
            frame.put("clientRequestId", clientRequestId);
        }
        if (retryAfter > 0) {
            frame.put("retryAfter", retryAfter);
        }
        frame.put("serverTime", now);
        frame.put("serverTimeMs", now.toEpochMilli());
        sendFrame(session, frame);
    }

    public void publishMessage(UUID senderId, UUID recipientId, DirectMessageDtos.MessageResponse message,
                               long recipientUnreadCount, long senderUnreadCount) {
        Instant now = clock.instant();
        Map<String, Object> messageFrame = new LinkedHashMap<>();
        messageFrame.put("type", "message");
        messageFrame.put("message", message);
        messageFrame.put("serverTime", now);
        messageFrame.put("serverTimeMs", now.toEpochMilli());
        broadcastToUser(senderId, messageFrame);
        broadcastToUser(recipientId, messageFrame);

        Map<String, Object> recipientUnread = new LinkedHashMap<>();
        recipientUnread.put("type", "unread");
        recipientUnread.put("unreadCount", recipientUnreadCount);
        recipientUnread.put("serverTime", now);
        recipientUnread.put("serverTimeMs", now.toEpochMilli());
        broadcastToUser(recipientId, recipientUnread);

        Map<String, Object> senderUnread = new LinkedHashMap<>();
        senderUnread.put("type", "unread");
        senderUnread.put("unreadCount", senderUnreadCount);
        senderUnread.put("serverTime", now);
        senderUnread.put("serverTimeMs", now.toEpochMilli());
        broadcastToUser(senderId, senderUnread);
    }

    public void publishRead(UUID readerId, UUID peerId, UUID conversationId, Instant readAt, long readerUnreadCount) {
        Instant at = readAt == null ? clock.instant() : readAt;
        Map<String, Object> readFrame = new LinkedHashMap<>();
        readFrame.put("type", "read");
        readFrame.put("conversationId", conversationId);
        readFrame.put("readerId", readerId);
        readFrame.put("readAt", at);
        readFrame.put("readAtMs", at.toEpochMilli());
        broadcastToUser(readerId, readFrame);
        broadcastToUser(peerId, readFrame);

        Map<String, Object> unreadFrame = new LinkedHashMap<>();
        unreadFrame.put("type", "unread");
        unreadFrame.put("unreadCount", readerUnreadCount);
        unreadFrame.put("serverTime", at);
        unreadFrame.put("serverTimeMs", at.toEpochMilli());
        broadcastToUser(readerId, unreadFrame);
    }

    private void broadcastToUser(UUID userId, Object payload) {
        if (userId == null) return;
        ConcurrentHashMap<String, WebSocketSession> userSessions = sessions.get(userId);
        if (userSessions == null || userSessions.isEmpty()) return;
        String serialized = serialize(payload);
        if (serialized == null) return;
        TextMessage frame = new TextMessage(serialized);
        for (Map.Entry<String, WebSocketSession> entry : userSessions.entrySet()) {
            WebSocketSession session = entry.getValue();
            if (!session.isOpen()) {
                unregister(userId, entry.getKey());
                continue;
            }
            try {
                session.sendMessage(frame);
            } catch (IOException | IllegalStateException failure) {
                LOG.debug("Closing unreachable DM WebSocket session {} for {}: {}",
                        entry.getKey(), userId, failure.getMessage());
                unregister(userId, entry.getKey());
                closeQuietly(session);
            }
        }
    }

    private void sendFrame(WebSocketSession session, Object payload) {
        if (session == null || !session.isOpen()) return;
        String serialized = serialize(payload);
        if (serialized == null) return;
        try {
            session.sendMessage(new TextMessage(serialized));
        } catch (IOException | IllegalStateException failure) {
            LOG.debug("Failed to send DM WebSocket frame to {}: {}", session.getId(), failure.getMessage());
        }
    }

    private String serialize(Object payload) {
        try {
            return json.writeValueAsString(payload);
        } catch (RuntimeException exception) {
            LOG.error("Failed to serialize DM WebSocket payload: {}", exception.getMessage());
            return null;
        }
    }

    private static void closeQuietly(WebSocketSession session) {
        try {
            if (session.isOpen()) session.close();
        } catch (IOException ignored) {
            /* Best-effort close. */
        }
    }
}
