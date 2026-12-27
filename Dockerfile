# Stage 1: Build Frontend React (TeamAlarmWeb)
FROM node:22-alpine AS frontend-builder
WORKDIR /web
COPY TeamAlarmWeb/package.json TeamAlarmWeb/package-lock.json* ./
RUN npm ci --no-audit --no-fund
COPY TeamAlarmWeb/ ./
RUN npm run build

# Stage 2: Build Backend Java 25 Fat-JAR with embedded React SPA
FROM maven:3.9-eclipse-temurin-25 AS backend-builder
WORKDIR /app
COPY TeamAlarm/pom.xml ./
COPY TeamAlarm/database ./database
COPY TeamAlarm/src ./src
COPY --from=frontend-builder /web/dist ./src/main/resources/web
RUN mvn -B package -DskipTests

# Stage 3: Minimal production runtime (non-root)
FROM eclipse-temurin:25-jre-alpine AS runtime
RUN addgroup -S teamalarm && adduser -S teamalarm -G teamalarm
WORKDIR /app
COPY --from=backend-builder /app/target/teamalarm-server.jar /app/teamalarm-server.jar
RUN chown -R teamalarm:teamalarm /app
USER teamalarm

ENV APP_ENV=production \
    PORT=8080 \
    TRUST_PROXY=true

EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=5s --start-period=20s --retries=3 \
  CMD wget -qO- "http://127.0.0.1:${PORT}/api/health" >/dev/null 2>&1 || exit 1

ENTRYPOINT ["java", "-jar", "/app/teamalarm-server.jar"]
