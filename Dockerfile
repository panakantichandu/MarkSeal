# syntax=docker/dockerfile:1

# ---- Build: compile and package. The tests run in CI (they need PostgreSQL and Node.js). ----
FROM maven:3.10.2-eclipse-temurin-27 AS build
WORKDIR /src
COPY pom.xml ./
COPY merkle/pom.xml merkle/
COPY app/pom.xml app/
COPY merkle/src merkle/src
COPY app/src app/src
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -q -DskipTests package \
 && cp app/target/markseal-app-*.jar /src/app.jar

# ---- Run: JRE only, non-root, sized for a 512 MB instance. ----
FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S markseal && adduser -S -G markseal -H -s /sbin/nologin markseal
WORKDIR /app
# Owned by root and not writable by the app user.
COPY --from=build /src/app.jar /app/app.jar
USER markseal
# SerialGC: one small heap, no GC threads. 60% of the container's memory for the heap leaves
# the rest for metaspace, thread stacks and code cache. Crash fast rather than limp on OOM.
ENV JAVA_TOOL_OPTIONS="-XX:+UseSerialGC -XX:MaxRAMPercentage=60 -XX:+ExitOnOutOfMemoryError"
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
