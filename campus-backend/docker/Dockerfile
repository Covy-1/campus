FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY . .
RUN mvn -B -ntp -pl campus-bootstrap,campus-worker -am -DskipTests package

FROM eclipse-temurin:21-jre-alpine AS runtime
WORKDIR /app
USER 10001
ENTRYPOINT ["java", "-jar", "/app/app.jar"]

FROM runtime AS api
COPY --from=build /src/campus-bootstrap/target/campus-bootstrap-1.0.0-SNAPSHOT.jar /app/app.jar

FROM runtime AS worker
COPY --from=build /src/campus-worker/target/campus-worker-1.0.0-SNAPSHOT.jar /app/app.jar
