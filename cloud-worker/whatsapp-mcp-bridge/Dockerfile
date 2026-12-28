FROM golang:1.24-bookworm AS builder
WORKDIR /src
RUN apt-get update && apt-get install -y --no-install-recommends gcc libc6-dev libsqlite3-dev && rm -rf /var/lib/apt/lists/*
COPY go.mod go.sum ./
RUN go mod download
COPY *.go ./
RUN CGO_ENABLED=1 GOOS=linux go build -o /out/whatsapp-mcp-bridge .

FROM debian:bookworm-slim
RUN apt-get update && apt-get install -y --no-install-recommends ca-certificates libsqlite3-0 ffmpeg wget && rm -rf /var/lib/apt/lists/* \
    && groupadd -r wa && useradd -r -g wa -d /data wa \
    && mkdir -p /data/store /data/media && chown -R wa:wa /data
WORKDIR /data
COPY --from=builder /out/whatsapp-mcp-bridge /usr/local/bin/whatsapp-mcp-bridge
USER wa
ENV PORT=8080 STORE_DIR=/data/store MEDIA_ROOT=/data/media
VOLUME ["/data/store"]
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=5s --start-period=15s --retries=3 \
  CMD wget -qO- http://127.0.0.1:${PORT:-8080}/healthz || exit 1
CMD ["/usr/local/bin/whatsapp-mcp-bridge"]
