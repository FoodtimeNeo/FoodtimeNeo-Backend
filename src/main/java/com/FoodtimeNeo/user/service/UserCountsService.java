package com.FoodtimeNeo.user.service;

import com.FoodtimeNeo.common.api.PageRequest;
import com.FoodtimeNeo.community.mapper.CommunityStore;
import com.FoodtimeNeo.dish.mapper.DishFavoriteMapper;
import com.FoodtimeNeo.message.DirectMessageService;
import com.FoodtimeNeo.message.MessageService;
import com.FoodtimeNeo.notice.NoticeService;
import com.FoodtimeNeo.review.service.PublishedReviewService;
import com.FoodtimeNeo.review.service.ReviewReplyService;
import com.FoodtimeNeo.user.dto.ProfileResponse;
import com.FoodtimeNeo.venue.VenueReviewService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.UUID;

/** Aggregates personal navigation and badge counters into one cacheable snapshot. */
@Service
public class UserCountsService {
    public record UserCountsResponse(
            long followingCount,
            long followerCount,
            long favoriteDishCount,
            long favoritePostCount,
            long myPostCount,
            long myReviewCount,
            long myVenueReviewCount,
            long myReplyCount,
            long unreadNoticeCount,
            long unreadMessageCount,
            long unreadDirectMessageCount,
            long totalUnreadCount,
            long generatedAtMs) {
    }

    private final ProfileService profiles;
    private final DishFavoriteMapper dishFavorites;
    private final CommunityStore community;
    private final PublishedReviewService dishReviews;
    private final VenueReviewService venueReviews;
    private final ReviewReplyService reviewReplies;
    private final NoticeService notices;
    private final MessageService messages;
    private final DirectMessageService directMessages;
    private final Clock clock;

    public UserCountsService(
            ProfileService profiles,
            DishFavoriteMapper dishFavorites,
            CommunityStore community,
            PublishedReviewService dishReviews,
            VenueReviewService venueReviews,
            ReviewReplyService reviewReplies,
            NoticeService notices,
            MessageService messages,
            DirectMessageService directMessages,
            Clock clock) {
        this.profiles = profiles;
        this.dishFavorites = dishFavorites;
        this.community = community;
        this.dishReviews = dishReviews;
        this.venueReviews = venueReviews;
        this.reviewReplies = reviewReplies;
        this.notices = notices;
        this.messages = messages;
        this.directMessages = directMessages;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ, readOnly = true)
    public UserCountsResponse current(UUID userId) {
        ProfileResponse profile = profiles.current(userId);
        PageRequest probe = new PageRequest(1, 1);
        long favoriteDishCount = dishFavorites.count(userId, null, false);
        long favoritePostCount = community.favoriteCount(userId, null, false);
        long myPostCount = community.mineCount(userId);
        long myReviewCount = dishReviews.mine(userId, probe).total();
        long myVenueReviewCount = venueReviews.personal(userId, null, false, probe).total();
        long myReplyCount = reviewReplies.mine(userId, probe).total();
        long unreadNotice = notices.unreadCount(userId).unreadCount();
        long unreadMessage = messages.unreadCount(userId).unreadCount();
        long unreadDirect = directMessages.unreadCount(userId).unreadCount();
        long totalUnread = unreadNotice + unreadMessage + unreadDirect;
        return new UserCountsResponse(
                profile.followingCount(),
                profile.followerCount(),
                favoriteDishCount,
                favoritePostCount,
                myPostCount,
                myReviewCount,
                myVenueReviewCount,
                myReplyCount,
                unreadNotice,
                unreadMessage,
                unreadDirect,
                totalUnread,
                clock.instant().toEpochMilli());
    }
}
