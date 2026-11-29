package com.FoodtimeNeo.submission.dto;
import com.FoodtimeNeo.common.api.MediaReference;
import com.FoodtimeNeo.common.json.StrictJsonDeserializers;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.*;
import tools.jackson.databind.annotation.JsonDeserialize;
import java.math.BigDecimal;

@JsonIgnoreProperties(ignoreUnknown = true)
public record SubmitDishRequest(@NotBlank @Size(max = 120) String name,
        @Size(max = 500, message = "简介不能超过500字") String description,
        @DecimalMin("0") @Digits(integer = 8, fraction = 2)
        @JsonDeserialize(using = StrictJsonDeserializers.StrictBigDecimal.class) BigDecimal price,
        @NotBlank @Pattern(regexp = MediaReference.PATTERN, message = MediaReference.MESSAGE) String imageUrl) {
    public SubmitDishRequest {
        name = name == null ? null : name.strip();
        description = description == null ? null : description.strip();
    }
}
