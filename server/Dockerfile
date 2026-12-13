# SPDX-License-Identifier: AGPL-3.0-only
# syntax=docker/dockerfile:1

# The server: Kotlin on the JVM. Build with `docker build server` (or through deploy/docker-compose.dev.yml).
FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle gradle
# The Gradle distribution is fetched once and kept in the layer cache.
RUN --mount=type=cache,target=/root/.gradle ./gradlew --no-daemon --version
COPY config config
COPY src src
RUN --mount=type=cache,target=/root/.gradle ./gradlew --no-daemon installDist -x test

FROM eclipse-temurin:21-jre
# libvips and ffmpeg make the thumbnails, previews and video versions. curl is for the health check.
RUN apt-get update \
 && apt-get install -y --no-install-recommends libvips-tools ffmpeg curl \
 && rm -rf /var/lib/apt/lists/* \
 && useradd --system --uid 10001 --home-dir /data --shell /usr/sbin/nologin shootbox \
 && mkdir /data && chown shootbox:shootbox /data
COPY --from=build /src/build/install/shootbox-server /opt/shootbox
ENV SHOOTBOX_DATA_DIR=/data \
    SHOOTBOX_PORT=8080
USER shootbox
VOLUME /data
EXPOSE 8080
HEALTHCHECK --interval=15s --timeout=5s --start-period=40s --retries=5 \
  CMD curl -fsS "http://127.0.0.1:${SHOOTBOX_PORT}/v1/health" >/dev/null || exit 1
# The start script reads JAVA_OPTS. The defaults (256 MB heap, serial GC) are in the script already.
ENTRYPOINT ["/opt/shootbox/bin/shootbox-server"]
