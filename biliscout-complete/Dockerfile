FROM node:22-bookworm-slim AS frontend
WORKDIR /work
COPY web/package*.json ./
RUN npm ci --no-audit --no-fund
COPY web/ ./
RUN npm run build

FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /work
RUN mkdir -p /root/.m2 && printf '<settings><mirrors><mirror><id>aliyun</id><mirrorOf>central</mirrorOf><url>https://maven.aliyun.com/repository/public</url></mirror></mirrors></settings>\n' > /root/.m2/settings.xml
COPY pom.xml ./
RUN --mount=type=cache,target=/root/.m2/repository mvn -B dependency:go-offline
COPY src/ src/
COPY --from=frontend /work/dist/ web/dist/
RUN --mount=type=cache,target=/root/.m2/repository mvn -B -o -DskipTests package

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /work/target/biliscout-0.0.1-SNAPSHOT.jar /app/biliscout.jar
RUN mkdir /app/data && chown -R 10001:10001 /app
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/biliscout.jar"]
