package com.FoodtimeNeo.dish.dto;

import com.FoodtimeNeo.dish.entity.DishDetail;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@Schema(description = "启用菜品的基础详情及所属档口、食堂")
public record DishDetailResponse(
        @Schema(format = "uuid") UUID id,
        @Schema(format = "uuid") UUID stallId,
        String stallName,
        @Schema(format = "uuid") UUID diningHallId,
        String diningHallName,
        String name,
        @Schema(description = "菜品简介，未设置时为null", nullable = true) String description,
        @Schema(description = "非负菜品价格，最多两位小数", implementation = Number.class, type = "number", minimum = "0") BigDecimal price,
        @Schema(description = "目录资料版本；纠错提交时作为 baseRevision") long revision,
        @Schema(description = "计价单位；unspecified 表示未注明", allowableValues = {"unspecified","serving","piece","bowl","jin","100g","kg"}) String priceUnit,
        @Schema(description = "结构化菜品标签代码列表") List<String> tags) {
    public DishDetailResponse {
        tags = tags == null ? List.of() : List.copyOf(tags);
    }
    public DishDetailResponse(UUID id, UUID stallId, String stallName, UUID diningHallId, String diningHallName,
            String name, String description, BigDecimal price, long revision, String priceUnit) {
        this(id, stallId, stallName, diningHallId, diningHallName, name, description, price, revision, priceUnit, List.of());
    }
    public static DishDetailResponse from(DishDetail dish) {
        return from(dish, List.of());
    }
    public static DishDetailResponse from(DishDetail dish, List<String> tags) {
        return new DishDetailResponse(dish.id(), dish.stallId(), dish.stallName(), dish.diningHallId(),
                dish.diningHallName(), dish.name(), dish.description(), dish.price(), dish.revision(), dish.priceUnit(), tags);
    }
}
