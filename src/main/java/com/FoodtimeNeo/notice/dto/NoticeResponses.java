package com.FoodtimeNeo.notice.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** 公告响应 DTO。 */
public final class NoticeResponses {
    private NoticeResponses() { }

    public record CurrentNoticeResponse(UUID id, String content, Instant createdTime,
                                        boolean isRead, boolean dontShowAgain, Instant publishedAt,
                                        Instant displayEndsAt, boolean isUpdate) {
        public CurrentNoticeResponse(UUID id, String content, Instant createdTime, boolean isRead, boolean dontShowAgain) {
            this(id, content, createdTime, isRead, dontShowAgain, createdTime, null, false);
        }
    }

    public record ConfirmNoticeResponse(boolean isRead, boolean dontShowAgain) { }

    public record SettingsResponse(UUID noticeId) { }

    public record UnreadCountResponse(long unreadCount) { }

    @Schema(description = "公告条目；seq 仅作兼容增量游标，id 才是身份标识")
    public record NoticeResponse(
            UUID id,
            String title,
            String body,
            Instant publishedAt,
            String content, Instant createdTime, Instant displayStartsAt, Instant displayEndsAt,
            LocalDate expiresOn, boolean isUpdate, boolean published, boolean enabled, long seq, String status) {
        public NoticeResponse(UUID id, String title, String body, Instant publishedAt, String content) {
            this(id, title, body, publishedAt, content, publishedAt, publishedAt, null, null, false, true, false, 0, "paused");
        }
        public NoticeResponse(UUID id, String title, String body, Instant publishedAt) {
            this(id, title, body, publishedAt, "# " + title + "\n\n" + body);
        }
    }

    @Schema(description = "增量轮询结果；items 为 seq 大于 sinceSeq 的正序，unreadCount 为该用户未读公告数")
    public record NoticeFeedResponse(
            List<NoticeResponse> items,
            long unreadCount) { }
}
