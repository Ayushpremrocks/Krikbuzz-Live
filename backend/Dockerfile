# syntax=docker/dockerfile:1
# Multi-arch (amd64 locally, arm64 on the Graviton EC2 instance).

# ---- Build: compile and package with Maven (tests run in CI, not here) ----
# Build stage runs on the builder's native CPU: the jar is architecture-independent.
FROM --platform=$BUILDPLATFORM maven:3.10-eclipse-temurin-25 AS build
WORKDIR /src
COPY pom.xml .
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp -q dependency:go-offline
COPY src ./src
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp -q package -DskipTests \
 && java -Djarmode=tools -jar target/krikbuzz.jar extract --layers --launcher --destination /layers

# ---- Runtime: JRE only, non-root, layered for small rebuilds ----
FROM eclipse-temurin:25-jre
RUN apt-get update \
 && apt-get install -y --no-install-recommends curl \
 && rm -rf /var/lib/apt/lists/* \
 && useradd --system --uid 10001 --no-create-home krikbuzz
WORKDIR /app
COPY --from=build /layers/dependencies/ ./
COPY --from=build /layers/spring-boot-loader/ ./
COPY --from=build /layers/snapshot-dependencies/ ./
COPY --from=build /layers/application/ ./
USER krikbuzz
EXPOSE 8080
# Heap is a share of the container memory limit, so compose limits drive sizing.
ENV JAVA_OPTS="-XX:MaxRAMPercentage=70 -XX:+ExitOnOutOfMemoryError"
HEALTHCHECK --interval=5s --timeout=3s --start-period=60s --retries=3 \
  CMD curl -fsS http://localhost:8080/actuator/health/readiness || exit 1
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS org.springframework.boot.loader.launch.JarLauncher"]
