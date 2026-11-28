package com.FoodtimeNeo.api.dish;

import com.FoodtimeNeo.catalog.cache.PublicCatalog;
import com.FoodtimeNeo.common.api.ApiResponse;
import com.FoodtimeNeo.dish.tag.DishTag;
import com.FoodtimeNeo.dish.tag.DishTagService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/dishes/tags")
@Tag(name = "Dishes", description = "菜品多维标签词表")
public class DishTagController {
    private final DishTagService tags;

    public DishTagController(DishTagService tags) { this.tags = tags; }

    @GetMapping
    @PublicCatalog
    @SecurityRequirement(name = "sessionCookie")
    @Operation(summary = "获取菜品标签词表", description = "返回主食/品类、肉类/食材、做法与饮食偏向四个维度的规范标签列表")
    public ApiResponse<List<DishTag>> list() {
        return ApiResponse.success(tags.listAll());
    }
}
