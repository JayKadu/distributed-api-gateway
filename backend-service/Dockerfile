# syntax=docker/dockerfile:1.7
# Build context is the repository root (needs the parent pom).
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /src
COPY pom.xml .
COPY gateway/pom.xml gateway/
COPY backend-service/pom.xml backend-service/
RUN --mount=type=cache,target=/root/.m2 mvn -B -q -pl backend-service -am dependency:go-offline -DskipTests || true
COPY gateway/src gateway/src
COPY backend-service/src backend-service/src
RUN --mount=type=cache,target=/root/.m2 mvn -B -q -pl backend-service -am package -DskipTests

FROM eclipse-temurin:17-jre
RUN apt-get update && apt-get install -y --no-install-recommends curl && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY --from=build /src/backend-service/target/backend-service-1.0.0.jar app.jar
USER 1000
ENV JAVA_OPTS="-XX:MaxRAMPercentage=75 -XX:+UseG1GC"
EXPOSE 8080
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
