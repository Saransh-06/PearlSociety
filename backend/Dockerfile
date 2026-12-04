# ============================================================
# Pearl Society API — Dockerfile
# ============================================================
# Multi-stage build: Maven build → JRE runtime
# ============================================================

# --- Stage 1: Build ---
FROM eclipse-temurin:21-jdk AS build

WORKDIR /app

# Copy Maven wrapper and pom first for layer caching
COPY pom.xml ./
COPY .mvn .mvn
COPY mvnw ./
RUN chmod +x mvnw

# Download dependencies (cached if pom.xml unchanged)
RUN ./mvnw dependency:go-offline -B

# Copy source and build
COPY src ./src
RUN ./mvnw package -DskipTests -B

# --- Stage 2: Runtime ---
FROM eclipse-temurin:21-jre

WORKDIR /app

# Create non-root user
RUN groupadd -r pearl && useradd -r -g pearl pearl

# Copy built JAR
COPY --from=build /app/target/*.jar app.jar

# Set ownership
RUN chown -R pearl:pearl /app

USER pearl

# Render / Cloud Run inject PORT env var (default 8080)
ENV PORT=8080
EXPOSE 8080

# JVM tuning for containers
ENV JAVA_OPTS="-XX:+UseContainerSupport -XX:MaxRAMPercentage=75.0 -Djava.security.egd=file:/dev/./urandom"

ENTRYPOINT ["sh", "-c", "java ${JAVA_OPTS} -Dserver.address=0.0.0.0 -Dserver.port=${PORT} -jar app.jar"]
