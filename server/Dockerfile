# Dosis sync server. Build from the REPOSITORY ROOT (the context needs the Gradle wrapper):
#   podman build --format docker -f server/Dockerfile -t localhost/dosis-server .
#   docker build -f server/Dockerfile -t dosis-server .
# The root .dockerignore is an allowlist: only the build files, server/ and protocol/ are sent.
# podman/buildah honor HEALTHCHECK only with `--format docker` (the default OCI format drops it).
# Fully qualified image names: podman's short-name mode refuses "eclipse-temurin:21-jdk" when not
# interactive. Pin by @sha256 for reproducible releases.

FROM docker.io/library/eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY . .
# -PserverOnly=true skips :shared and :androidApp, so no Android SDK is needed.
# The cache mount keeps the Gradle distribution and dependencies between builds (BuildKit and
# buildah both support it); it is never part of an image layer.
RUN --mount=type=cache,target=/root/.gradle \
    ./gradlew --no-daemon --console=plain -PserverOnly=true \
      -Dorg.gradle.jvmargs=-Xmx1g -Pkotlin.compiler.execution.strategy=in-process \
      :server:installDist

FROM docker.io/library/eclipse-temurin:21-jre
LABEL org.opencontainers.image.title="dosis-server" \
      org.opencontainers.image.description="Dosis self-hosted sync server" \
      org.opencontainers.image.licenses="GPL-3.0-or-later"
RUN groupadd --system --gid 10001 dosis \
 && useradd --system --uid 10001 --gid 10001 --home-dir /data --no-create-home --shell /usr/sbin/nologin dosis \
 && install -d -o 10001 -g 10001 -m 700 /data
COPY --from=build /src/server/build/install/dosis-server /opt/dosis-server
COPY --from=build /src/LICENSE /src/server/THIRD_PARTY_NOTICES.txt /usr/share/doc/dosis-server/
ENV DOSIS_DB=/data/dosis.db \
    DOSIS_HOST=0.0.0.0 \
    DOSIS_PORT=8080 \
    JAVA_OPTS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
# Numeric, so runAsNonRoot-style checks can verify it without reading /etc/passwd.
USER 10001:10001
VOLUME /data
EXPOSE 8080
# curl ships in the eclipse-temurin JRE image. /health needs no token.
HEALTHCHECK --interval=30s --timeout=3s --start-period=20s --retries=3 \
  CMD curl -fsS -o /dev/null "http://127.0.0.1:${DOSIS_PORT}/health" || exit 1
ENTRYPOINT ["/opt/dosis-server/bin/dosis-server"]
CMD ["serve"]
