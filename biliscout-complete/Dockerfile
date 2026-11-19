FROM node:22-bookworm-slim AS frontend
WORKDIR /work
COPY web/package*.json ./
RUN npm ci --no-audit --no-fund
COPY web/ ./
RUN npm run build

FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /work
COPY pom.xml ./
COPY src/ src/
COPY --from=frontend /work/dist/ web/dist/
RUN mvn -B -DskipTests package

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /work/target/biliscout-0.0.1-SNAPSHOT.jar /app/biliscout.jar
RUN mkdir /app/data && chown -R 10001:10001 /app
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/biliscout.jar"]
