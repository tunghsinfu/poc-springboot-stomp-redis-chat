# 跨服務聊天室：Spring Boot (WebSocket/STOMP) + Redis Pub/Sub

> 一個**可以水平擴展**的即時聊天／廣播範例。
> 重點不在「聊天室」本身，而在於**「多實例部署時，WebSocket 訊息如何跨服務送達」**的架構題。

---

## 目錄

- [專案緣起與技術亮點](#專案緣起與技術亮點)
- [技術棧](#技術棧)
- [系統架構](#系統架構)
- [訊息流](#訊息流)
- [核心設計原理](#核心設計原理)
  - [1. WebSocket vs HTTP](#1-websocket-vs-http)
  - [2. 為什麼需要 STOMP](#2-為什麼需要-stomp)
  - [3. 為什麼需要 Redis Pub/Sub](#3-為什麼需要-redis-pubsub)
  - [4. 為什麼需要 nginx + sticky session](#4-為什麼需要-nginx--sticky-session)
- [快速開始](#快速開始)
- [不用容器的手動啟動](#不用容器的手動啟動)
- [API 一覽](#api-一覽)
- [如何在 UI 上驗證「跨服務」](#如何在-ui-上驗證跨服務)
- [設計取捨（面試問答整理）](#設計取捨面試問答整理)
- [架構改進方向](#架構改進方向)
- [專案結構](#專案結構)
- [參考資料](#參考資料)

---

## 專案緣起與技術亮點

典型 WebSocket 範例只有「一台 Spring Boot + 一個 SimpleBroker」，訊息直接回給本地用戶端。
但真實系統一定不只一台，於是產生核心問題：

> **用戶 A 的 WebSocket 連在 chat-app-1，用戶 B 連在 chat-app-2，
> A 發的訊息要如何送到 B？**

這個專案給出一個務實解法：**WebSocket 只管「單一實例內」的即時推送，
跨實例的訊息轉發交給 Redis Pub/Sub**。

### 技術亮點

| 面向 | 說明 |
| --- | --- |
| **橫向擴展** | 訊息不依賴單一實例，啟動 N 台實例即廣播到 N 台 |
| **解耦** | 發送端（Controller）不知道也不在乎「誰在聽」，只往 Redis 塞訊息 |
| **容器化** | Docker Compose 一次啟動 redis + 2 個 backend + nginx，模擬真實多實例部署 |
| **可觀測** | 每則訊息都帶 `serverId`，UI 直接顯示「是哪台實例處理的」，方便驗證 |
| **面試加分** | README 完整交代架構原理、訊息流、設計取捨與改進方向 |

---

## 技術棧

- **Java 17** / **Spring Boot 3.3**
- **Spring WebSocket + STOMP**（SimpleBroker + SockJS fallback）
- **Spring Data Redis**（Pub/Sub）
- **SockJS + STOMP.js**（瀏覽器端）
- **nginx**（反向代理 + WebSocket upgrade + sticky session）
- **Docker / Docker Compose**

```mermaid
graph LR
    subgraph Client["用戶端"]
        browser["瀏覽器<br/>SockJS + STOMP.js"]
    end
    browser -->|"WS /ws 或 HTTP fallback"| nginx

    subgraph infra["Docker Compose"]
        nginx["nginx<br/>反向代理 / sticky session"]
        app1["chat-app-1<br/>Spring Boot (WS + Redis Sub)"]
        app2["chat-app-2<br/>Spring Boot (WS + Redis Sub)"]
        redis["Redis<br/>Pub/Sub: chat:messages"]
    end

    nginx -->|ip_hash 黏性路由| app1
    nginx -->|ip_hash 黏性路由| app2
    app1 -->|"SUBSCRIBE chat:messages"| redis
    app2 -->|"SUBSCRIBE chat:messages"| redis
```

---

## 訊息流

### 完整流程（STOMP 發送為例）

```mermaid
sequenceDiagram
    autonumber
    participant A as 用戶 A (瀏覽器)
    participant N as nginx
    participant S1 as chat-app-1
    participant S2 as chat-app-2
    participant R as Redis

    Note over A,R: 連線階段：兩人都經 nginx 連到不同實例
    A->>N: SockJS 連線 /ws
    N->>S1: WebSocket upgrade（ip_hash 導向 app-1）
    A->>N: SUBSCRIBE /topic/chat
    N->>S1: 訂閱成功（app-1 註冊 S1 用戶端）

    B(用戶 B)-->S2: (略) B 連到 chat-app-2，訂閱 /topic/chat

    Note over A,R: 發送階段
    A->>N: SEND /app/send {sender:A, content:"Hello"}
    N->>S1: 轉送 STOMP 訊息
    S1->>S1: @MessageMapping 收到，ChatPublisher.publish()
    S1->>R: PUBLISH chat:messages {..., serverId:"chat-app-1"}
    R-->>S1: 分發給 app-1（發布者也訂閱，因此自己也收到）
    R-->>S2: 分發給 app-2 ← 跨服務關鍵
    S2->>S2: RedisMessageSubscriber 收到，convertAndSend
    S2-->>N: MESSAGE /topic/chat "Hello"
    N-->>B: 用戶 B 收到（B 在 app-2 上！）
```

### 單一實例 vs 多實例對比

```mermaid
graph TB
    subgraph Single["單一實例（典型範例）"]
        direction LR
        C1[用戶 A] --> A1[Spring Boot]
        C2[用戶 B] --> A1
        A1 -->|@SendTo 直接回| C1
        A1 -->|@SendTo 直接回| C2
    end

    subgraph Multi["多實例（本專案）"]
        direction LR
        CA[用戶 A] --> N1[nginx]
        CB[用戶 B] --> N1
        N1 --> AA[chat-app-1]
        N1 --> AB[chat-app-2]
        AA <-->|Pub/Sub| RD[(Redis)]
        AB <-->|Pub/Sub| RD
    end
```

關鍵差異：單一實例用 `@SendTo` 就能把訊息回給「本地」用戶端；
多實例時用戶端散落在不同實例，必須靠**第三方通道（Redis）**把訊息送給每一台，
再由各台轉發給自己「本地」的用戶端。

---

## 核心設計原理

### 1. WebSocket vs HTTP

| | HTTP | WebSocket |
| --- | --- | --- |
| 連線 | 每次 request 新建連線 | 一次握手後維持雙向連線 |
| 方向 | 用戶端主動請求 | 伺服器也可主動推播 |
| 延遲 | 需輪詢（polling） | 即時推送 |
| 適用 | 一般 CRUD | 聊天、即時通知、協作編輯 |

瀏覽器→伺服器的 WebSocket 建立靠 HTTP `Upgrade` 握手，之後才是二進位／文字 frame。
聊天室屬於「伺服器要主動推播」的場景，所以用 WebSocket 勝過 polling。

### 2. 為什麼需要 STOMP

WebSocket 只是「一條雙向通道」，沒有「誰該收哪個訊息」的語意。
STOMP 是建在 WebSocket 之上的**訊息訂閱協議**，提供：

- `SUBSCRIBE /topic/chat`：訂閱主題
- `SEND /app/send`：發送到應用目的地
- frame 格式、heartbeat、收發 ack

Spring 的 `SimpMessagingTemplate.convertAndSend("/topic/chat", msg)` 會把訊息廣播給
「訂閱了該目的地」的所有本地 session。這正是我們在 `RedisMessageSubscriber` 裡做的事。

### 3. 為什麼需要 Redis Pub/Sub

```mermaid
graph LR
    subgraph Producer["發布端"]
        PUB[Controller / ChatPublisher]
    end
    subgraph Broker["Redis Broker"]
        CH[(channel chat:messages)]
    end
    subgraph Consumer["訂閱端（每個實例各一份）"]
        SUB1[app-1 RedisMessageSubscriber]
        SUB2[app-2 RedisMessageSubscriber]
    end
    PUB -->|PUBLISH| CH
    CH -->|轉發副本| SUB1
    CH -->|轉發副本| SUB2
```

- **發布／訂閱解耦**：publisher 只對 channel 發布，完全不知道訂閱者是誰、有幾個。
- **天然支持多實例**：每個實例啟動時都 `SUBSCRIBE chat:messages`，Redis 會把每則訊息
  各複製一份送給所有訂閱者——這就解決了「B 在 app-2 上收不到 app-1 訊息」的問題。
- **實作單純**：`RedisMessageListenerContainer` + `MessageListener`，幾個 @Bean 就搞定。

> 簡單說：**WebSocket 通道的「最後一哩」是實例內部的，跨實例的「中繼」交給 Redis。**

### 4. 為什麼需要 nginx + sticky session

SockJS 是有狀態的：握手後伺服器端建立 session，之後 `/ws/info`、`/ws/websocket`
等請求**必須打到同一個實例**，否則 session 找不到，連線就會斷。

- 用 **`ip_hash`** 讓同一個來源 IP 固定導向同一台 upstream，保證狀態不漂移。
- WebSocket 是長連線，因此設定 `Upgrade` / `Connection` 標頭轉發、`proxy_buffering off`、
  timeout 拉長到 3600s。

> 補充：`ip_hash` 是「黏性路由」的一種簡單做法。真實環境若用 K8s，通常改用
> Ingress Controller 的 `sticky session (cookie)`，或直接讓 WebSocket 掛在
> **單一 TCP 長連線**的 Load Balancer（如 L4），同樣能滿足黏性。

---

## 快速開始

```bash
# 一次啟動 redis + chat-app-1 + chat-app-2 + nginx
docker compose up --build

# 開啟兩個瀏覽器分頁（或多台裝置）到
# http://localhost:8080
```

用 `docker compose ps` 確認四個容器都起來後，開兩個分頁互傳訊息。
分頁下方訊息右側的 `[chat-app-1]` / `[chat-app-2]` 就是「實際處理該訊息的實例」——
當你看到**在 app-1 送出的訊息出現在連到 app-2 的分頁**，代表跨服務廣播成功了。

如果沒有 Docker，也可直接起 Redis 後手動跑兩台 Spring Boot（見下一節）。

### 用 redis-cli 觀察底層機制

```bash
docker exec -it chat-redis redis-cli
SUBSCRIBE chat:messages
# 回到瀏覽器送一則訊息，會看到 raw JSON 從 Redis 通道流過
```

---

## 不用容器的手動啟動

```bash
# 1. 先有 Redis（本機或 docker run -p 6379:6379 redis:7-alpine）

# 2. 第一個實例
cd backend
SPRING_DATA_REDIS_HOST=localhost APP_SERVER_ID=app-1 mvn spring-boot:run

# 3. 第二個實例（換一個 port，模擬多台機器）
SPRING_DATA_REDIS_HOST=localhost APP_SERVER_ID=app-2 \
  -Dspring-boot.run.arguments=--server.port=8081 \
  mvn spring-boot:run

# 4. 瀏覽器開
#    http://localhost:8080   → 連到 app-1
#    http://localhost:8081   → 連到 app-2
#    兩個分頁互傳訊息，一樣可以看到跨服務廣播
```

> 手動模式沒有 nginx，兩頁直接打不同實例，反而更能看出 Redis 在當「中繼」。

---

## API 一覽

| 方法 | 路徑 | 用途 |
| --- | --- | --- |
| STOMP | `CONNECT /ws`（SockJS） | 建立 WebSocket 連線 |
| STOMP | `SUBSCRIBE /topic/chat` | 訂閱聊天室 |
| STOMP | `SEND /app/send` | 發布聊天訊息 |
| REST | `POST /api/messages` | 用 HTTP 發布訊息（無需 WS 也能推播） |

`POST /api/messages` 範例：

```bash
curl -X POST http://localhost:8080/api/messages \
  -H 'Content-Type: application/json' \
  -d '{"sender":"bot","content":"hello from curl"}'
```

---

## 如何在 UI 上驗證「跨服務」

1. 開**兩個**分頁（甚至兩台電腦連同一個 nginx）。
2. 分頁 A 送訊息 → 分頁 B 立即收到。
3. 檢查訊息旁的 `[serverId]`：收到的訊息來源會混雜 `chat-app-1` 與 `chat-app-2`。
4. `docker logs chat-app-1` 與 `docker logs chat-app-2` 各會看到
   `publishing to Redis channel`（發布端）與 `received from Redis channel`（訂閱端）日誌。

---

## 設計取捨（面試問答整理）

> 面試最怕「做得出，講不清」。以下是可以直接講的重點：

**Q：為什麼用 Redis Pub/Sub 而不是 Spring 內建 SimpleBroker？**
SimpleBroker 只能在自己進程內廣播，多實例時用戶端分散在不同實例就送不到了。
Redis Pub/Sub 提供跨進程的「主題」語意，與 STOMP 的 `/topic` 概念完全對齊，
因此用 Redis 當**中繼 bus**，把「本地廣播」與「跨實例轉發」切成兩層。

**Q：為什麼不用 STOMP Broker Relay（RabbitMQ/ActiveMQ）？**
Broker Relay 是把 STOMP 訂閱直接掛到外部 MQ 上，由 MQ 負責所有 fan-out。
這在「高吞吐、要持久化、要穩健投遞」時更強，但需要額外部署與維護 MQ 叢集。
Redis Pub/Sub 對「聊天室」這個量級足夠、部署成本低，是**務實的取捨**。
（進階版請見「架構改進方向」。）

**Q：Redis Pub/Sub 有什麼缺點？**
- **fire-and-forget**：訊息沒有落地，訂閱者掛掉期間的訊息直接遺失。
- **不累積**：channel 上沒有堆疊（Redis 5.0 的 Streams 才解決這個問題）。
- **不保證投遞與 ACK**：適合「丟了也無妨」的即時通知，不適合「不容遺失」的業務訊息。
- 缺點 → 正是面試可展開討論的點，落地方案見「改進方向」。

**Q：為什麼要 sticky session？**
SockJS 的 session 存在單一實例記憶體。負載均衡若把同一連線的不同請求分給不同實例，
狀態就遺失。`ip_hash` 讓同源請求固定落在同台，是成本最低的黏性做法。

**Q：水平擴展的瓶頸在哪？**
- 每台實例都要維持 N 個 WebSocket 長連線 → 記憶體／檔案描述符（fd）是主要成本。
- Redis 是單一節點的 fan-out 中心 → 高吞吐時要換成更強的 message broker 或分片。
- `ip_hash` 對同一 IP 的用戶無法真正平均分散 → 生產環境常改用 cookie-based sticky。

**Q：如果不想要任何有狀態（sticky）呢？**
把 session 集中化：例如用 Redis 存 session 對照、或用 Redis Broker Relay 讓每台實例
都能「憑 session id」找到連線；但更常見的務實做法是接受黏性，只在 WebSocket 這層做。

---

## 架構改進方向

```mermaid
graph TB
    Base["現況：Redis Pub/Sub"] --> Option1["Redis Streams"]
    Base --> Option2["RabbitMQ / ActiveMQ STOMP Relay"]
    Base --> Option3["Kafka 事件源"]
    Option1 -->|「可重播的 pub/sub」, 歷史訊息| Final1
    Option2 -->|「正規 broker」, 穩健投遞 + ACK| Final1
    Option3 -->|「高吞吐事件流」, 消費者群組| Final1
    Final1["演進：真正的生產級即時系統"]
```

| 改進方向 | 內容 | 解決的問題 |
| --- | --- | --- |
| **認證** | 握手前用 JWT 驗證身分、綁定 session | 匿名連線／授權 |
| **歷史訊息** | 訊息存 Redis Streams／DB，新用戶進房回補 | 進房看不到舊訊息 |
| **離線訊息** | 訂閱者不在時把訊息暫存 | Pub/Sub 遺失訊息的痛點 |
| **在線人數** | 用 Redis 計數器 / SCAN session | 顯示誰在線 |
| **心跳與重連** | STOMP heartbeat、指數退避重連 | 弱網斷線 |
| **Presence 事件** | 連線／離線發布 `JOIN/LEAVE` 事件 | 進入離開通知 |
| **讀取回執** | STOMP ack 機制 | 確保送達 |
| **CORS／TLS** | 正式環境用 HTTPS + 明確 origin | 安全 |
| **監控** | 儀表板顯示各實例 session 數、Pub/Sub 吞吐 | 維運 |

---

## 專案結構

```text
dev-webSocket/
├── README.md                        # 本文件（架構說明）
├── docker-compose.yml               # redis + 2×backend + nginx
├── nginx/
│   └── nginx.conf                   # WebSocket 反代 + ip_hash sticky
└── backend/
    ├── Dockerfile                   # 多階段建置（maven build → jre）
    ├── pom.xml
    └── src/main/
        ├── java/com/example/chat/
        │   ├── ChatApplication.java
        │   ├── config/
        │   │   ├── WebSocketConfig.java   # /ws 端點、/topic、/app 前綴
        │   │   └── RedisConfig.java       # RedisMessageListenerContainer
        │   ├── controller/
        │   │   └── ChatController.java    # @MessageMapping + REST 兩入口
        │   ├── dto/
        │   │   └── ChatMessage.java       # 訊息模型（含 serverId）
        │   └── redis/
        │       ├── ChatPublisher.java         # 發布端
        │       └── RedisMessageSubscriber.java # 訂閱端 → 本地廣播
        └── resources/
            ├── application.yml
            └── static/index.html        # 瀏覽器端 UI（SockJS + STOMP.js）
```

---

## 參考資料

- [Spring Framework — WebSocket](https://docs.spring.io/spring-framework/reference/web/websocket.html)
- [Spring — WebSocket STOMP](https://docs.spring.io/spring-framework/reference/web/websocket/stomp.html)
- [Spring Data Redis — Pub/Sub](https://docs.spring.io/spring-data/redis/reference/redis/pubsub.html)
- [Redis — Pub/Sub 官方文件](https://redis.io/docs/latest/develop/data-types/pubsub/)
- [SockJS](https://github.com/sockjs/sockjs-client) / [STOMP.js](https://github.com/stomp-js/stomp-websocket)
- [nginx — WebSocket proxying](https://nginx.org/en/docs/http/websocket.html)
