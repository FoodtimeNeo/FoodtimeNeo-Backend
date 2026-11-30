package com.FoodtimeNeo.moderation.dto;
import com.FoodtimeNeo.common.json.StrictJsonDeserializers;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.*;
import tools.jackson.databind.annotation.JsonDeserialize;
import java.math.BigDecimal;

@JsonIgnoreProperties(ignoreUnknown = true)
public record ModerationRequest(@NotNull @Pattern(regexp = "approve|reject") String action,
        String reason,
        @DecimalMin("0") @Digits(integer = 8, fraction = 2)
        @JsonDeserialize(using = StrictJsonDeserializers.StrictBigDecimal.class) BigDecimal price,
        @Min(1) Long contentRevision) {
    public ModerationRequest(String action,String reason,BigDecimal price){this(action,reason,price,null);}
}
