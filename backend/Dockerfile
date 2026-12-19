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
RUN curl -fsSL --retry 3 --retry-all-errors -o model.onnx "${MODEL_BASE}/model.onnx" \
    && echo "${MODEL_SHA256}  model.onnx" | sha256sum -c - \
    && curl -fsSL --retry 3 --retry-all-errors -o tokenizer.json "${TOKENIZER_URL}"

# ---------- name model (distilbert-NER int8, opt-in, checksums verified) ----------
# Same pinned revision and checksums as scripts/fetch-name-model.sh. Always in the image; it is
# loaded only when PRAHARI_PII_NAMES_ENABLED=true (ADR-0015).
ARG NAMES_BASE=https://huggingface.co/onnx-community/distilbert-NER-ONNX/resolve/3a19fe9404a4469d91aa3d551558a97f68872f67
WORKDIR /models/distilbert-NER
RUN curl -fsSL --retry 3 --retry-all-errors -o model_int8.onnx "${NAMES_BASE}/onnx/model_int8.onnx" \
    && curl -fsSL --retry 3 --retry-all-errors -o tokenizer.json "${NAMES_BASE}/tokenizer.json" \
    && curl -fsSL --retry 3 --retry-all-errors -o config.json "${NAMES_BASE}/config.json" \
    && printf '%s  %s\n' \
        9419a876387ff2bbe5f21ab7429c7bef93eac86c50353390d4d8fca6e4a210d8 model_int8.onnx \
        cb26b43c98e8266ae3e99c2a583cf8315d73b33a17e6b20b4df7ff1f22392d34 tokenizer.json \
        f109facddb205dac712adf5877e4315fae62041bc0916fe808d92abdb594d1fe config.json \
       | sha256sum -c -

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

# Render free tier: 512 MB for the whole process, heap and native memory together.
# Measured in a 512 MB / 0.1 CPU container (Render's free plan), fresh database:
#   peak during startup ~335 MB (cgroup total, page cache included); ~305 MB anonymous after demo runs.
# The model loads natively from its file (never through the heap), so a 45% heap (~230 MB) is
# plenty: ~35-60 MB is live. Before Dec 2026 the Spring AI wrapper read the model into the heap
# and needed 60%; at 0.1 CPU that version passed 512 MB during startup and was killed.
# With PRAHARI_PII_NAMES_ENABLED=true the name model adds ~110 MB: peak 479 MB, ~450 MB steady
# (measured the same way, Dec 2026; ADR-0015). It is off by default for that reason.
# G1's periodic collection hands memory back to the OS after a burst.
# C1-only JIT and two malloc arenas cut native overhead. Several virtual-thread carriers keep
# a pinned native call (ONNX embedding) from stalling every request on a fractional CPU.
ENV PORT=8080 \
    PRAHARI_EMBEDDING_MODEL_DIR=/app/models/all-MiniLM-L6-v2 \
    PRAHARI_PII_NAMES_MODEL_DIR=/app/models/distilbert-NER \
    MALLOC_ARENA_MAX=2 \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=45 -XX:+UseG1GC -XX:G1PeriodicGCInterval=30000 -XX:MinHeapFreeRatio=10 -XX:MaxHeapFreeRatio=30 -XX:ParallelGCThreads=1 -XX:ConcGCThreads=1 -XX:MaxMetaspaceSize=160m -XX:ReservedCodeCacheSize=64m -XX:MaxDirectMemorySize=64m -XX:TieredStopAtLevel=1 -Xss512k -XX:+ExitOnOutOfMemoryError -Djdk.virtualThreadScheduler.parallelism=4"

USER prahari
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=5s --start-period=90s --retries=3 \
    CMD curl -fsS "http://localhost:${PORT}/livez" || exit 1

ENTRYPOINT ["java", "-jar", "app.jar"]
