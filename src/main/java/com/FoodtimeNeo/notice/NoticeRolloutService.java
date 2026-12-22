package com.FoodtimeNeo.notice;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Progressive batched SSE notice distributor + recall broadcaster adapted to live server load. */
@Service
public class NoticeRolloutService {
    private static final Duration RECALL_SNAPSHOT_WINDOW = Duration.ofDays(30);

    private final NoticeStore store;
    private final NoticeStreamHub hub;
    private final ServerPerformanceSampler sampler;
    private final Clock clock;

    @Autowired
    public NoticeRolloutService(NoticeStore store, NoticeStreamHub hub,
                                ServerPerformanceSampler sampler, Clock clock) {
        this.store = store;
        this.hub = hub;
        this.sampler = sampler;
        this.clock = clock;
    }

    public static NoticeRolloutService noop(NoticeStore store, Clock clock) {
        return new NoticeRolloutService(store, NoticeStreamHub.noop(),
                new ServerPerformanceSampler(com.FoodtimeNeo.config.properties.NoticeRolloutProperties.defaults()),
                clock);
    }

    @Transactional
    public SseEmitter openStream(UUID userId) {
        Instant now = clock.instant();
        store.announceDue(now);
        List<NoticeDtos.CurrentNoticeResponse> active = store.currentSet(userId, now);
        long unreadCount = store.unreadCount(userId, now);
        List<UUID> recalledIds = store.recentlyRecalledIds(now.minus(RECALL_SNAPSHOT_WINDOW), now);
        ServerPerformanceSampler.Metrics metrics = sampler.sample(hub.totalConnections() + 1);
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("activeNotices", active);
        snapshot.put("unreadCount", unreadCount);
        snapshot.put("recalledIds", recalledIds);
        snapshot.put("serverLoadLevel", metrics.loadLevel());
        snapshot.put("serverTime", now);
        snapshot.put("serverTimeMs", now.toEpochMilli());
        return hub.register(userId, snapshot);
    }

    /** Executes one progressive batch step for every due published notice that is still rolling out. */
    @Transactional
    public int dispatchDueBatches() {
        Instant now = clock.instant();
        store.announceDue(now);
        List<NoticeDtos.NoticeResponse> pending = store.dueRollouts(now, 10);
        if (pending.isEmpty()) return 0;

        int totalDelivered = 0;
        List<PendingDispatch> afterCommitEvents = new ArrayList<>();
        for (NoticeDtos.NoticeResponse notice : pending) {
            NoticeStore.RolloutCursor cursor = store.rolloutCursor(notice.id());
            if (cursor == null) continue;
            ServerPerformanceSampler.BatchPlan plan = sampler.plan(
                    hub.totalConnections(), cursor.batchSize(), cursor.intervalMs());
            int totalTargets = Math.max(cursor.totalTargets(), store.activeUserCount());
            List<UUID> batch = store.nextRolloutBatch(cursor.cursorUserId(), plan.batchSize());
            if (batch.isEmpty()) {
                store.advanceRollout(notice.id(), null, 0, totalTargets, null, now);
                continue;
            }
            UUID nextCursor = batch.get(batch.size() - 1);
            boolean reachedEnd = batch.size() < plan.batchSize()
                    || (cursor.dispatchedCount() + batch.size()) >= totalTargets
                    && store.nextRolloutBatch(nextCursor, 1).isEmpty();
            Instant nextAt = reachedEnd ? null : now.plusMillis(plan.intervalMs());
            Instant completedAt = reachedEnd ? now : null;
            store.advanceRollout(notice.id(), nextCursor, batch.size(), totalTargets, nextAt, completedAt);
            totalDelivered += batch.size();

            int newDispatchedCount = cursor.dispatchedCount() + batch.size();
            for (UUID userId : batch) {
                if (!hub.hasSubscribers(userId)) continue;
                boolean suppressed = store.isDontShowAgain(notice.id(), userId);
                long unread = store.unreadCount(userId, now);
                afterCommitEvents.add(new PendingDispatch(userId, notice, unread, suppressed,
                        newDispatchedCount, Math.max(totalTargets, newDispatchedCount),
                        plan.batchSize(), plan.metrics(), now));
            }
        }
        if (!afterCommitEvents.isEmpty()) {
            afterCommit(() -> {
                for (PendingDispatch event : afterCommitEvents) {
                    Map<String, Object> payload = new LinkedHashMap<>();
                    payload.put("notice", event.notice());
                    payload.put("unreadCount", event.unreadCount());
                    payload.put("suppressed", event.suppressed());
                    payload.put("dispatchedCount", event.dispatchedCount());
                    payload.put("totalTargets", event.totalTargets());
                    payload.put("batchSize", event.batchSize());
                    payload.put("serverLoadLevel", event.metrics().loadLevel());
                    payload.put("serverTime", event.at());
                    payload.put("serverTimeMs", event.at().toEpochMilli());
                    String eventId = event.notice().id() + ":" + event.notice().popupRevision() + ":" + event.dispatchedCount();
                    hub.sendEvent(event.userId(), "notice", eventId, payload);
                }
            });
        }
        return totalDelivered;
    }

    /** Immediately broadcasts recall cancellation so clients remove the notice and drop popups. */
    public void notifyRecall(UUID noticeId, Instant recalledAt) {
        List<UUID> users = hub.connectedUsers();
        if (users.isEmpty()) return;
        Instant at = recalledAt == null ? clock.instant() : recalledAt;
        ServerPerformanceSampler.BatchPlan plan = sampler.plan(users.size(), null, null);
        int batchSize = Math.max(10, plan.batchSize());
        Map<UUID, Long> unreadByUser = new LinkedHashMap<>();
        for (UUID userId : users) {
            unreadByUser.put(userId, store.unreadCount(userId, at));
        }
        afterCommit(() -> {
            for (int offset = 0; offset < users.size(); offset += batchSize) {
                List<UUID> slice = users.subList(offset, Math.min(users.size(), offset + batchSize));
                for (UUID userId : slice) {
                    Map<String, Object> payload = new LinkedHashMap<>();
                    payload.put("noticeId", noticeId);
                    payload.put("recalledAt", at);
                    payload.put("recalledAtMs", at.toEpochMilli());
                    payload.put("unreadCount", unreadByUser.getOrDefault(userId, 0L));
                    payload.put("serverTime", at);
                    payload.put("serverTimeMs", at.toEpochMilli());
                    hub.sendEvent(userId, "notice-recall", "recall:" + noticeId, payload);
                }
            }
        });
    }

    public ServerPerformanceSampler.Metrics serverMetrics() {
        return sampler.sample(hub.totalConnections());
    }

    private record PendingDispatch(UUID userId, NoticeDtos.NoticeResponse notice, long unreadCount,
                                   boolean suppressed, int dispatchedCount, int totalTargets, int batchSize,
                                   ServerPerformanceSampler.Metrics metrics, Instant at) { }

    private static void afterCommit(Runnable task) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() {
                    task.run();
                }
            });
        } else {
            task.run();
        }
    }

    @Component
    @ConditionalOnProperty(prefix = "app.notice.rollout", name = "scheduling-enabled", havingValue = "true", matchIfMissing = true)
    static class Scheduler {
        private final NoticeRolloutService rollout;

        Scheduler(NoticeRolloutService rollout) {
            this.rollout = rollout;
        }

        @Scheduled(fixedDelay = 1000)
        public void step() {
            rollout.dispatchDueBatches();
        }
    }
}
