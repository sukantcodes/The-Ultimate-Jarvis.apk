# Cloud deployment image for edouard-claude/whatsapp-mcp v0.2.0 (MIT + whatsmeow MPL-2.0).
# Builds wa-mcp (Rust) + wa-bridge (pure Go, CGO_ENABLED=0) from pinned upstream commit 27b6aa5
# and serves Streamable HTTP MCP on 127.0.0.1:47311 (or configured WA_SERVICE_PORT inside Docker).

FROM golang:1.26-bookworm AS bridge
RUN apt-get update && apt-get install -y --no-install-recommends git && rm -rf /var/lib/apt/lists/*
WORKDIR /src
RUN git clone https://github.com/edouard-claude/whatsapp-mcp.git repo && \
    git -C repo checkout 27b6aa5
WORKDIR /src/repo/bridge
RUN go mod download && CGO_ENABLED=0 go build -trimpath -ldflags "-s -w" -o /out/wa-bridge .

FROM rust:1-bookworm AS server
RUN apt-get update && apt-get install -y --no-install-recommends git protobuf-compiler && rm -rf /var/lib/apt/lists/*
WORKDIR /src
RUN git clone https://github.com/edouard-claude/whatsapp-mcp.git repo && \
    git -C repo checkout 27b6aa5
COPY patches/0001-jarvis-qr-output.patch /tmp/0001-jarvis-qr-output.patch
RUN git -C repo apply /tmp/0001-jarvis-qr-output.patch && rm /tmp/0001-jarvis-qr-output.patch
WORKDIR /src/repo
RUN cargo build --release --locked --bin wa-mcp && cp target/release/wa-mcp /out-wa-mcp

FROM debian:bookworm-slim
RUN apt-get update && apt-get install -y --no-install-recommends ca-certificates tzdata && rm -rf /var/lib/apt/lists/* \
    && useradd -m -u 10001 wa && mkdir -p /data && chown wa:wa /data
COPY --from=server /out-wa-mcp /usr/local/bin/wa-mcp
COPY --from=bridge /out/wa-bridge /usr/local/bin/wa-bridge
USER wa
ENV WA_DATA_DIR=/data
ENV WA_SERVICE_PORT=47311
VOLUME ["/data"]
ENTRYPOINT ["wa-mcp"]
CMD ["service", "--port", "47311"]
