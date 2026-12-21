package com.FoodtimeNeo.community.service;

import com.FoodtimeNeo.common.api.PageRequest;
import com.FoodtimeNeo.common.api.PageResponse;
import com.FoodtimeNeo.common.api.CursorPageResponse;
import com.FoodtimeNeo.common.exception.BusinessException;
import com.FoodtimeNeo.community.dto.CommunityPostResponse;
import com.FoodtimeNeo.community.dto.CommunityAuthorResponse;
import com.FoodtimeNeo.community.dto.CreatePostRequest;
import com.FoodtimeNeo.community.mapper.CommunityStore;
import com.FoodtimeNeo.media.service.ImageStorageService;
import com.FoodtimeNeo.safety.SafetyStore;
import com.FoodtimeNeo.submission.service.SubmissionRateLimiter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.validation.annotation.Validated;
import java.util.Map;
import java.util.UUID;
import java.nio.charset.StandardCharsets;

/**
 * Community posts: submit (pending) → AI instant triage → auto or human decision.
 * Reads only serve approved rows, except "mine" which shows the owner's own states.
 */
@Service
@Validated
public class CommunityPostService {
    private final CommunityStore posts;
    private final ImageStorageService images;
    private final SubmissionRateLimiter limiter;
    private final ApplicationEventPublisher events;
    private final boolean aiEnabled;
    private final CommunityNotificationService notifications;
    private final SafetyStore safety;

    public CommunityPostService(CommunityStore posts, ImageStorageService images,
                                SubmissionRateLimiter limiter, ApplicationEventPublisher events,
                                CommunityNotificationService notifications,
                                @org.springframework.beans.factory.annotation.Value("${app.ai.triage.enabled:false}") boolean aiEnabled) {
        this(posts, images, limiter, events, notifications, null, aiEnabled);
    }

    @Autowired
    public CommunityPostService(CommunityStore posts, ImageStorageService images,
                                SubmissionRateLimiter limiter, ApplicationEventPublisher events,
                                CommunityNotificationService notifications,
                                SafetyStore safety,
                                @org.springframework.beans.factory.annotation.Value("${app.ai.triage.enabled:false}") boolean aiEnabled) {
        this.posts = posts; this.images = images; this.limiter = limiter; this.events = events;
        this.notifications = notifications; this.safety = safety; this.aiEnabled=aiEnabled;
    }

    @Transactional
    public Map<String, UUID> submit(@NotNull UUID userId, @Valid CreatePostRequest body, String remoteAddress) {
        UUID previous=posts.request(userId,body.clientRequestId());
        if(previous!=null) return retry(previous,body);
        if(body.repostOfId()!=null && body.poll()!=null)
            throw new BusinessException("VALIDATION_ERROR","转发动态不支持添加投票",HttpStatus.BAD_REQUEST);
        CommunityPollService.validatePoll(body.poll());
        if(body.repostOfId()==null && body.poll()==null && body.imageUrls().isEmpty())
            throw new BusinessException("POST_IMAGES_REQUIRED","请添加1到9张图片",HttpStatus.BAD_REQUEST);
        if(new java.util.HashSet<>(body.imageUrls()).size()!=body.imageUrls().size())
            throw new BusinessException("IMAGE_DUPLICATED","请勿重复添加同一张图片",HttpStatus.BAD_REQUEST);
        limiter.check(userId, remoteAddress);
        var verified=body.imageUrls().stream().map(url->images.ownedImage(url,userId)).toList();
        if (body.repostOfId() != null && !posts.repostTargetVisible(body.repostOfId())) {
            throw new BusinessException("REPOST_TARGET_UNAVAILABLE", "转发的动态不存在或已不可见", HttpStatus.NOT_FOUND);
        }
        if (body.dishId() != null && !posts.lockVisibleDish(body.dishId())) {
            throw new BusinessException("DISH_NOT_FOUND", "关联菜品不存在或暂不可用", HttpStatus.NOT_FOUND);
        }
        UUID id = posts.create(userId,body,verified,aiEnabled);
        if(id==null) return retry(posts.request(userId,body.clientRequestId()),body);
        if(aiEnabled) events.publishEvent(new com.FoodtimeNeo.ai.service.SubmissionDiagnoseEvent("community-post", id));
        return Map.of("id", id);
    }

