FROM eclipse-temurin:25-jdk-noble AS build
WORKDIR /src
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle gradle
RUN ./gradlew --no-daemon dependencies > /dev/null
COPY src src
# Tests run in CI's verify job (they need Docker for Testcontainers).
RUN ./gradlew --no-daemon bootJar \
 && java -Djarmode=tools -jar build/libs/app.jar extract --destination /app

# JDK 25 AOT cache: a training start in the runtime image itself (the cache only fits the exact same JVM).
# The context stops after refresh; Flyway and SQL init are off and the URLs are placeholders, so nothing is contacted.
# BuildKit sets OTEL_EXPORTER_OTLP_* (a unix socket) inside RUN; Spring Boot must not take it as its OTLP endpoint (ADR-026).
FROM gcr.io/distroless/java25-debian13:nonroot AS train
COPY --from=build /app /app
WORKDIR /app
RUN ["java", "-XX:AOTCacheOutput=/tmp/app.aot", "-Dspring.context.exit=onRefresh", \
     "-Dspring.flyway.enabled=false", "-Dspring.sql.init.mode=never", "-Dmanagement.opentelemetry.map-environment-variables=false", "-Dspring.datasource.url=jdbc:postgresql://localhost/none", \
     "-Dspring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://localhost/jwks", "-jar", "app.jar"]

# Distroless: no shell, no package manager; runs as the nonroot user (65532).
FROM gcr.io/distroless/java25-debian13:nonroot
COPY --from=build /app /app
COPY --from=train /tmp/app.aot /app/app.aot
WORKDIR /app
EXPOSE 8080
ENTRYPOINT ["java", "-XX:AOTCache=app.aot", "-jar", "app.jar"]
