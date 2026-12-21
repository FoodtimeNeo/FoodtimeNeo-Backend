package com.FoodtimeNeo.notice;

import com.FoodtimeNeo.config.properties.NoticeSseProperties;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** Manages per-user Server-Sent Events subscriptions for live notices, progressive rollout, and recalls. */
@Component
public class NoticeStreamHub {
    private static final Logger LOG = LoggerFactory.getLogger(NoticeStreamHub.class);

    private record Subscription(String id, SseEmitter emitter) { }

    private final NoticeSseProperties properties;
    private final JsonMapper json;
    private final Clock clock;
    private final ConcurrentHashMap<UUID, CopyOnWriteArrayList<Subscription>> subscribers = new ConcurrentHashMap<>();

    @Autowired
    public NoticeStreamHub(NoticeSseProperties properties, JsonMapper json, Clock clock) {
        this.properties = properties == null ? NoticeSseProperties.defaults() : properties;
        this.json = json == null ? JsonMapper.builder().build() : json;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public static NoticeStreamHub noop() {
        return new NoticeStreamHub(NoticeSseProperties.defaults(), JsonMapper.builder().build(), Clock.systemUTC());
    }

    public SseEmitter register(UUID userId, Object initialSnapshotPayload) {
        SseEmitter emitter = new SseEmitter(properties.timeoutMs());
        String subId = UUID.randomUUID().toString();
        Subscription sub = new Subscription(subId, emitter);
        CopyOnWriteArrayList<Subscription> list = subscribers.computeIfAbsent(userId, ignored -> new CopyOnWriteArrayList<>());
        while (list.size() >= properties.maxConnectionsPerUser() && !list.isEmpty()) {
            Subscription evicted = list.remove(0);
            completeQuietly(evicted.emitter());
        }
        list.add(sub);
        emitter.onCompletion(() -> remove(userId, sub));
        emitter.onTimeout(() -> {
            remove(userId, sub);
            completeQuietly(emitter);
        });
        emitter.onError(ignored -> remove(userId, sub));
        if (initialSnapshotPayload != null) {
            if (!send(emitter, "snapshot", subId, initialSnapshotPayload)) {
                remove(userId, sub);
                completeQuietly(emitter);
            }
        }
        return emitter;
    }

    public boolean hasSubscribers(UUID userId) {
        CopyOnWriteArrayList<Subscription> list = subscribers.get(userId);
        return list != null && !list.isEmpty();
    }

    public List<UUID> connectedUsers() {
        return subscribers.entrySet().stream()
                .filter(entry -> !entry.getValue().isEmpty())
                .map(Map.Entry::getKey)
                .sorted()
                .toList();
    }

    public int totalConnections() {
        return subscribers.values().stream().mapToInt(List::size).sum();
    }

    @PreDestroy
    public void shutdown() {
        for (Map.Entry<UUID, CopyOnWriteArrayList<Subscription>> entry : subscribers.entrySet()) {
            for (Subscription sub : new ArrayList<>(entry.getValue())) {
                completeQuietly(sub.emitter());
            }
        }
        subscribers.clear();
    }

    public void sendEvent(UUID userId, String eventName, String eventId, Object payload) {
        CopyOnWriteArrayList<Subscription> list = subscribers.get(userId);
        if (list == null || list.isEmpty()) return;
        String serialized = serialize(payload);
        if (serialized == null) return;
        for (Subscription sub : new ArrayList<>(list)) {
            if (!sendRaw(sub.emitter(), eventName, eventId, serialized)) {
                remove(userId, sub);
                completeQuietly(sub.emitter());
            }
        }
    }

    @Scheduled(fixedDelayString = "${app.notice.sse.heartbeat-ms:25000}")
    public void heartbeat() {
        if (subscribers.isEmpty()) return;
        Instant now = clock.instant();
        Map<String, Object> ping = Map.of("serverTime", now, "serverTimeMs", now.toEpochMilli());
        String serialized = serialize(ping);
        if (serialized == null) return;
        for (Map.Entry<UUID, CopyOnWriteArrayList<Subscription>> entry : subscribers.entrySet()) {
            UUID userId = entry.getKey();
            for (Subscription sub : new ArrayList<>(entry.getValue())) {
                if (!sendRaw(sub.emitter(), "ping", null, serialized)) {
                    remove(userId, sub);
                    completeQuietly(sub.emitter());
                }
            }
        }
    }

    private boolean send(SseEmitter emitter, String eventName, String eventId, Object payload) {
        String serialized = serialize(payload);
        return serialized != null && sendRaw(emitter, eventName, eventId, serialized);
    }

    private boolean sendRaw(SseEmitter emitter, String eventName, String eventId, String serializedJson) {
        try {
            SseEmitter.SseEventBuilder builder = SseEmitter.event().name(eventName).data(serializedJson);
            if (eventId != null && !eventId.isBlank()) builder.id(eventId);
            emitter.send(builder);
            return true;
        } catch (IOException | IllegalStateException failure) {
            LOG.debug("Notice SSE send failed ({}): {}", eventName, failure.getMessage());
            return false;
        }
    }

    private void remove(UUID userId, Subscription target) {
        subscribers.computeIfPresent(userId, (ignored, list) -> {
            list.removeIf(item -> item.id().equals(target.id()));
            return list.isEmpty() ? null : list;
        });
    }

    private String serialize(Object payload) {
        try {
            return json.writeValueAsString(payload);
        } catch (RuntimeException exception) {
            LOG.error("Failed to serialize notice SSE payload: {}", exception.getMessage());
            return null;
        }
    }

    private static void completeQuietly(SseEmitter emitter) {
        try {
            emitter.complete();
        } catch (RuntimeException ignored) {
            /* Already completed or disconnected. */
        }
    }

    public Map<String, Object> envelopeServerTime() {
        Instant now = clock.instant();
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("serverTime", now);
        map.put("serverTimeMs", now.toEpochMilli());
        return map;
    }
}
