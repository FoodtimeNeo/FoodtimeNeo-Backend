package com.FoodtimeNeo.notice.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** 公告请求 DTO：时间统一用 Instant，校验用 jakarta validation。 */
public final class NoticeRequests {
    private NoticeRequests() { }

    public record ConfirmNoticeRequest(@NotNull Boolean dontShowAgain) { }

    public record Schedule(Instant publishedAt, Instant displayStartsAt, Instant displayEndsAt, LocalDate expiresOn,
                           boolean isUpdate, boolean published, boolean enabled) { }

    public record MarkdownRequest(@NotBlank @Size(max = 20000) String content, @Valid Schedule schedule) {
        public MarkdownRequest(String content) { this(content, null); }
    }

    public record SettingsRequest(UUID noticeId) { }

    @JsonIgnoreProperties(ignoreUnknown = true)
    @Schema(description = "新建公告")
    public record CreateNoticeRequest(
            @NotBlank(message = "标题不能为空")
            @Size(max = 200, message = "标题不能超过200个字符")
            @Schema(description = "公告标题", maxLength = 200)
            String title,
            @NotBlank(message = "正文不能为空")
            @Size(max = 20000, message = "正文不能超过20000个字符")
            @Schema(description = "公告正文", maxLength = 20000)
            String body) { }

    @JsonIgnoreProperties(ignoreUnknown = true)
    @Schema(description = "编辑公告")
    public record UpdateNoticeRequest(
            @NotBlank(message = "标题不能为空")
            @Size(max = 200, message = "标题不能超过200个字符")
            @Schema(description = "公告标题", maxLength = 200)
            String title,
            @NotBlank(message = "正文不能为空")
            @Size(max = 20000, message = "正文不能超过20000个字符")
            @Schema(description = "公告正文", maxLength = 20000)
            String body) { }
}
