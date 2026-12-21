package com.FoodtimeNeo.community.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Community post view: public feed only carries approved rows, the admin queue
 * and "mine" also expose pending/rejected ones with their AI verdict.
 * likedByMe/favoritedByMe are computed for the current user.
 */
public record CommunityPostResponse(UUID id, UUID userId, String userDisplayName, String content,
                                    List<String> imageUrls, long likeCount, long commentCount, int repostCount,
                                    UUID repostOfId, RepostPreview repost, boolean likedByMe, boolean favoritedByMe,
                                    String status, String reviewReason,
                                    String aiRiskLevel, BigDecimal aiConfidence, List<String> aiLabels,
                                    String aiReason, Instant aiCheckedAt, Instant createdAt,
                                    String title, String userAvatarUrl, List<PostImage> images,
                                    long favoriteCount, String reviewStage, String manualReviewReason,
                                    LinkedDish linkedDish, long viewCount, long contentRevision, Instant editedAt,
                                    Poll poll, boolean pollLocked) {
    public CommunityPostResponse(UUID id, UUID userId, String userDisplayName, String content,
                                 List<String> imageUrls, long likeCount, long commentCount, int repostCount,
                                 UUID repostOfId, RepostPreview repost, boolean likedByMe, boolean favoritedByMe,
                                 String status, String reviewReason,
                                 String aiRiskLevel, BigDecimal aiConfidence, List<String> aiLabels,
                                 String aiReason, Instant aiCheckedAt, Instant createdAt,
                                 String title, String userAvatarUrl, List<PostImage> images,
                                 long favoriteCount, String reviewStage, String manualReviewReason,
                                 LinkedDish linkedDish, long viewCount, long contentRevision, Instant editedAt) {
        this(id, userId, userDisplayName, content, imageUrls, likeCount, commentCount, repostCount, repostOfId, repost,
                likedByMe, favoritedByMe, status, reviewReason, aiRiskLevel, aiConfidence, aiLabels, aiReason,
                aiCheckedAt, createdAt, title, userAvatarUrl, images, favoriteCount, reviewStage, manualReviewReason,
                linkedDish, viewCount, contentRevision, editedAt, null, false);
    }

    public record PostImage(UUID id, String url, Integer width, Integer height, int sortOrder) { }
    public record RepostPreview(UUID id, String userDisplayName, String content) { }
    public record LinkedDish(UUID id, String name, UUID stallId, UUID diningHallId) { }
    public record PollOption(UUID id, String label, int sortOrder, Long voteCount, Double percentage) { }
    public record Poll(UUID id, String question, long totalVotes, boolean resultsVisible,
                       UUID myOptionId, List<PollOption> options) { }
}
