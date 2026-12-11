# Two stages: build the jar with Maven, then run it on a slim JRE.
# The repo has no mvnw, so the build stage brings its own Maven.
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
RUN mvn -q -B dependency:go-offline
COPY src ./src
RUN mvn -q -B package -DskipTests

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /src/target/*.jar app.jar
# The overdue-milestone scheduler compares against "today", so the container
# has to agree with the Philippines on what day it is, not UTC.
ENV TZ=Asia/Manila
# Uploaded proofs land in /app/uploads (the attachments.dir default, relative to
# WORKDIR). Mount a volume there or every redeploy wipes them.
EXPOSE 8081
ENTRYPOINT ["java", "-jar", "app.jar"]
