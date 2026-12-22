# syntax=docker/dockerfile:1

# ---------- Stage 1: build ----------
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /workspace

# Cache dependencies first
COPY pom.xml .
COPY wallet-core/pom.xml wallet-core/pom.xml
COPY matching-engine/pom.xml matching-engine/pom.xml
COPY server/pom.xml server/pom.xml
RUN mvn -B -q -pl server -am dependency:go-offline || true

# Build the project
COPY wallet-core/src wallet-core/src
COPY matching-engine/src matching-engine/src
COPY server/src server/src
RUN mvn -B -q clean package -DskipTests

# ---------- Stage 2: runtime ----------
FROM eclipse-temurin:21-jre AS runtime
WORKDIR /app

RUN useradd --system --uid 10001 --create-home web3forge
USER web3forge

COPY --from=build /workspace/server/target/web3forge-server.jar /app/web3forge-server.jar

EXPOSE 8080
ENV JAVA_OPTS="-XX:MaxRAMPercentage=75.0"

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/web3forge-server.jar"]
