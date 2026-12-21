package com.FoodtimeNeo.api.user;

import com.FoodtimeNeo.auth.security.SessionAuthenticationService;
import com.FoodtimeNeo.common.api.ApiResponse;
import com.FoodtimeNeo.user.dto.ProfileResponse;
import com.FoodtimeNeo.user.dto.UpdateProfileRequest;
import com.FoodtimeNeo.user.entity.UserProfile;
import com.FoodtimeNeo.user.service.ProfileService;
import com.FoodtimeNeo.user.service.UserCountsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/users/me/profile")
@SecurityRequirement(name = "sessionCookie")
public class MyProfileController {
    private final ProfileService profiles;
    private final UserCountsService counts;

    public MyProfileController(ProfileService profiles) {
        this(profiles, null);
    }

    @Autowired
    public MyProfileController(ProfileService profiles, UserCountsService counts) {
        this.profiles = profiles;
        this.counts = counts;
    }

    @GetMapping
    @Operation(summary = "当前用户个人资料", description = "用户ID来自校验后的会话；头像可为空，不允许指定其他用户")
    public ApiResponse<ProfileResponse> current(HttpServletRequest request) {
        UserProfile user = (UserProfile) request.getAttribute(SessionAuthenticationService.CURRENT_USER);
        return ApiResponse.success(profiles.current(user.id()));
    }

    @GetMapping("/counts")
    @Operation(summary = "当前用户各类计数汇总", description = "聚合返回关注/粉丝、想吃、帖子收藏、我的食记、点评、回复及未读消息计数，便于客户端本地长期缓存")
    public ApiResponse<UserCountsService.UserCountsResponse> counts(HttpServletRequest request) {
        UserProfile user = (UserProfile) request.getAttribute(SessionAuthenticationService.CURRENT_USER);
        if (counts == null) {
            ProfileResponse p = profiles.current(user.id());
            return ApiResponse.success(new UserCountsService.UserCountsResponse(
                    p.followingCount(), p.followerCount(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
                    System.currentTimeMillis()));
        }
        return ApiResponse.success(counts.current(user.id()));
    }
    @PutMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "修改当前用户昵称与头像", description = "用户ID来自校验后的会话；昵称必填，头像须为本人上传的同站图片引用，传null清除头像")
    public ApiResponse<ProfileResponse> update(@Valid @RequestBody UpdateProfileRequest body,
                                               HttpServletRequest request) {
        UserProfile user = (UserProfile) request.getAttribute(SessionAuthenticationService.CURRENT_USER);
        return ApiResponse.success(profiles.update(user.id(), body));
    }
}
