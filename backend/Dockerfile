# ---- Build stage: 編譯 Spring Boot application ----
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /app

# 先複製 pom.xml 並下載相依套件，善用 Docker layer cache
COPY pom.xml .
RUN mvn dependency:go-offline -B

COPY src ./src
RUN mvn package -DskipTests -B

# ---- Runtime stage: 只保留執行環境，縮小 image ----
FROM eclipse-temurin:17-jre
WORKDIR /app

RUN useradd --system --uid 10001 appuser

COPY --from=build /app/target/chat-backend-*.jar app.jar

USER appuser
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-jar", "app.jar"]
