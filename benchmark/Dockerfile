# syntax=docker/dockerfile:1.7
# Prahari's masking code plus the Drawerrr harness. No database, model or network at run time.
#   docker build -f benchmark/Dockerfile -t prahari-mask .
#   echo "My PAN is ABCPE1234F" | docker run --rm -i --network none prahari-mask
#   docker run --rm --network none prahari-mask benchmark

FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY backend/src/main/java/ai/prahari/pii ai/prahari/pii
# The detector needs nothing beyond java.base, so the runtime can be that small.
RUN javac --release 21 --limit-modules java.base -encoding UTF-8 -nowarn -d /classes -sourcepath . ai/prahari/pii/MaskCli.java \
    && touch /classes/.done \
    && jlink --add-modules java.base --strip-debug --no-header-files --no-man-pages --output /jre \
    && /jre/bin/java -XX:+UseSerialGC -Xshare:dump

FROM python:3.12-slim
# Harness v0.1.0 and the public cases, pinned by commit.
ARG CORE=c767cbf946afa48f11e8d9c07a983ebd4b93dc6b
ARG CASES=b05bb9c5f52d24d25e1c57fd5f3bd7e2878fda8d
RUN pip install --no-cache-dir --no-deps "https://github.com/drawerrr-challenge/eval-harness-core/archive/${CORE}.tar.gz" \
    && mkdir /opt/eval \
    && python -c "import sys,urllib.request as u; sys.stdout.buffer.write(u.urlopen(sys.argv[1]).read())" \
         "https://github.com/drawerrr-challenge/eval-data-leakage/archive/${CASES}.tar.gz" | tar xz --strip-components=1 -C /opt/eval \
    && pip install --no-cache-dir --no-deps /opt/eval
COPY --from=build /jre /opt/java
COPY --from=build /classes /app/benchmark/build/classes
COPY benchmark/adapter.py benchmark/mask benchmark/run.py benchmark/entrypoint.sh /app/benchmark/
ENV PATH="/opt/java/bin:${PATH}" DRAWERRR_NO_NETWORK=1
RUN useradd --system --home /app prahari
USER prahari
WORKDIR /app
ENTRYPOINT ["/app/benchmark/entrypoint.sh"]
