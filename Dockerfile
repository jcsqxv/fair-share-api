# syntax=docker/dockerfile:1
# FairShare API image: built from source, run on a JRE as a non-root user, in the prod profile.
# It starts with only environment variables, and stops at once naming any required one that is missing
# (see docs/DEPLOYMENT.md).

# Base images are pinned by digest, and Dependabot proposes each new one as a pull request
FROM eclipse-temurin:25-jdk-noble@sha256:4b8048a40721206a8880e8cd3a6a699fb3d94be4afb5c8ff587bbd8b303149a1 AS build
WORKDIR /workspace
# The wrapper and build files first, so the dependency layer is reused until they change
COPY gradlew settings.gradle.kts build.gradle.kts gradle.properties ./
COPY gradle gradle
RUN --mount=type=cache,target=/root/.gradle ./gradlew --no-daemon --quiet dependencies > /dev/null
COPY src/main src/main
RUN --mount=type=cache,target=/root/.gradle ./gradlew --no-daemon --quiet bootJar \
    && java -Djarmode=tools -jar build/libs/fair-share-api-*.jar extract --layers --launcher --destination extracted

FROM eclipse-temurin:25-jre-noble@sha256:e1f573688f5faf6da5726c0edc3a52bfd8b160f512532ba3aa5a37a79d5c9ffb AS runtime
# Ubuntu's security fixes released since the base image was built
RUN apt-get update \
    && DEBIAN_FRONTEND=noninteractive apt-get upgrade -y --no-install-recommends \
    && rm -rf /var/lib/apt/lists/*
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
