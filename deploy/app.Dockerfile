# Backend image (system design section 13). Built from the repository root: prompts/ is packaged into the jar.
# Tests are not run here: CI runs them before an image is built.
FROM eclipse-temurin:25-jdk@sha256:a3004be8af9de358fb952d3535a3c3475d16d32430b9dff29f91a6fb8f9c8677 AS build
WORKDIR /src
# Without unzip the Maven wrapper fetches the .tar.gz and checks it against the .zip checksum. Build stage only.
RUN apt-get update -qq && apt-get install -y -qq --no-install-recommends curl unzip >/dev/null && rm -rf /var/lib/apt/lists/*
COPY backend/.mvn/ backend/.mvn/
COPY backend/mvnw backend/pom.xml backend/
RUN cd backend && ./mvnw -B -ntp -q dependency:go-offline
COPY prompts/ prompts/
COPY backend/src/main/ backend/src/main/
RUN cd backend && ./mvnw -B -ntp -q package -DskipTests && cp target/bughunt-backend-*.jar /app.jar

FROM eclipse-temurin:25-jre@sha256:daac5882d913911e9e6a8636545b89fa774963a97a2f18f57825d288246ff15a
RUN useradd --system --uid 10001 --no-create-home bughunt
COPY --from=build /app.jar /app/app.jar
USER 10001
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]
