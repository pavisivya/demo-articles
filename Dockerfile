# syntax=docker/dockerfile:1.7
#
# Stages:
#   build   - compile with the Maven wrapper (dependencies cached between builds)
#   test    - run all tests + coverage gate:  docker build --target test .
#   extract - split the Spring Boot jar into layers for better image caching
#   runtime - small JRE image, non-root (default target)

ARG JDK_IMAGE=eclipse-temurin:21-jdk
ARG JRE_IMAGE=eclipse-temurin:21-jre

########## build ##########
FROM ${JDK_IMAGE} AS build
WORKDIR /workspace

# Wrapper + pom first, so dependency download is cached until pom.xml changes.
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN --mount=type=cache,target=/root/.m2 \
    chmod +x mvnw && ./mvnw -B -q dependency:go-offline

COPY src/ src/
RUN --mount=type=cache,target=/root/.m2 \
    ./mvnw -B -q package -DskipTests

########## test ##########
FROM build AS test
RUN --mount=type=cache,target=/root/.m2 \
    ./mvnw -B verify

########## extract ##########
FROM ${JRE_IMAGE} AS extract
WORKDIR /extract
COPY --from=build /workspace/target/articles-demo-*.jar app.jar
RUN java -Djarmode=tools -jar app.jar extract --layers --launcher --destination layers

########## runtime ##########
FROM ${JRE_IMAGE} AS runtime

LABEL org.opencontainers.image.title="articles-demo" \
      org.opencontainers.image.description="Author history service backed by the jsonmock articles APIs"

RUN groupadd --system app && useradd --system --gid app --no-create-home --shell /usr/sbin/nologin app
WORKDIR /app

# Least- to most-frequently changing layers.
COPY --from=extract /extract/layers/dependencies/ ./
COPY --from=extract /extract/layers/spring-boot-loader/ ./
COPY --from=extract /extract/layers/snapshot-dependencies/ ./
COPY --from=extract /extract/layers/application/ ./

USER app:app

# Container-aware memory; override with JAVA_TOOL_OPTIONS / JAVA_OPTS at deploy time.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError" \
    SERVER_PORT=8080

EXPOSE 8080

HEALTHCHECK --interval=15s --timeout=3s --start-period=20s --retries=3 \
    CMD curl -fsS "http://localhost:${SERVER_PORT}/actuator/health/readiness" || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS org.springframework.boot.loader.launch.JarLauncher \"$@\"", "--"]
