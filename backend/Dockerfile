# Standalone backend Dockerfile (build context: ./backend).
# NOTE: docker-compose.yml and CI use the canonical root ./Dockerfile (build context: .).
# Keep both Dockerfiles aligned in base images, non-root user, and HEALTHCHECK.

# Stage 1: Build Spring Boot application (layer-cached dependencies)
FROM eclipse-temurin:21.0.6_7-jdk-alpine AS builder
WORKDIR /workspace

COPY mvnw pom.xml ./
COPY .mvn .mvn
RUN chmod +x mvnw && ./mvnw -B dependency:go-offline

COPY src src
RUN ./mvnw -B package -DskipTests

# Stage 2: Minimal runtime image (non-root user + healthcheck)
FROM eclipse-temurin:21.0.6_7-jre-alpine AS runtime
RUN apk add --no-cache wget && \
    addgroup -S stankevich && adduser -S stankevich -G stankevich

WORKDIR /app
COPY --from=builder /workspace/target/*.jar app.jar
RUN mkdir -p /app/uploads && chown -R stankevich:stankevich /app

USER stankevich
EXPOSE 8080

HEALTHCHECK --interval=15s --timeout=5s --start-period=30s --retries=5 \
  CMD wget -qO- http://localhost:8080/api/health || exit 1

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
