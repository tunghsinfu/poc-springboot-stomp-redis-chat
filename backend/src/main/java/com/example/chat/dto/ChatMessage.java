package com.example.chat.dto;

/**
 * 聊天訊息資料模型。
 *
 * <ul>
 *   <li>type     - 訊息型別（CHAT / JOIN / LEAVE），伺服器端填寫</li>
 *   <li>sender   - 傳送者暱稱</li>
 *   <li>content  - 訊息內容</li>
 *   <li>serverId - 實際處理這則訊息並發布到 Redis 的實例 ID，方便在 UI 驗證跨服務廣播</li>
 * </ul>
 */
public record ChatMessage(
        String type,
        String sender,
        String content,
        String serverId) {

    public static ChatMessage of(String type, String sender, String content, String serverId) {
        return new ChatMessage(type, sender, content, serverId);
    }
}
