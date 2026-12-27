# Stage 1: Build Spring Boot application (layer-cached dependencies)
FROM eclipse-temurin:21.0.6_7-jdk-alpine AS builder
WORKDIR /workspace

COPY backend/mvnw backend/pom.xml ./backend/
COPY backend/.mvn ./backend/.mvn
RUN chmod +x backend/mvnw && ./backend/mvnw -f backend/pom.xml -B dependency:go-offline

COPY backend/src ./backend/src
RUN ./backend/mvnw -f backend/pom.xml -B package -DskipTests

# Stage 2: Minimal runtime image (non-root user, read-only JAR, healthcheck)
FROM eclipse-temurin:21.0.6_7-jre-alpine AS runtime
RUN apk add --no-cache wget && \
    addgroup -S stankevich && adduser -S stankevich -G stankevich

WORKDIR /app
COPY --from=builder --chown=root:root --chmod=0444 /workspace/backend/target/*.jar /app/app.jar
RUN mkdir -p /app/uploads && chown stankevich:stankevich /app/uploads

USER stankevich
EXPOSE 8080

HEALTHCHECK --interval=15s --timeout=5s --start-period=30s --retries=5 \
  CMD wget -qO- http://localhost:8080/api/health || exit 1

ENTRYPOINT ["java", "-XX:+ExitOnOutOfMemoryError", "-XX:MaxRAMPercentage=75.0", "-jar", "/app/app.jar"]
