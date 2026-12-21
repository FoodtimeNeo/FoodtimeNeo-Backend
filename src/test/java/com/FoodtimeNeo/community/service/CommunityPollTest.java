package com.FoodtimeNeo.community.service;

import com.FoodtimeNeo.common.exception.BusinessException;
import com.FoodtimeNeo.community.dto.CastPollVoteRequest;
import com.FoodtimeNeo.community.dto.CommunityPostResponse;
import com.FoodtimeNeo.community.dto.CreatePostRequest;
import com.FoodtimeNeo.community.mapper.CommunityStore;
import com.FoodtimeNeo.config.JacksonConfig;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.json.JsonMapper;
import java.util.List;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class CommunityPollTest {

    @Test
    void validatesPollQuestionOptionsCountAndDuplicates() {
        CommunityPollService.validatePoll(null);
        CommunityPollService.validatePoll(new CreatePostRequest.PollRequest(
                "今天中午吃哪家", List.of("学一瓦罐汤", "学苑牛肉面")));

        assertThatThrownBy(() -> CommunityPollService.validatePoll(
                new CreatePostRequest.PollRequest("   ", List.of("A", "B"))))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("投票主题");

        assertThatThrownBy(() -> CommunityPollService.validatePoll(
                new CreatePostRequest.PollRequest("主题", List.of("只有一个"))))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("2到6个");

        assertThatThrownBy(() -> CommunityPollService.validatePoll(
                new CreatePostRequest.PollRequest("主题", List.of("1", "2", "3", "4", "5", "6", "7"))))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("2到6个");

        assertThatThrownBy(() -> CommunityPollService.validatePoll(
                new CreatePostRequest.PollRequest("主题", List.of("同款", " 同款 "))))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo("POLL_OPTION_DUPLICATED");
    }

    @Test
    void voteRejectsInvisibleMissingOrDuplicateVotesAndReturnsResultsOnce() {
        CommunityStore store = mock(CommunityStore.class);
        CommunityActionRateLimiter limiter = mock(CommunityActionRateLimiter.class);
        CommunityPollService service = new CommunityPollService(store, limiter);
        UUID userId = UUID.randomUUID(), postId = UUID.randomUUID(),
                pollId = UUID.randomUUID(), optionId = UUID.randomUUID();

        when(store.postVisibleForComment(postId)).thenReturn(false);
        assertThatThrownBy(() -> service.vote(userId, postId, optionId, "127.0.0.1"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo("POST_NOT_FOUND");

        when(store.postVisibleForComment(postId)).thenReturn(true);
        when(store.lockPollForPost(postId)).thenReturn(pollId);
        when(store.pollOptionExists(pollId, optionId)).thenReturn(false);
        assertThatThrownBy(() -> service.vote(userId, postId, optionId, "127.0.0.1"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo("POLL_OPTION_NOT_FOUND");

        when(store.pollOptionExists(pollId, optionId)).thenReturn(true);
        when(store.votedOption(pollId, userId)).thenReturn(optionId);
        assertThatThrownBy(() -> service.vote(userId, postId, optionId, "127.0.0.1"))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> {
                    BusinessException ex = (BusinessException) e;
                    assertThat(ex.getCode()).isEqualTo("POLL_ALREADY_VOTED");
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                });

        when(store.votedOption(pollId, userId)).thenReturn(null);
        CommunityPostResponse.Poll expected = new CommunityPostResponse.Poll(
                pollId, "选哪家", 1, true, optionId,
                List.of(new CommunityPostResponse.PollOption(optionId, "一号窗口", 0, 1L, 100.0)));
        when(store.pollWithResults(pollId, optionId)).thenReturn(expected);
        CommunityPostResponse.Poll actual = service.vote(userId, postId, optionId, "127.0.0.1");
        verify(store).recordVote(pollId, optionId, userId);
        assertThat(actual).isEqualTo(expected);
    }

    @Test
    void strictDeserializationHandlesPollAndRejectsMalformedOptionId() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class))
                .withUserConfiguration(JacksonConfig.class)
                .run(context -> {
                    JsonMapper mapper = context.getBean(JsonMapper.class);
                    UUID reqId = UUID.randomUUID();
                    CreatePostRequest parsed = mapper.readValue(
                            "{\"title\":\" 投票贴 \",\"content\":\" 帮我选一下 \",\"clientRequestId\":\"" + reqId
                                    + "\",\"imageUrls\":[],\"poll\":{\"question\":\" 午饭吃啥 \",\"options\":[\" 拌面 \",\" 盖饭 \"]}}",
                            CreatePostRequest.class);
                    assertThat(parsed.title()).isEqualTo("投票贴");
                    assertThat(parsed.poll().question()).isEqualTo("午饭吃啥");
                    assertThat(parsed.poll().options()).containsExactly("拌面", "盖饭");

                    assertThatThrownBy(() -> mapper.readValue("{\"optionId\":\"\"}", CastPollVoteRequest.class))
                            .isInstanceOf(MismatchedInputException.class);
                });
    }
}
