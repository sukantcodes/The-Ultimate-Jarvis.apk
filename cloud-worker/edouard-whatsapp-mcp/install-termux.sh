#!/data/data/com.termux/files/usr/bin/bash
# Installs and manages edouard-claude/whatsapp-mcp v0.2.0 (MIT + whatsmeow MPL-2.0)
# inside JARVIS's existing Termux environment.
# Zero manual copy-paste required: JARVIS invokes this script via com.termux.RUN_COMMAND.
set -euo pipefail

UPSTREAM_URL="https://github.com/edouard-claude/whatsapp-mcp.git"
UPSTREAM_REF="27b6aa5"
BASE_DIR="${HOME}/.local/share/jarvis-wa-mcp"
SRC_DIR="${BASE_DIR}/src"
BIN_DIR="${BASE_DIR}/bin"
DATA_DIR="${BASE_DIR}/data"
LOG_DIR="${BASE_DIR}/logs"
PORT="${WA_SERVICE_PORT:-47311}"
SUP_SCRIPT="${BASE_DIR}/supervisor.sh"
BOOT_SCRIPT="${HOME}/.termux/boot/jarvis-wa-mcp.sh"

mkdir -p "${BIN_DIR}" "${DATA_DIR}" "${LOG_DIR}" "${HOME}/.termux/boot"

ensure_deps() {
  local missing=()
  command -v git >/dev/null 2>&1 || missing+=("git")
  command -v go >/dev/null 2>&1 || missing+=("golang")
  command -v cargo >/dev/null 2>&1 || missing+=("rust")
  command -v protoc >/dev/null 2>&1 || missing+=("protobuf")
  command -v curl >/dev/null 2>&1 || missing+=("curl")
  command -v flock >/dev/null 2>&1 || missing+=("util-linux")
  if (( ${#missing[@]} > 0 )); then
    echo "JARVIS_STAGE:installing_dependencies:${missing[*]}"
    pkg update -y
    pkg install -y "${missing[@]}"
  fi
  echo "JARVIS_TOOLCHAIN:go=$(go version | awk '{print $3}'):rustc=$(rustc --version | awk '{print $2}'):protoc=$(protoc --version | awk '{print $2}'):arch=$(uname -m)"
}

build_upstream() {
  if [[ ! -d "${SRC_DIR}/.git" ]]; then
    echo "JARVIS_STAGE:cloning_upstream"
    git clone --depth=20 "${UPSTREAM_URL}" "${SRC_DIR}"
  fi
  git -C "${SRC_DIR}" fetch --depth=20 origin "${UPSTREAM_REF}" || true
  git -C "${SRC_DIR}" checkout -f "${UPSTREAM_REF}"

  # Apply minimal opt-in raw QR output patch (idempotent, gated by WA_EMIT_RAW_QR=1).
  if [[ -f "${BASE_DIR}/0001-jarvis-qr-output.patch" ]]; then
    if git -C "${SRC_DIR}" apply --check "${BASE_DIR}/0001-jarvis-qr-output.patch" 2>/dev/null; then
      git -C "${SRC_DIR}" apply "${BASE_DIR}/0001-jarvis-qr-output.patch"
      echo "JARVIS_PATCH:applied"
    fi
  fi

  echo "JARVIS_STAGE:building_wa_bridge"
  (
    cd "${SRC_DIR}/bridge"
    CGO_ENABLED=0 go build -trimpath -ldflags "-s -w" -o "${BIN_DIR}/wa-bridge.new" .
    mv "${BIN_DIR}/wa-bridge.new" "${BIN_DIR}/wa-bridge"
    chmod +x "${BIN_DIR}/wa-bridge"
  )

  echo "JARVIS_STAGE:building_wa_mcp"
  (
    cd "${SRC_DIR}"
    cargo build --release --locked --bin wa-mcp
    cp target/release/wa-mcp "${BIN_DIR}/wa-mcp.new"
    mv "${BIN_DIR}/wa-mcp.new" "${BIN_DIR}/wa-mcp"
    chmod +x "${BIN_DIR}/wa-mcp"
  )
}

write_supervisor() {
  cat > "${SUP_SCRIPT}" <<'SUPEOF'
#!/data/data/com.termux/files/usr/bin/bash
set -u
BASE_DIR="${HOME}/.local/share/jarvis-wa-mcp"
BIN="${BASE_DIR}/bin/wa-mcp"
BRIDGE="${BASE_DIR}/bin/wa-bridge"
DATA="${BASE_DIR}/data"
LOG="${BASE_DIR}/logs/wa-mcp.log"
LOCK="${BASE_DIR}/supervisor.lock"
PIDFILE="${BASE_DIR}/supervisor.pid"
CHILD_PIDFILE="${BASE_DIR}/wa-mcp.pid"
STOPFILE="${BASE_DIR}/stop.requested"
PORT="${WA_SERVICE_PORT:-47311}"

mkdir -p "${DATA}" "${BASE_DIR}/logs"
rm -f "${STOPFILE}"

exec 9>"${LOCK}"
if ! flock -n 9; then
  echo "JARVIS_SUPERVISOR:already_running"
  exit 0
fi

echo "$$" > "${PIDFILE}"
command -v termux-wake-lock >/dev/null 2>&1 && termux-wake-lock >/dev/null 2>&1 || true

cleanup() {
  if [[ -f "${CHILD_PIDFILE}" ]]; then
    kill "$(cat "${CHILD_PIDFILE}" 2>/dev/null)" 2>/dev/null || true
    rm -f "${CHILD_PIDFILE}"
  fi
  rm -f "${PIDFILE}"
  command -v termux-wake-unlock >/dev/null 2>&1 && termux-wake-unlock >/dev/null 2>&1 || true
}
trap cleanup EXIT INT TERM

backoff=2
while [[ ! -f "${STOPFILE}" ]]; do
  "${BIN}" --data-dir "${DATA}" --bridge "${BRIDGE}" service --port "${PORT}" >> "${LOG}" 2>&1 &
  child=$!
  echo "${child}" > "${CHILD_PIDFILE}"
  wait "${child}"
  rc=$?
  rm -f "${CHILD_PIDFILE}"
  if [[ -f "${STOPFILE}" ]]; then
    break
  fi
  echo "$(date -Iseconds) wa-mcp exited with code ${rc}; restarting in ${backoff}s" >> "${LOG}"
  sleep "${backoff}"
  backoff=$(( backoff * 2 ))
  if (( backoff > 120 )); then backoff=120; fi
done
SUPEOF
  chmod +x "${SUP_SCRIPT}"

  cat > "${BOOT_SCRIPT}" <<'BOOTEOF'
#!/data/data/com.termux/files/usr/bin/bash
BASE_DIR="${HOME}/.local/share/jarvis-wa-mcp"
if [[ -f "${BASE_DIR}/enabled" && -x "${BASE_DIR}/supervisor.sh" ]]; then
  nohup "${BASE_DIR}/supervisor.sh" >/dev/null 2>&1 &
fi
BOOTEOF
  chmod +x "${BOOT_SCRIPT}"
}

ensure_deps
build_upstream
write_supervisor
"${BIN_DIR}/wa-mcp" --data-dir "${DATA_DIR}" --bridge "${BIN_DIR}/wa-bridge" doctor || true
echo "JARVIS_INSTALL:ok"
