package com.FoodtimeNeo.community.dto;

import java.util.UUID;

public record CommunityAuthorResponse(UUID id, String displayName, String avatarUrl, long followerCount, boolean blockedByMe) {
    public CommunityAuthorResponse(UUID id, String displayName, String avatarUrl) {
        this(id, displayName, avatarUrl, 0L, false);
    }
}