    private Map<String,UUID> retry(UUID id,CreatePostRequest body) {
        if(!posts.sameRequest(id,body)) throw new BusinessException("REQUEST_CONFLICT","请求编号已用于另一篇帖子",HttpStatus.CONFLICT);
        return Map.of("id",id);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CursorPageResponse<CommunityPostResponse> feedCursor(UUID viewerId, int size, String cursor,
                                                                 UUID authorId, boolean following, String query) {
        if (size < 1 || size > 50) {
            throw new BusinessException("VALIDATION_ERROR", "每页条数必须在1到50之间", HttpStatus.BAD_REQUEST);
        }
        String keyword = query.strip();
        if (keyword.length() > 50) {
            throw new BusinessException("VALIDATION_ERROR", "食记关键词最多50个字符", HttpStatus.BAD_REQUEST);
        }
        if (authorId != null) author(authorId, viewerId);
        String scope = authorId != null ? "author:" + authorId : following ? "following:" + viewerId : "feed";
        if (!keyword.isEmpty()) scope += ":" + UUID.nameUUIDFromBytes(keyword.getBytes(StandardCharsets.UTF_8));
        var rows = new java.util.ArrayList<>(posts.feedAfter(viewerId, size + 1,
                CommunityCursor.parse(cursor, scope), authorId, following, keyword));
        boolean more = rows.size() > size;
        if (more) rows.removeLast();
        String next = more ? new CommunityCursor(rows.getLast().createdAt(), rows.getLast().id()).encode(scope) : null;
        return new CursorPageResponse<>(rows, posts.feedCount(viewerId, authorId, following, keyword), more, next);
    }

    public CommunityAuthorResponse author(UUID id) {
        return author(id, null);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CommunityAuthorResponse author(UUID id, UUID viewerId) {
        var author = posts.author(id, viewerId);
        if (author == null) throw new BusinessException("AUTHOR_NOT_FOUND", "该作者不存在或暂不可见", HttpStatus.NOT_FOUND);
        if (viewerId != null && !viewerId.equals(id) && safety != null && safety.blockedBy(id, viewerId)) {
            throw new BusinessException("AUTHOR_BLOCKED", "该用户拒绝了你的访问", HttpStatus.FORBIDDEN);
        }
        return author;
    }

    @Transactional(readOnly = true)
    public PageResponse<CommunityPostResponse> feed(@NotNull UUID viewerId, @NotNull PageRequest page) {
        return PageResponse.of(posts.feed(viewerId, page.size(), page.offset()), posts.feedCount(), page);
    }

    @Transactional(readOnly = true)
    public CommunityPostResponse detail(@NotNull UUID id, @NotNull UUID viewerId) {
        CommunityPostResponse post = posts.find(id, viewerId);
        if (post == null || (!post.status().equals("approved") && !post.userId().equals(viewerId))) {
            throw new BusinessException("POST_NOT_FOUND", "动态不存在或暂不可见", HttpStatus.NOT_FOUND);
        }
        return post;
    }

    @Transactional(readOnly = true)
    public PageResponse<CommunityPostResponse> mine(@NotNull UUID userId, @NotNull PageRequest page) {
        return PageResponse.of(posts.mine(userId, page.size(), page.offset()), posts.mineCount(userId), page);
    }

    @Transactional
    public void delete(@NotNull UUID id, @NotNull UUID userId) {
        if (posts.deleteOwned(id, userId) == 0) {
            throw new BusinessException("POST_NOT_FOUND", "动态不存在或不属于你", HttpStatus.NOT_FOUND);
        }
        notifications.postRemoved(id);
    }
}
