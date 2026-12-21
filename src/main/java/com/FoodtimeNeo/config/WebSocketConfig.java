package com.FoodtimeNeo.config;

import com.FoodtimeNeo.message.ws.DirectMessageHandshakeInterceptor;
import com.FoodtimeNeo.message.ws.DirectMessageWebSocketHandler;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

@Configuration(proxyBeanMethods = false)
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {
    private final DirectMessageWebSocketHandler directMessages;
    private final DirectMessageHandshakeInterceptor handshakeInterceptor;

    public WebSocketConfig(DirectMessageWebSocketHandler directMessages,
                           DirectMessageHandshakeInterceptor handshakeInterceptor) {
        this.directMessages = directMessages;
        this.handshakeInterceptor = handshakeInterceptor;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        // Exact same-origin and CORS validation happens inside DirectMessageHandshakeInterceptor.
        registry.addHandler(directMessages, "/api/v1/ws/direct-messages")
                .addInterceptors(handshakeInterceptor)
                .setAllowedOriginPatterns("*");
    }
}
