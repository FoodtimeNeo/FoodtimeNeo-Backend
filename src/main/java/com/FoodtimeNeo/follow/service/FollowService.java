package com.FoodtimeNeo.follow.service;

import com.FoodtimeNeo.common.api.PageRequest;
import com.FoodtimeNeo.common.api.PageResponse;
import com.FoodtimeNeo.common.exception.BusinessException;
import com.FoodtimeNeo.follow.FollowDtos.FollowStateResponse;
import com.FoodtimeNeo.follow.FollowDtos.FollowUserResponse;
import com.FoodtimeNeo.follow.mapper.FollowStore;
import com.FoodtimeNeo.safety.SafetyStore;
import com.FoodtimeNeo.user.entity.UserProfile;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/** Directed follow relation; lists are readable by any signed-in user, writes only affect the caller. */
@Service
public class FollowService {
    private final FollowStore store;
    private final FollowRateLimiter limiter;
    private final SafetyStore safety;

    public FollowService(FollowStore store, FollowRateLimiter limiter) {
        this(store, limiter, null);
    }

    @Autowired
    public FollowService(FollowStore store, FollowRateLimiter limiter, SafetyStore safety) {
        this.store = store;
        this.limiter = limiter;
        this.safety = safety;
    }

    @Transactional
    public FollowStateResponse follow(UserProfile actor, UUID target, String remoteAddress) {
        requireTarget(actor, target);
        requireNotBlocked(actor.id(), target, true);
        limiter.check(actor.id(), remoteAddress);
        store.follow(actor.id(), target);
        return new FollowStateResponse(true, store.followerCountVisible(target));
    }

    @Transactional
    public FollowStateResponse unfollow(UserProfile actor, UUID target, String remoteAddress) {
        requireTarget(actor, target);
        limiter.check(actor.id(), remoteAddress);
        store.unfollow(actor.id(), target);
        return new FollowStateResponse(false, store.followerCountVisible(target));
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ, readOnly = true)
    public FollowStateResponse status(UserProfile actor, UUID target) {
        requireTarget(actor, target);
        requireNotBlocked(actor.id(), target, false);
        return new FollowStateResponse(store.follows(actor.id(), target), store.followerCountVisible(target));
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ, readOnly = true)
    public PageResponse<FollowUserResponse> followers(UUID userId, UserProfile viewer, PageRequest page) {
        requireVisible(userId);
        return PageResponse.of(store.followers(userId, viewer.id(), page.size(), page.offset()),
                store.followerCountVisible(userId), page);
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ, readOnly = true)
    public PageResponse<FollowUserResponse> following(UUID userId, UserProfile viewer, PageRequest page) {
        requireVisible(userId);
        return PageResponse.of(store.following(userId, viewer.id(), page.size(), page.offset()),
                store.followingCountVisible(userId), page);
    }

    private void requireTarget(UserProfile actor, UUID target) {
        if (actor.id().equals(target)) {
            throw new BusinessException("CANNOT_FOLLOW_SELF", "不能关注自己", HttpStatus.BAD_REQUEST);
        }
        if (!store.targetActive(target)) {
            throw new BusinessException("USER_NOT_FOUND", "用户不存在或已停用", HttpStatus.NOT_FOUND);
        }
    }

    private void requireVisible(UUID userId) {
        if (!store.targetActive(userId)) {
            throw new BusinessException("USER_NOT_FOUND", "用户不存在或已停用", HttpStatus.NOT_FOUND);
        }
    }

    private void requireNotBlocked(UUID actor, UUID target, boolean checkActorBlockedTarget) {
        if (safety == null) return;
        if (safety.blockedBy(target, actor)) {
            throw new BusinessException("AUTHOR_BLOCKED", "该用户拒绝了你的访问", HttpStatus.FORBIDDEN);
        }
        if (checkActorBlockedTarget && safety.blockedBy(actor, target)) {
            throw new BusinessException("VALIDATION_ERROR", "你已拉黑该用户，请先解除拉黑后再关注", HttpStatus.BAD_REQUEST);
        }
    }
}
