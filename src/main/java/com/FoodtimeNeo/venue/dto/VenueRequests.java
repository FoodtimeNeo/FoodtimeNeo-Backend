package com.FoodtimeNeo.venue.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.util.UUID;

/** Request DTOs for dining hall and stall reviews. */
public final class VenueRequests {
    private VenueRequests() { }

    public record ReviewInput(
            @NotNull BigDecimal rating, @NotBlank String content, @NotNull UUID clientRequestId) { }

    public record ReplyInput(
            @NotBlank String content, UUID replyToId, @NotNull UUID clientRequestId) { }

    public record Reason(@NotBlank String reason) { }
}
