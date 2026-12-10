# syntax=docker/dockerfile:1.7
# Prahari AI gateway image. Build context: backend/
#   docker build -t prahari-gateway backend

# ---------- build ----------
FROM eclipse-temurin:21-jdk AS build
WORKDIR /src

# Dependencies first, so code changes do not re-download them.
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN chmod +x mvnw && ./mvnw -B -q dependency:go-offline

COPY src/ src/
RUN ./mvnw -B -q package -DskipTests \
    && cp target/prahari-gateway-*.jar app.jar \
    && java -Djarmode=tools -jar app.jar extract --layers --destination /extracted

# ---------- embedding model (all-MiniLM-L6-v2, checksum verified) ----------
FROM eclipse-temurin:21-jdk AS model
ARG MODEL_BASE=https://media.githubusercontent.com/media/spring-projects/spring-ai/refs/heads/main/models/spring-ai-transformers/src/main/resources/onnx/all-MiniLM-L6-v2
ARG TOKENIZER_URL=https://raw.githubusercontent.com/spring-projects/spring-ai/main/models/spring-ai-transformers/src/main/resources/onnx/all-MiniLM-L6-v2/tokenizer.json
ARG MODEL_SHA256=e3dde332c13808c718680e7bf74a574e7e5d06f55bd6e1527e51509dcb8206f3
WORKDIR /models/all-MiniLM-L6-v2
RUN curl -fsSL --retry 3 -o model.onnx "${MODEL_BASE}/model.onnx" \
    && echo "${MODEL_SHA256}  model.onnx" | sha256sum -c - \
    && curl -fsSL --retry 3 -o tokenizer.json "${TOKENIZER_URL}"

# ---------- runtime ----------
FROM eclipse-temurin:21-jre
RUN groupadd --system prahari && useradd --system --gid prahari --home /app prahari \
    && apt-get update && apt-get install -y --no-install-recommends curl && rm -rf /var/lib/apt/lists/*
WORKDIR /app

COPY --from=model --chown=prahari:prahari /models /app/models
# Spring Boot layers: least-changing first for better image layer reuse.
COPY --from=build --chown=prahari:prahari /extracted/dependencies/ ./
COPY --from=build --chown=prahari:prahari /extracted/spring-boot-loader/ ./
COPY --from=build --chown=prahari:prahari /extracted/snapshot-dependencies/ ./
COPY --from=build --chown=prahari:prahari /extracted/application/ ./

ENV PORT=8080 \
    PRAHARI_EMBEDDING_MODEL_DIR=/app/models/all-MiniLM-L6-v2 \
    PRAHARI_EMBEDDING_CACHE_DIR=/tmp/prahari-onnx \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=60 -XX:+UseSerialGC -Xss512k -XX:+ExitOnOutOfMemoryError"

USER prahari
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=5s --start-period=90s --retries=3 \
    CMD curl -fsS "http://localhost:${PORT}/livez" || exit 1

ENTRYPOINT ["java", "-jar", "app.jar"]
