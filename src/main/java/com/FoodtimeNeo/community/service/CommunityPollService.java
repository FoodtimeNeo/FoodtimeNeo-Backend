package com.FoodtimeNeo.community.service;

import com.FoodtimeNeo.common.exception.BusinessException;
import com.FoodtimeNeo.community.dto.CommunityPostResponse;
import com.FoodtimeNeo.community.dto.CreatePostRequest;
import com.FoodtimeNeo.community.mapper.CommunityStore;
import jakarta.validation.constraints.NotNull;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import java.util.HashSet;
import java.util.UUID;

/** Validates poll authoring rules and handles single-choice voting with irreversible lock-in. */
@Service
@Validated
public class CommunityPollService {
    private final CommunityStore store;
    private final CommunityActionRateLimiter limiter;

    public CommunityPollService(CommunityStore store, CommunityActionRateLimiter limiter) {
        this.store = store;
        this.limiter = limiter;
    }

    public static void validatePoll(CreatePostRequest.PollRequest poll) {
        if (poll == null) return;
        if (poll.question() == null || poll.question().isBlank() || poll.question().length() > 60) {
            throw new BusinessException("VALIDATION_ERROR", "投票主题须在1到60字之间", HttpStatus.BAD_REQUEST);
        }
        if (poll.options() == null || poll.options().size() < 2 || poll.options().size() > 6) {
            throw new BusinessException("VALIDATION_ERROR", "投票选项须为2到6个", HttpStatus.BAD_REQUEST);
        }
        var seen = new HashSet<String>();
        for (String option : poll.options()) {
            if (option == null || option.isBlank() || option.length() > 40) {
                throw new BusinessException("VALIDATION_ERROR", "单个投票选项须在1到40字之间", HttpStatus.BAD_REQUEST);
            }
            if (!seen.add(option)) {
                throw new BusinessException("POLL_OPTION_DUPLICATED", "投票选项不能重复", HttpStatus.BAD_REQUEST);
            }
        }
    }

    @Transactional
    public CommunityPostResponse.Poll vote(@NotNull UUID userId, @NotNull UUID postId, @NotNull UUID optionId,
            String remoteAddress) {
        limiter.check(userId, remoteAddress);
        if (!store.postVisibleForComment(postId)) {
            throw new BusinessException("POST_NOT_FOUND", "动态不存在或暂不可见", HttpStatus.NOT_FOUND);
        }
        UUID pollId = store.lockPollForPost(postId);
        if (pollId == null) {
            throw new BusinessException("POLL_NOT_FOUND", "该帖子未包含投票", HttpStatus.NOT_FOUND);
        }
        if (!store.pollOptionExists(pollId, optionId)) {
            throw new BusinessException("POLL_OPTION_NOT_FOUND", "投票选项不存在", HttpStatus.NOT_FOUND);
        }
        if (store.votedOption(pollId, userId) != null) {
            throw new BusinessException("POLL_ALREADY_VOTED", "你已经投过票，不能修改", HttpStatus.CONFLICT);
        }
        try {
            store.recordVote(pollId, optionId, userId);
        } catch (DuplicateKeyException duplicate) {
            throw new BusinessException("POLL_ALREADY_VOTED", "你已经投过票，不能修改", HttpStatus.CONFLICT);
        }
        return store.pollWithResults(pollId, optionId);
    }
}
