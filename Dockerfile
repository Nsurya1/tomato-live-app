# syntax=docker/dockerfile:1

FROM maven:3.9.9-eclipse-temurin-23-alpine AS builder
WORKDIR /workspace

COPY pom.xml .
RUN mvn -B -q dependency:go-offline

COPY src ./src
RUN mvn -B -DskipTests package

FROM eclipse-temurin:23-jre-alpine
WORKDIR /app

RUN addgroup -S tomato && adduser -S tomato -G tomato \
    && apk add --no-cache curl

COPY --from=builder /workspace/target/tomato-live-*.jar /app/app.jar
RUN chown -R tomato:tomato /app

USER tomato
EXPOSE 8080

HEALTHCHECK --interval=15s --timeout=5s --start-period=30s --retries=5 \
  CMD curl -fsS http://localhost:8080/actuator/health || exit 1

ENTRYPOINT ["java", "-XX:+UseSerialGC", "-Xms128m", "-Xmx256m", "-XX:MaxMetaspaceSize=160m", "-XX:ReservedCodeCacheSize=64m", "-Xss512k", "-Djava.security.egd=file:/dev/./urandom", "-jar", "/app/app.jar"]
