package com.example.chat.redis;

import com.example.chat.dto.ChatMessage;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

/**
 * Redis 頻道訂閱者（每個實例一個）。
 *
 * 收到 Redis 推送過來的訊息後，只負責「轉發給自己實例上」連線的用戶端：
 * {@code SimpMessagingTemplate.convertAndSend("/topic/chat", msg)}。
 *
 * 因為每個實例都在做這件事，所以整體效果就是「任何用戶端發的訊息，
 * 不論它的 WebSocket 連在誰身上，都能送達所有實例上的所有用戶端」。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RedisMessageSubscriber implements MessageListener {

    private static final String BROADCAST_DESTINATION = "/topic/chat";

    private final SimpMessagingTemplate messagingTemplate;
    private final ObjectMapper objectMapper;

    @Override
    public void onMessage(Message message, byte[] pattern) {
        try {
            String body = new String(message.getBody(), StandardCharsets.UTF_8);
            ChatMessage chatMessage = objectMapper.readValue(body, ChatMessage.class);
            log.info("[{}] received from Redis channel, broadcasting to local subscribers",
                    chatMessage.serverId());
            messagingTemplate.convertAndSend(BROADCAST_DESTINATION, chatMessage);
        } catch (Exception e) {
            log.error("Failed to process Redis message: {}", e.getMessage(), e);
        }
    }
}
