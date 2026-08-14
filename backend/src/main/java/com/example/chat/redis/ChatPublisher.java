package com.example.chat.redis;

import com.example.chat.dto.ChatMessage;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * 負責把聊天訊息 publish 到 Redis channel。
 *
 * 使用 StringRedisTemplate + ObjectMapper 手動序列化為 JSON string，
 * 刻意不使用 RedisTemplate 的內建序列化器，讓 Pub/Sub 兩側的序列化
 * 行為清楚且一致，也方便直接下 {@code redis-cli SUBSCRIBE} 觀察。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ChatPublisher {

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    @Value("${app.server-id}")
    private String serverId;

    public void publish(ChatMessage message) {
        ChatMessage enriched = ChatMessage.of(
                message.type() != null ? message.type() : "CHAT",
                message.sender(),
                message.content(),
                serverId);

        try {
            String json = objectMapper.writeValueAsString(enriched);
            log.info("[{}] publishing to Redis channel", serverId);
            redisTemplate.convertAndSend(RedisConfig.CHAT_CHANNEL, json);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize chat message", e);
        }
    }
}
