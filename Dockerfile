# syntax=docker/dockerfile:1

# --- Stage 1: Build ---
FROM eclipse-temurin:21-jdk AS builder
WORKDIR /workspace

# Copy Maven wrapper and pom first for better layer caching
COPY mvnw pom.xml ./
COPY .mvn .mvn
RUN chmod +x mvnw && ./mvnw -B dependency:go-offline

# Copy source and package the fat JAR (skip tests during image build)
COPY src src
RUN ./mvnw -B package -DskipTests

# --- Stage 2: Runtime ---
# Use Debian/Ubuntu-based JRE (not Alpine/musl) because ONNX Runtime & DJL Tokenizers use native glibc libs
FROM eclipse-temurin:21-jre AS runtime
WORKDIR /app

# Run as non-root user with writable cache directory for local ONNX embedding model
RUN groupadd --system appgroup && useradd --system --gid appgroup --create-home appuser \
    && mkdir -p /home/appuser/.cache/spring-ai-transformers \
    && chown -R appuser:appgroup /app /home/appuser/.cache

COPY --from=builder --chown=appuser:appgroup /workspace/target/*.jar /app/app.jar

USER appuser

ENV HOME=/home/appuser
ENV SPRING_AI_EMBEDDING_TRANSFORMER_CACHE_DIRECTORY=/home/appuser/.cache/spring-ai-transformers

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
