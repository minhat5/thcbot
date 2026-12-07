# syntax=docker/dockerfile:1
# Build nhiều giai đoạn (multi-stage): Maven build -> image JRE gọn nhẹ.
# Base image hỗ trợ cả amd64 và arm64 (Oracle Cloud Ampere A1).

############################
# Stage 1: build fat-jar
############################
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build

# Tải dependency trước để tận dụng cache layer (chỉ chạy lại khi pom.xml đổi)
COPY pom.xml .
RUN mvn -B -q dependency:go-offline

COPY src ./src
RUN mvn -B -q package -DskipTests

############################
# Stage 2: runtime
############################
FROM eclipse-temurin:21-jre

ENV TZ=Asia/Ho_Chi_Minh \
    # -Xms cao để JVM giữ RAM ngay từ đầu (giữ máy Oracle trên ngưỡng 20% RAM, tránh bị thu hồi)
    JAVA_OPTS="-Xms512m -Xmx768m -XX:+UseSerialGC -XX:+ExitOnOutOfMemoryError"

WORKDIR /app

# Chạy bằng user không phải root, UID 1000 trùng user mặc định trên Ubuntu host
# -> thư mục bind mount ./data, ./config ghi được mà không cần chmod 777
RUN (id -u 1000 >/dev/null 2>&1 || useradd -u 1000 -m -s /usr/sbin/nologin app) \
    && mkdir -p /app/data /app/config /app/logs \
    && chown -R 1000:1000 /app

COPY --from=build --chown=1000:1000 /build/target/thcbot.jar /app/thcbot.jar

USER 1000:1000

# DB SQLite, config, log nằm ngoài container
VOLUME ["/app/data", "/app/config", "/app/logs"]

# exec để java nhận SIGTERM trực tiếp -> shutdown hook chạy (graceful shutdown)
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/thcbot.jar"]
