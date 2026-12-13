# ============================================
# MDF Backend - Build Stage
# Java 21 + Gradle
# ============================================

FROM eclipse-temurin:21-jdk AS build

WORKDIR /workspace

# Copy Gradle configuration first for dependency caching.
COPY gradlew ./
COPY gradle ./gradle
COPY settings.gradle.kts ./
COPY build.gradle.kts ./
COPY gradle.properties ./

# Ensure Gradle wrapper is executable.
RUN chmod +x ./gradlew

# Copy application source.
COPY src ./src

# Build the Ktor fat JAR.
RUN ./gradlew --no-daemon clean buildFatJar


# ============================================
# MDF Backend - Runtime Stage
# Java 21 JRE
# ============================================

FROM eclipse-temurin:21-jre

WORKDIR /app

# Run as a non-root user.
RUN useradd --system --uid 10001 --create-home mdfapp

# Copy the generated Ktor fat JAR.
COPY --from=build --chown=mdfapp:mdfapp \
    /workspace/build/libs/*-all.jar \
    /app/mdfapi.jar

USER mdfapp

# Render's default web service port.
EXPOSE 10000

# Start Ktor.
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-jar", "/app/mdfapi.jar"]
