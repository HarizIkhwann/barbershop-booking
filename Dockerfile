# One image: Spring Boot serves both the API and the built React page.
FROM node:24 AS frontend
WORKDIR /frontend
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci
COPY frontend/ ./
RUN npm run build

FROM eclipse-temurin:17-jdk AS backend
WORKDIR /backend
COPY backend/ ./
COPY --from=frontend /frontend/dist/ src/main/resources/static/
# Tests are skipped here: they need Docker, and CI already runs them.
RUN chmod +x mvnw && ./mvnw -B -q package -DskipTests

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=backend /backend/target/*.jar app.jar
# Sized for a 512 MB instance. Stopping at the first compiler tier starts much faster on 0.1 CPU.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=60 -XX:+UseSerialGC -XX:TieredStopAtLevel=1"
USER 1000
ENTRYPOINT ["java", "-jar", "app.jar"]
