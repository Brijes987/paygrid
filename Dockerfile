# One Dockerfile for every service. Build a service with:
#   docker build --build-arg MODULE=ledger-service -t paygrid/ledger-service:0.1.0 .
# Stage 1 compiles only that module (and the shared libraries it needs); stage 2 is a small JRE image.

FROM maven:3.9.9-eclipse-temurin-21 AS build
ARG MODULE
WORKDIR /src
COPY . .
# the cache mount keeps downloaded dependencies between builds, so the second service builds much faster
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -q -pl ${MODULE} -am -DskipTests package

FROM eclipse-temurin:21-jre
ARG MODULE
# run as a normal user, never as root
RUN useradd --system --uid 10001 --no-create-home paygrid \
 && mkdir /data && chown paygrid /data
WORKDIR /app
COPY --from=build /src/${MODULE}/target/${MODULE}-*.jar app.jar
USER paygrid
# small heap so several services fit on a laptop; override with JAVA_OPTS. UTC because Postgres rejects some local zones.
ENV JAVA_OPTS="-Xmx200m -XX:+UseSerialGC -Duser.timezone=UTC"
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
