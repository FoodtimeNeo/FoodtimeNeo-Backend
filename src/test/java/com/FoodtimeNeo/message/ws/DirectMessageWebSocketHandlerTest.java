package com.FoodtimeNeo.message.ws;

import com.FoodtimeNeo.message.DirectMessageDtos;
import com.FoodtimeNeo.message.DirectMessageService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DirectMessageWebSocketHandlerTest {
    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void sendFrameDelegatesToServiceAndReturnsAckWithTimestamp() throws Exception {
        DirectMessageService service = mock(DirectMessageService.class);
        DirectMessageRealtimeHub hub = DirectMessageRealtimeHub.noop();
        DirectMessageWebSocketHandler handler = new DirectMessageWebSocketHandler(service, hub, json);

        UUID me = UUID.randomUUID();
        UUID conv = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        Instant created = Instant.parse("2026-12-21T12:34:56Z");
        when(service.send(eq(me), eq(conv), any(), eq("127.0.0.1")))
                .thenReturn(new DirectMessageDtos.MessageResponse(UUID.randomUUID(), conv, me, "你好呀", created));

        WebSocketSession session = mock(WebSocketSession.class);
        Map<String, Object> attrs = new HashMap<>();
        attrs.put(DirectMessageHandshakeInterceptor.ATTR_USER_ID, me);
        attrs.put(DirectMessageHandshakeInterceptor.ATTR_USER_ROLE, "user");
        attrs.put(DirectMessageHandshakeInterceptor.ATTR_REMOTE_ADDR, "127.0.0.1");
        when(session.getAttributes()).thenReturn(attrs);
        when(session.isOpen()).thenReturn(true);
        when(session.getId()).thenReturn("s1");

        handler.handleTextMessage(session, new TextMessage(json.writeValueAsString(Map.of(
                "type", "send",
                "conversationId", conv.toString(),
                "content", "你好呀",
                "clientRequestId", reqId.toString()))));

        ArgumentCaptor<TextMessage> sent = ArgumentCaptor.forClass(TextMessage.class);
        verify(session).sendMessage(sent.capture());
        JsonNode node = json.readTree(sent.getValue().getPayload());
        assertThat(node.path("type").asString()).isEqualTo("ack");
        assertThat(node.path("message").path("content").asString()).isEqualTo("你好呀");
        assertThat(node.path("message").path("sentAtMs").asLong()).isEqualTo(created.toEpochMilli());
    }

    @Test
    void visitorCannotSendMessagesOverWebSocket() throws Exception {
        DirectMessageService service = mock(DirectMessageService.class);
        DirectMessageWebSocketHandler handler = new DirectMessageWebSocketHandler(
                service, DirectMessageRealtimeHub.noop(), json);

        WebSocketSession session = mock(WebSocketSession.class);
        Map<String, Object> attrs = new HashMap<>();
        attrs.put(DirectMessageHandshakeInterceptor.ATTR_USER_ID, UUID.randomUUID());
        attrs.put(DirectMessageHandshakeInterceptor.ATTR_USER_ROLE, "visitor");
        attrs.put(DirectMessageHandshakeInterceptor.ATTR_REMOTE_ADDR, "127.0.0.1");
        when(session.getAttributes()).thenReturn(attrs);
        when(session.isOpen()).thenReturn(true);

        handler.handleTextMessage(session, new TextMessage(json.writeValueAsString(Map.of(
                "type", "send",
                "conversationId", UUID.randomUUID().toString(),
                "content", "访客测试",
                "clientRequestId", UUID.randomUUID().toString()))));

        verifyNoInteractions(service);
        ArgumentCaptor<TextMessage> sent = ArgumentCaptor.forClass(TextMessage.class);
        verify(session).sendMessage(sent.capture());
        JsonNode node = json.readTree(sent.getValue().getPayload());
        assertThat(node.path("type").asString()).isEqualTo("error");
        assertThat(node.path("code").asString()).isEqualTo("VISITOR_READ_ONLY");
    }
}
