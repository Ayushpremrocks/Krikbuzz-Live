# syntax=docker/dockerfile:1
# Single-service image for Render's free plan: the React build is packaged inside the Spring Boot
# jar, so one service serves the app, /api and /ws on the same origin (Render terminates TLS).
# Build context is the repository root. Render uses this file by default (and via render.yaml).

# ---- Web: build the React app ----
FROM node:24-alpine AS web
WORKDIR /web
COPY web/package.json web/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY web/ ./
RUN npm run build

# ---- Backend: package the jar with the web build as static resources ----
FROM maven:3.10-eclipse-temurin-25 AS build
WORKDIR /src
COPY backend/pom.xml .
RUN mvn -B -ntp -q dependency:go-offline
COPY backend/src ./src
COPY --from=web /web/dist ./src/main/resources/static
RUN mvn -B -ntp -q package -DskipTests \
 && java -Djarmode=tools -jar target/krikbuzz.jar extract --layers --launcher --destination /layers

# ---- Runtime ----
FROM eclipse-temurin:25-jre
RUN useradd --system --uid 10001 --no-create-home krikbuzz
WORKDIR /app
COPY --from=build /layers/dependencies/ ./
COPY --from=build /layers/spring-boot-loader/ ./
COPY --from=build /layers/snapshot-dependencies/ ./
COPY --from=build /layers/application/ ./
USER krikbuzz
# Free plan: 512 MB and 0.1 CPU. Keep the heap modest and the JIT/GC cheap; overridable via env.
ENV JAVA_OPTS="-XX:MaxRAMPercentage=55 -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -Xss512k \
-XX:ReservedCodeCacheSize=64m -XX:MaxMetaspaceSize=160m -XX:+ExitOnOutOfMemoryError"
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS org.springframework.boot.loader.launch.JarLauncher"]
