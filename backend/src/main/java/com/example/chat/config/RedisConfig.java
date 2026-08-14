package com.example.chat.config;

import com.example.chat.redis.RedisMessageSubscriber;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

/**
 * Redis Pub/Sub 設定。
 *
 * 每個應用實例啟動時都會建立一個 RedisMessageListenerContainer，
 * 訂閱同一個 channel（chat:messages）。
 * 任一實例 publish 訊息後，Redis 會將訊息複製一份送給「所有」訂閱的實例。
 */
@Slf4j
@Configuration
@RequiredArgsConstructor
public class RedisConfig {

    public static final String CHAT_CHANNEL = "chat:messages";

    private final RedisConnectionFactory connectionFactory;
    private final RedisMessageSubscriber subscriber;

    @Bean
    public ChannelTopic chatTopic() {
        return new ChannelTopic(CHAT_CHANNEL);
    }

    @Bean
    public RedisMessageListenerContainer redisMessageListenerContainer(ChannelTopic chatTopic) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        container.addMessageListener(subscriber, chatTopic);
        container.setErrorHandler(e -> log.error("Redis listener error: {}", e.getMessage(), e));
        return container;
    }
}
