package com.FoodtimeNeo.community.dto;

/** Search projection for a community post with optional hall distance metadata. */
public record CommunityNoteSearchHit(CommunityPostResponse post, Double distanceMeters, String diningHallName) { }
