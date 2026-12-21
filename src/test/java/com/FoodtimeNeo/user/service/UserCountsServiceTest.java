package com.FoodtimeNeo.user.service;

import com.FoodtimeNeo.common.api.PageRequest;
import com.FoodtimeNeo.common.api.PageResponse;
import com.FoodtimeNeo.community.mapper.CommunityStore;
import com.FoodtimeNeo.dish.mapper.DishFavoriteMapper;
import com.FoodtimeNeo.message.DirectMessageDtos;
import com.FoodtimeNeo.message.DirectMessageService;
import com.FoodtimeNeo.message.MessageDtos;
import com.FoodtimeNeo.message.MessageService;
import com.FoodtimeNeo.notice.NoticeDtos;
import com.FoodtimeNeo.notice.NoticeService;
import com.FoodtimeNeo.review.service.PublishedReviewService;
import com.FoodtimeNeo.review.service.ReviewReplyService;
import com.FoodtimeNeo.user.dto.ProfileResponse;
import com.FoodtimeNeo.venue.VenueReviewService;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class UserCountsServiceTest {
    @Test
    void aggregatesAllProfileAndInboxCountsFromExistingServices() {
        UUID userId = UUID.randomUUID();
        ProfileService profiles = mock(ProfileService.class);
        DishFavoriteMapper dishFavorites = mock(DishFavoriteMapper.class);
        CommunityStore community = mock(CommunityStore.class);
        PublishedReviewService dishReviews = mock(PublishedReviewService.class);
        VenueReviewService venueReviews = mock(VenueReviewService.class);
        ReviewReplyService reviewReplies = mock(ReviewReplyService.class);
        NoticeService notices = mock(NoticeService.class);
        MessageService messages = mock(MessageService.class);
        DirectMessageService directMessages = mock(DirectMessageService.class);

        when(profiles.current(userId)).thenReturn(new ProfileResponse(
                userId, "u@bjtu.edu.cn", "小饭", "user", null, 12L, 8L, "u@bjtu.edu.cn", true));
        when(dishFavorites.count(userId, null, false)).thenReturn(31L);
        when(community.favoriteCount(userId, null, false)).thenReturn(52L);
        when(community.mineCount(userId)).thenReturn(65L);
        when(dishReviews.mine(eq(userId), any(PageRequest.class)))
                .thenReturn(PageResponse.of(List.of(), 7L, new PageRequest(1, 1)));
        when(venueReviews.personal(eq(userId), eq(null), eq(false), any(PageRequest.class)))
                .thenReturn(PageResponse.of(List.of(), 43L, new PageRequest(1, 1)));
        when(reviewReplies.mine(eq(userId), any(PageRequest.class)))
                .thenReturn(PageResponse.of(List.of(), 9L, new PageRequest(1, 1)));
        when(notices.unreadCount(userId)).thenReturn(new NoticeDtos.UnreadCountResponse(2L));
        when(messages.unreadCount(userId)).thenReturn(new MessageDtos.UnreadCountResponse(3L));
        when(directMessages.unreadCount(userId)).thenReturn(new DirectMessageDtos.UnreadCountResponse(4L));

        Instant now = Instant.parse("2026-12-21T12:00:00Z");
        UserCountsService service = new UserCountsService(
                profiles, dishFavorites, community, dishReviews, venueReviews, reviewReplies,
                notices, messages, directMessages, Clock.fixed(now, ZoneOffset.UTC));

        UserCountsService.UserCountsResponse result = service.current(userId);
        assertThat(result.followingCount()).isEqualTo(12L);
        assertThat(result.followerCount()).isEqualTo(8L);
        assertThat(result.favoriteDishCount()).isEqualTo(31L);
        assertThat(result.favoritePostCount()).isEqualTo(52L);
        assertThat(result.myPostCount()).isEqualTo(65L);
        assertThat(result.myReviewCount()).isEqualTo(7L);
        assertThat(result.myVenueReviewCount()).isEqualTo(43L);
        assertThat(result.myReplyCount()).isEqualTo(9L);
        assertThat(result.unreadNoticeCount()).isEqualTo(2L);
        assertThat(result.unreadMessageCount()).isEqualTo(3L);
        assertThat(result.unreadDirectMessageCount()).isEqualTo(4L);
        assertThat(result.totalUnreadCount()).isEqualTo(9L);
        assertThat(result.generatedAtMs()).isEqualTo(now.toEpochMilli());
    }
}
