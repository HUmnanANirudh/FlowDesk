# Build context is the repository root:  docker build -f notification-service/Dockerfile .
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
COPY proto proto
COPY notification-service notification-service
COPY main-service main-service
RUN --mount=type=cache,target=/root/.m2 mvn -B -q -pl notification-service -am package -DskipTests

FROM eclipse-temurin:21-jre
RUN useradd --system --uid 10001 app
WORKDIR /app
COPY --from=build /src/notification-service/target/notification-service-*.jar app.jar
USER app
EXPOSE 9090
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]
