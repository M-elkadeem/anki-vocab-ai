# Stage 1 has the JDK and builds the program. It is thrown away afterwards.
FROM eclipse-temurin:21-jdk-alpine AS build
WORKDIR /build
COPY . .
# The cache keeps the downloaded libraries for the next build. The tests run in GitHub Actions, not here.
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -q -Dmaven.test.skip=true package \
    && java -Djarmode=tools -jar target/backend-*.jar extract --destination app \
    && mv app/backend-*.jar app/backend.jar

# Stage 2 only has what is needed to run it.
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
# The libraries change rarely, so they get their own cached layer.
COPY --from=build /build/app/lib ./lib
COPY --from=build /build/app/backend.jar .

# Do not run as root.
RUN adduser -D -H service
USER service

# Inside a container, 127.0.0.1 would mean "only this container".
ENV SERVER_ADDRESS=0.0.0.0 SERVER_PORT=8081
EXPOSE 8081
HEALTHCHECK --interval=30s --timeout=3s --start-period=90s --start-interval=2s \
    CMD wget -q -O /dev/null http://127.0.0.1:8081/actuator/health

CMD ["java", "-XX:MaxRAMPercentage=50", "-XX:+UseSerialGC", "-jar", "backend.jar"]
