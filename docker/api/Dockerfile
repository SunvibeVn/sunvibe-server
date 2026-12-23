# The API image (cleanup spec S-13; W35a plan Task S1). Built where it runs, with BuildKit (Docker Engine 23 or later):
#   scripts/ops/build-api-image.sh      (an image built without GIT_COMMIT names no commit: check-api-image.sh refuses it)
# The build context is the repo root; .dockerignore keeps env files, build output and .git out of it, and the build stage
# copies only what Gradle needs. Tests run in CI, not here. No secret is read at build time: every value comes from the
# environment of the running container. JVM options come from JAVA_TOOL_OPTIONS, set by the compose file.
# Each base image is pinned by version tag and the digest of its multi-arch index (linux/amd64 and linux/arm64).

FROM eclipse-temurin:21.0.13.1_2-jdk-noble@sha256:94b1944cddd1829ecf6adec6f7b0dd9eb8727320d91309cf053ee9429baf5630 AS build
WORKDIR /src
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle/ gradle/
COPY modules/ modules/
COPY app/ app/
# The Gradle home (wrapper distribution and dependencies) is a cache mount, so it never lands in a layer.
# Only the boot jar is kept; the -plain jar is not runnable.
RUN --mount=type=cache,target=/root/.gradle \
    sh ./gradlew :app:bootJar --no-daemon --console=plain \
 && find app/build/libs -maxdepth 1 -name '*.jar' ! -name '*-plain.jar' -exec cp {} /src/app.jar \; \
 && test "$(find app/build/libs -maxdepth 1 -name '*.jar' ! -name '*-plain.jar' | wc -l)" -eq 1

FROM eclipse-temurin:21.0.13.1_2-jre-noble@sha256:24993b031606539deb2743c4623a63285995177fcabbf8f99378a241dddab5f7
RUN groupadd --system --gid 10001 sunvibe \
 && useradd --system --uid 10001 --gid 10001 --no-create-home --shell /usr/sbin/nologin sunvibe \
 && install -d -o 0 -g 0 -m 0755 /opt/sunvibe
# Owned by root and read-only: the process cannot change its own code. The directory exists first, or COPY --chmod would
# create it without the execute bit and the user could not reach the jar.
COPY --from=build --chown=0:0 --chmod=0444 /src/app.jar /opt/sunvibe/app.jar
USER 10001:10001
# The commit the image was built from; scripts/ops/build-api-image.sh passes it and check-api-image.sh refuses `unknown`.
# A build's own --label of this name wins over it.
ARG GIT_COMMIT=unknown
LABEL org.opencontainers.image.revision="${GIT_COMMIT}"
EXPOSE 8081
ENTRYPOINT ["java", "-jar", "/opt/sunvibe/app.jar"]
