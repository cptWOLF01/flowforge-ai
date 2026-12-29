FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
COPY src src
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp package -DskipTests
FROM eclipse-temurin:21-jre-alpine
RUN apk --no-cache upgrade
COPY --from=build /app/target/flowforge-*.jar /app.jar
USER 1000
ENTRYPOINT ["java","-jar","/app.jar"]
