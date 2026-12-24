# syntax=docker/dockerfile:1
# FairShare API image (FS-061): built from source, run on a JRE as a non-root user, in the prod profile.
# It starts with only environment variables, and stops at once naming any required one that is missing
# (see docs/DEPLOYMENT.md).

FROM eclipse-temurin:25-jdk-noble AS build
WORKDIR /workspace
# The wrapper and build files first, so the dependency layer is reused until they change
COPY gradlew settings.gradle.kts build.gradle.kts gradle.properties ./
COPY gradle gradle
RUN --mount=type=cache,target=/root/.gradle ./gradlew --no-daemon --quiet dependencies > /dev/null
COPY src/main src/main
RUN --mount=type=cache,target=/root/.gradle ./gradlew --no-daemon --quiet bootJar \
    && java -Djarmode=tools -jar build/libs/fair-share-api-*.jar extract --layers --launcher --destination extracted

FROM eclipse-temurin:25-jre-noble
RUN groupadd --system --gid 10001 fairshare \
    && useradd --system --uid 10001 --gid fairshare --no-create-home --shell /usr/sbin/nologin fairshare
WORKDIR /app
# One layer per rate of change: libraries rarely, the application on every build
COPY --from=build /workspace/extracted/dependencies/ ./
COPY --from=build /workspace/extracted/spring-boot-loader/ ./
COPY --from=build /workspace/extracted/snapshot-dependencies/ ./
COPY --from=build /workspace/extracted/application/ ./
USER 10001:10001
ENV SPRING_PROFILES_ACTIVE=prod \
    PORT=8186 \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
EXPOSE 8186
# Liveness and readiness are at /actuator/health/liveness and /actuator/health/readiness
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
