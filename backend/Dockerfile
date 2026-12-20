# Stage 1: Build backend JAR with cached Maven dependencies
FROM eclipse-temurin:21.0.6_7-jdk-alpine AS build
WORKDIR /app

COPY mvnw pom.xml ./
COPY .mvn .mvn
RUN chmod +x mvnw && ./mvnw -B dependency:go-offline

COPY src src
RUN ./mvnw -B package -DskipTests

# Stage 2: Minimal JRE runtime (non-root)
FROM eclipse-temurin:21.0.6_7-jre-alpine
RUN apk add --no-cache wget && \
    addgroup -S stankevich && adduser -S stankevich -G stankevich

WORKDIR /app
COPY --from=build /app/target/*.jar app.jar
RUN mkdir -p /app/uploads && chown -R stankevich:stankevich /app

USER stankevich
EXPOSE 8080
HEALTHCHECK --interval=15s --timeout=5s --start-period=30s --retries=5 \
  CMD wget -qO- http://localhost:8080/api/health || exit 1

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
