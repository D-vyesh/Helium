FROM eclipse-temurin:21-jdk-alpine AS build
WORKDIR /workspace
COPY backend/helium-core/ .
RUN chmod +x ./gradlew && ./gradlew --no-daemon :app:bootJar

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN addgroup -S helium && adduser -S helium -G helium
COPY --from=build /workspace/app/build/libs/*.jar /app/helium-core.jar
USER helium
EXPOSE 8080
ENV JAVA_OPTS="-Xmx200m -Xms128m -XX:MaxMetaspaceSize=128m -XX:CompressedClassSpaceSize=64m -XX:ReservedCodeCacheSize=48m -XX:+TieredCompilation -XX:TieredStopAtLevel=1 -XX:+UseSerialGC -XX:+ExitOnOutOfMemoryError"
# exec makes java PID 1 so SIGTERM reaches it (graceful shutdown); override JAVA_OPTS at run time.
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/helium-core.jar"]
