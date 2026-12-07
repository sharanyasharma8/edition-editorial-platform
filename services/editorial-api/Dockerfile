FROM maven:3.9.11-eclipse-temurin-21 AS build
WORKDIR /workspace

COPY pom.xml ./
COPY src ./src
RUN mvn -B -ntp -f pom.xml clean package -DskipTests

FROM eclipse-temurin:21-jre
WORKDIR /app

RUN groupadd --system --gid 10001 edition \
    && useradd --system --uid 10001 --gid edition --home-dir /app edition

COPY --from=build --chown=edition:edition /workspace/target/edition-editorial-api-0.1.0-SNAPSHOT.jar /app/app.jar

USER 10001:10001
EXPOSE 8081
ENV SERVER_PORT=8081
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-jar", "/app/app.jar"]
