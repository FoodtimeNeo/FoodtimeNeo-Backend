package com.FoodtimeNeo.api.user;

import com.FoodtimeNeo.auth.security.SessionAuthenticationService;
import com.FoodtimeNeo.common.api.ApiResponse;
import com.FoodtimeNeo.common.api.PageRequest;
import com.FoodtimeNeo.common.api.PageResponse;
import com.FoodtimeNeo.notice.NoticeDtos;
import com.FoodtimeNeo.notice.NoticeRolloutService;
import com.FoodtimeNeo.notice.NoticeService;
import com.FoodtimeNeo.user.entity.UserProfile;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/users/me/notices")
@SecurityRequirement(name = "sessionCookie")
public class MeNoticeController {
    private final NoticeService notices;
    private final NoticeRolloutService rollout;

    public MeNoticeController(NoticeService notices) {
        this(notices, null);
    }

    @Autowired
    public MeNoticeController(NoticeService notices, NoticeRolloutService rollout) {
        this.notices = notices;
        this.rollout = rollout;
    }

    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(summary = "公告 SSE 实时推送流", description = "建立单向 SSE 连接，接收分批推送、时间戳与即时撤回事件")
    public SseEmitter stream(HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("X-Accel-Buffering", "no");
        UserProfile user = (UserProfile) request.getAttribute(SessionAuthenticationService.CURRENT_USER);
        return rollout.openStream(user.id());
    }

    @GetMapping("/current-set")
    public ApiResponse<java.util.List<NoticeDtos.CurrentNoticeResponse>> currentSet(HttpServletRequest request) {
        UserProfile user=(UserProfile)request.getAttribute(SessionAuthenticationService.CURRENT_USER);
        return ApiResponse.success(notices.currentSet(user.id()));
    }

    @GetMapping("/unread-count")
    public ApiResponse<NoticeDtos.UnreadCountResponse> unreadCount(HttpServletRequest request) {
        UserProfile user = (UserProfile) request.getAttribute(SessionAuthenticationService.CURRENT_USER);
        return ApiResponse.success(notices.unreadCount(user.id()));
    }

    @GetMapping("/current")
    @Operation(summary = "登录时检查当前公告", description = "无配置或当前用户已选择不再显示时 data=null；不修改阅读状态")
    public ApiResponse<NoticeDtos.CurrentNoticeResponse> current(HttpServletRequest request) {
        UserProfile user = (UserProfile) request.getAttribute(SessionAuthenticationService.CURRENT_USER);
        return ApiResponse.success(notices.current(user.id()));
    }

    @PostMapping("/{id}/confirm")
    @Operation(summary = "确认阅读公告", description = "dontShowAgain 独立于已读；重复或较晚到达的普通确认不清除免弹选择")
    public ApiResponse<NoticeDtos.ConfirmNoticeResponse> confirm(@PathVariable UUID id,
            @Valid @RequestBody NoticeDtos.ConfirmNoticeRequest body, HttpServletRequest request) {
        UserProfile user = (UserProfile) request.getAttribute(SessionAuthenticationService.CURRENT_USER);
        return ApiResponse.success(notices.confirm(user.id(), id, body));
    }

    @GetMapping("/feed")
    @Operation(summary = "公告增量轮询", description = "items为seq大于since_seq的正序；unreadCount为该用户未读公告数；客户端保存最大seq下次传入")
    public ApiResponse<NoticeDtos.NoticeFeedResponse> feed(HttpServletRequest request,
            @RequestParam(defaultValue = "0") long since_seq,
            @RequestParam(defaultValue = "20") int limit) {
        UserProfile user = (UserProfile) request.getAttribute(SessionAuthenticationService.CURRENT_USER);
        return ApiResponse.success(notices.feed(user.id(), since_seq, limit));
    }

    @GetMapping
    @Operation(summary = "公告分页列表", description = "按发布时间倒序")
    public ApiResponse<PageResponse<NoticeDtos.NoticeResponse>> list(HttpServletRequest request,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int size) {
        UserProfile user = (UserProfile) request.getAttribute(SessionAuthenticationService.CURRENT_USER);
        return ApiResponse.success(notices.list(user.id(), new PageRequest(page, size)));
    }

    @PostMapping("/{id}/read")
    @Operation(summary = "标记公告已读", description = "幂等；重复调用返回成功")
    public ApiResponse<Void> markRead(@PathVariable UUID id, HttpServletRequest request) {
        UserProfile user = (UserProfile) request.getAttribute(SessionAuthenticationService.CURRENT_USER);
        notices.markRead(user.id(), id);
        return ApiResponse.success(null);
    }
}
