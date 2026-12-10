FROM --platform=$BUILDPLATFORM gradle:8.5-jdk21-alpine AS build
WORKDIR /workspace
COPY backend/helium-core/ .
RUN gradle --no-daemon :app:bootJar
RUN java -Djarmode=tools -jar /workspace/app/build/libs/*.jar extract --layers --destination /workspace/extracted \
    && mv /workspace/extracted/application/*.jar /workspace/extracted/application/helium-core.jar

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN addgroup -S helium && adduser -S helium -G helium
COPY --from=build --chown=helium:helium /workspace/extracted/dependencies/ ./
COPY --from=build --chown=helium:helium /workspace/extracted/spring-boot-loader/ ./
COPY --from=build --chown=helium:helium /workspace/extracted/snapshot-dependencies/ ./
COPY --from=build --chown=helium:helium /workspace/extracted/application/ ./
USER helium
EXPOSE 8080
# Container-aware G1GC with C2 JIT and pre-touched heap pages for low tail latency.
ENV JAVA_OPTS="-XX:InitialRAMPercentage=35.0 -XX:MaxRAMPercentage=75.0 -XX:+UseG1GC -XX:MaxGCPauseMillis=20 -XX:+AlwaysPreTouch -XX:+UseStringDeduplication -XX:+ExitOnOutOfMemoryError"
# exec makes java PID 1 so SIGTERM reaches it (graceful shutdown); override JAVA_OPTS at run time.
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/helium-core.jar"]
