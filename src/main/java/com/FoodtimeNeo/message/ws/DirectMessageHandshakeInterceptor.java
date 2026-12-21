package com.FoodtimeNeo.message.ws;

import com.FoodtimeNeo.auth.security.AppealOnlyPolicy;
import com.FoodtimeNeo.auth.security.SessionAuthenticationService;
import com.FoodtimeNeo.config.properties.CorsProperties;
import com.FoodtimeNeo.user.entity.UserProfile;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

import java.net.URI;
import java.util.Locale;
import java.util.Map;

/** Binds authenticated session attributes onto WebSocket sessions and verifies same-origin/CORS headers. */
@Component
public class DirectMessageHandshakeInterceptor implements HandshakeInterceptor {
    public static final String ATTR_USER_ID = "dm.userId";
    public static final String ATTR_USER_ROLE = "dm.userRole";
    public static final String ATTR_REMOTE_ADDR = "dm.remoteAddr";

    private final CorsProperties cors;

    public DirectMessageHandshakeInterceptor(CorsProperties cors) {
        this.cors = cors;
    }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler wsHandler, Map<String, Object> attributes) {
        if (!(request instanceof ServletServerHttpRequest servlet)) {
            response.setStatusCode(HttpStatus.BAD_REQUEST);
            return false;
        }
        HttpServletRequest http = servlet.getServletRequest();
        UserProfile user = (UserProfile) http.getAttribute(SessionAuthenticationService.CURRENT_USER);
        boolean restricted = Boolean.TRUE.equals(http.getAttribute(AppealOnlyPolicy.RESTRICTED));
        if (user == null || !"active".equals(user.status()) || restricted) {
            response.setStatusCode(user == null ? HttpStatus.UNAUTHORIZED : HttpStatus.FORBIDDEN);
            return false;
        }
        if (!originAllowed(http)) {
            response.setStatusCode(HttpStatus.FORBIDDEN);
            return false;
        }
        attributes.put(ATTR_USER_ID, user.id());
        attributes.put(ATTR_USER_ROLE, user.role());
        attributes.put(ATTR_REMOTE_ADDR, http.getRemoteAddr() == null ? "0.0.0.0" : http.getRemoteAddr());
        return true;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                               WebSocketHandler wsHandler, Exception exception) {
        /* No post-handshake mutation required. */
    }

    private boolean originAllowed(HttpServletRequest request) {
        String origin = request.getHeader(HttpHeaders.ORIGIN);
        if (origin == null || origin.isBlank()) {
            return true;
        }
        String normalizedOrigin = normalizeOrigin(origin);
        if (normalizedOrigin == null) {
            return false;
        }
        if (cors.allowedOrigins() != null) {
            for (String allowed : cors.allowedOrigins()) {
                if (normalizedOrigin.equalsIgnoreCase(allowed)) {
                    return true;
                }
            }
        }
        URI originUri = URI.create(normalizedOrigin);
        String forwardedHost = request.getHeader("X-Forwarded-Host");
        String hostHeader = forwardedHost != null && !forwardedHost.isBlank()
                ? forwardedHost.split(",")[0].strip()
                : request.getHeader(HttpHeaders.HOST);
        if (hostHeader == null || hostHeader.isBlank()) {
            return false;
        }
        String originHost = originUri.getHost() == null ? "" : originUri.getHost().toLowerCase(Locale.ROOT);
        String targetHost = stripPort(hostHeader).toLowerCase(Locale.ROOT);
        return originHost.equals(targetHost);
    }

    private static String normalizeOrigin(String raw) {
        try {
            URI uri = URI.create(raw.strip());
            if (uri.getScheme() == null || uri.getHost() == null) return null;
            int port = uri.getPort();
            String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            return port > 0 ? scheme + "://" + host + ":" + port : scheme + "://" + host;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private static String stripPort(String host) {
        String trimmed = host.strip();
        if (trimmed.startsWith("[")) {
            int closing = trimmed.indexOf(']');
            return closing > 0 ? trimmed.substring(0, closing + 1) : trimmed;
        }
        int colon = trimmed.indexOf(':');
        return colon > 0 ? trimmed.substring(0, colon) : trimmed;
    }
}
