package com.example.chat.controller;

import com.example.chat.dto.ChatMessage;
import com.example.chat.redis.ChatPublisher;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 提供兩個入口發布訊息，兩者都走「Redis Pub/Sub 廣播」：
 *
 * <ol>
 *   <li>STOMP：用戶端 {@code SEND /app/send}</li>
 *   <li>REST：用戶端 {@code POST /api/messages}</li>
 * </ol>
 *
 * 刻意沒有使用 {@code @SendTo} 直接把訊息回給本地用戶端——
 * 所有訊息一律先進 Redis，再統一由各實例的 subscriber 廣播出去，
 * 才能保證多實例部署時的行為一致（詳見 README 的訊息流說明）。
 */
@RestController
@RequiredArgsConstructor
public class ChatController {

    private final ChatPublisher chatPublisher;

    @MessageMapping("/send")
    public void send(@Payload ChatMessage message) {
        chatPublisher.publish(message);
    }

    @PostMapping("/api/messages")
    public ChatMessage apiSend(@Valid @RequestBody SendRequest request) {
        ChatMessage message = ChatMessage.of(
                "CHAT", request.sender(), request.content(), null);
        chatPublisher.publish(message);
        return message;
    }

    public record SendRequest(
            @NotBlank(message = "sender 不可為空") String sender,
            @NotBlank(message = "content 不可為空") String content) {
    }
}
