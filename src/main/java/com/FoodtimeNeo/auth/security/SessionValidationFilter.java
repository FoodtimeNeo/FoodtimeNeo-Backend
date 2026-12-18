package com.FoodtimeNeo.auth.security;

import com.FoodtimeNeo.common.exception.BusinessException;
import com.FoodtimeNeo.common.web.UserPresenceTracker;
import com.FoodtimeNeo.user.entity.UserProfile;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;
import com.FoodtimeNeo.common.web.SecurityErrorWriter;

/** Installed only inside SecurityFilterChain, after context loading and before CSRF/authorization. */
public class SessionValidationFilter extends OncePerRequestFilter {
    private final SessionAuthenticationService sessions;
    private final SecurityErrorWriter errors;
    private final UserPresenceTracker presence;
    public SessionValidationFilter(SessionAuthenticationService sessions, SecurityErrorWriter errors,
                                   UserPresenceTracker presence) {
        this.sessions = sessions;
        this.errors = errors;
        this.presence = presence;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof SessionPrincipal principal) {
            try {
                sessions.validate(principal, request);
                UserProfile user = (UserProfile) request.getAttribute(SessionAuthenticationService.CURRENT_USER);
                if (user != null) {
                    presence.touch(user.id());
                    if (principal.mode() == SessionMode.APPEAL_ONLY) {
                        request.setAttribute(AppealOnlyPolicy.RESTRICTED, true);
                        if (!AppealOnlyPolicy.allowed(request)) {
                            errors.write(response, 403, "RESTRICTED_SESSION",
                                    "停用账号仅可查看处理决定并提交申诉");
                            return;
                        }
                    }
                    if (VisitorPolicy.blocked(user, request)) {
                        errors.write(response, 403, "VISITOR_READ_ONLY",
                                "访客账号只能浏览，绑定学校邮箱后可发布内容");
                        return;
                    }
                }
            } catch (BusinessException exception) {
                SecurityContextHolder.clearContext();
                errors.write(response, exception.getStatus().value(), exception.getCode(), exception.getMessage());
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
