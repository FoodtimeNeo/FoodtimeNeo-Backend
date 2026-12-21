package com.FoodtimeNeo.community.edit;

import com.FoodtimeNeo.common.api.MediaReference;
import com.FoodtimeNeo.community.dto.CreatePostRequest;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import java.util.UUID;

/** Whole replacement of author-owned editable fields; repost source, creation time and approved polls are immutable. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record EditPostRequest(@NotNull @Min(1) Long expectedRevision, @NotNull UUID clientRequestId,
        @NotBlank @Size(max = 50) String title, @NotBlank @Size(max = 2000) String content,
        @NotNull @Size(max = 9) List<@NotBlank @Pattern(regexp = MediaReference.PATTERN) String> imageUrls,
        UUID dishId,
        @Valid CreatePostRequest.PollRequest poll) {
    public EditPostRequest {
        title = title == null ? null : title.strip();
        content = content == null ? null : content.strip();
        imageUrls = imageUrls == null ? null
                : java.util.Collections.unmodifiableList(new java.util.ArrayList<>(imageUrls));
    }

    public EditPostRequest(Long expectedRevision, UUID clientRequestId, String title, String content,
            List<String> imageUrls, UUID dishId) {
        this(expectedRevision, clientRequestId, title, content, imageUrls, dishId, null);
    }
}
