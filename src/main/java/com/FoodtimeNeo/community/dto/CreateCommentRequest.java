package com.FoodtimeNeo.community.dto;

import com.FoodtimeNeo.common.json.StrictJsonDeserializers;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import tools.jackson.databind.annotation.JsonDeserialize;
import java.util.UUID;

@JsonIgnoreProperties(ignoreUnknown = true)
public record CreateCommentRequest(
        @NotNull @JsonDeserialize(using = StrictJsonDeserializers.StrictUuid.class) UUID clientRequestId,
        @JsonDeserialize(using = StrictJsonDeserializers.StrictUuid.class) UUID rootCommentId,
        @JsonDeserialize(using = StrictJsonDeserializers.StrictUuid.class) UUID replyToCommentId,
        @NotBlank
        @Size(min = 1, max = 500, message = "评论长度须在1到500字之间")
        @Schema(description = "评论正文，纯文本", maxLength = 500)
        String content) {

    public CreateCommentRequest {
        content = content == null ? null : content.strip();
    }
}
