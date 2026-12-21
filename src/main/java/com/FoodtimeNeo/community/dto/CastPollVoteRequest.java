package com.FoodtimeNeo.community.dto;

import com.FoodtimeNeo.common.json.StrictJsonDeserializers;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.NotNull;
import tools.jackson.databind.annotation.JsonDeserialize;
import java.util.UUID;

@JsonIgnoreProperties(ignoreUnknown = true)
public record CastPollVoteRequest(
        @NotNull(message = "请选择投票选项")
        @JsonDeserialize(using = StrictJsonDeserializers.StrictUuid.class)
        UUID optionId) {
}
