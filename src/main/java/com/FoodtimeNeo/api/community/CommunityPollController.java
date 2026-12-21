package com.FoodtimeNeo.api.community;

import com.FoodtimeNeo.auth.security.SessionAuthenticationService;
import com.FoodtimeNeo.common.api.ApiResponse;
import com.FoodtimeNeo.community.dto.CastPollVoteRequest;
import com.FoodtimeNeo.community.dto.CommunityPostResponse;
import com.FoodtimeNeo.community.service.CommunityPollService;
import com.FoodtimeNeo.user.entity.UserProfile;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/community")
@SecurityRequirement(name = "sessionCookie")
public class CommunityPollController {
    private final CommunityPollService polls;

    public CommunityPollController(CommunityPollService polls) {
        this.polls = polls;
    }

    @PostMapping("/posts/{postId}/poll/vote")
    @Operation(summary = "对社区投票帖进行单选投票", description = "仅已通过且带投票的动态可投；每人每帖限投一次，投出后不可修改，投票后返回完整统计结果")
    public ApiResponse<CommunityPostResponse.Poll> votePoll(@PathVariable UUID postId,
            @Valid @RequestBody CastPollVoteRequest body, HttpServletRequest request) {
        UserProfile actor = (UserProfile) request.getAttribute(SessionAuthenticationService.CURRENT_USER);
        return ApiResponse.success(polls.vote(actor.id(), postId, body.optionId(), request.getRemoteAddr()));
    }
}
