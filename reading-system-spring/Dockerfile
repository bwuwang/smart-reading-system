# ============================================================
# Spring Boot Backend — Multi-stage Docker Build
# ============================================================

# ---- Stage 1: Build ----
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build
COPY pom.xml .
# Pre-download dependencies (cached layer)
RUN mvn dependency:go-offline -B -q
COPY src/ src/
RUN mvn package -DskipTests -B -q

# ---- Stage 2: Run ----
FROM eclipse-temurin:17-jre-jammy
WORKDIR /app

# Create non-root user
RUN useradd -m -u 1000 spring && chown spring:spring /app
USER spring

COPY --from=build /build/target/*.jar app.jar

EXPOSE 8001

HEALTHCHECK --interval=30s --timeout=10s --retries=3 \
  CMD curl -f http://localhost:8001/api/csrf/ || exit 1

ENTRYPOINT ["java", "-jar", "app.jar"]
