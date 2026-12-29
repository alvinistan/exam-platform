# syntax=docker/dockerfile:1.7
# One Dockerfile for the gateway and every service; MODULE picks which one (e.g. services/catalog-service).
# Build from the repository root:
#   docker build -f infra/docker/service.Dockerfile --build-arg MODULE=services/catalog-service -t catalog-service .

FROM maven:3.10.2-eclipse-temurin-27 AS build
# The Maven cache is shared by all images; "locked" stops parallel builds (docker compose build) corrupting it.
ARG MODULE
WORKDIR /src
COPY backend/ ./
# Maven Central sometimes doesn't answer in time, and Maven then records the file as missing in the shared cache, so
# every image built after it fails too. Up to three tries; -U makes a retry ask again for files recorded as missing.
RUN --mount=type=cache,target=/root/.m2,sharing=locked \
    test -n "$MODULE" \
    && for try in 1 2 3; do \
         if [ "$try" = 1 ]; then update=""; else update="-U"; echo "Maven build failed; try $try of 3"; sleep 20; fi; \
         mvn -B -ntp -q $update -pl "$MODULE" -am -DskipTests package && break; \
         [ "$try" = 3 ] && exit 1; \
       done \
    && cp "$MODULE/target/$(basename "$MODULE").jar" /app.jar

FROM eclipse-temurin:25-jre-alpine AS runtime
ARG MODULE
# Extra Alpine packages for one service only (knowledge-service: Tesseract OCR and fonts for rendering PDF pages).
ARG EXTRA_APK=""
# Pick up Alpine security fixes released after the base image was built.
RUN apk upgrade --no-cache \
    && if [ -n "$EXTRA_APK" ]; then apk add --no-cache $EXTRA_APK; fi
LABEL org.opencontainers.image.source="https://github.com/alvinistan/exam-platform" \
      org.opencontainers.image.title="$MODULE"
RUN addgroup -S -g 10001 app && adduser -S -D -H -u 10001 -G app app \
    && mkdir -p /data/media /data/materials /data/keys && chown -R 10001:10001 /data   # writable data folders (catalog images, knowledge materials, keys that encrypt saved settings)
WORKDIR /app
COPY --from=build --chown=10001:10001 /app.jar /app/app.jar
USER 10001:10001
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError" \
    SERVER_PORT=8080
EXPOSE 8080
HEALTHCHECK --interval=15s --timeout=3s --start-period=180s --start-interval=5s --retries=5 \
    CMD wget -qO- "http://127.0.0.1:${SERVER_PORT}/actuator/health/readiness" | grep -q '"UP"' || exit 1
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
