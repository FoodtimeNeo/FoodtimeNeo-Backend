package com.FoodtimeNeo.api.recommendation;

import com.FoodtimeNeo.auth.security.SessionAuthenticationService;
import com.FoodtimeNeo.common.api.ApiResponse;
import com.FoodtimeNeo.common.web.EndpointRateLimiter;
import com.FoodtimeNeo.recommendation.service.SmartDishRecommendationService;
import com.FoodtimeNeo.recommendation.dto.SmartDishRecommendRequest;
import com.FoodtimeNeo.recommendation.dto.SmartDishRecommendResponse;
import com.FoodtimeNeo.user.entity.UserProfile;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;

/** POST keeps transient coordinates and rich preference sets out of URLs and persistent catalog caches. */
@RestController
@RequestMapping("/api/v1/recommendations/dishes")
@Tag(name = "Recommendations", description = "高自由度精确选菜与推荐")
public class SmartDishRecommendationController {
    private final SmartDishRecommendationService recommender;
    private final EndpointRateLimiter limiter;

    public SmartDishRecommendationController(SmartDishRecommendationService recommender, EndpointRateLimiter limiter) {
        this.recommender = recommender;
        this.limiter = limiter;
    }

    @PostMapping("/query")
    @SecurityRequirement(name = "sessionCookie")
    @Operation(summary = "按预算与多维标签精确推荐菜品",
            description = "支持单份预算、多食堂、品类/肉类/做法/偏向多选、忌口排除、零命中智能近似放宽及换一道随机抽选")
    public ApiResponse<SmartDishRecommendResponse> query(
            @RequestBody(required = false) SmartDishRecommendRequest body,
            HttpServletRequest request) {
        var user = (UserProfile) request.getAttribute(SessionAuthenticationService.CURRENT_USER);
        String actor = user == null ? request.getRemoteAddr() : user.id().toString();
        limiter.check("smart-recommend", actor, request.getRemoteAddr(), 120, 600, Duration.ofMinutes(1));
        return ApiResponse.success(recommender.recommend(body));
    }
}
