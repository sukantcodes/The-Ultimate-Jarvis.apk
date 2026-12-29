#!/data/data/com.termux/files/usr/bin/bash
# Canonical installer for edouard-claude/whatsapp-mcp v0.2.0 (MIT + whatsmeow MPL-2.0)
# inside JARVIS's active Termux environment.
#
# Guarantees:
# - Content-aware persistent build caching (CARGO_HOME, CARGO_TARGET_DIR, GOMODCACHE, GOCACHE).
# - Per-component fingerprints (bridge vs mcp): skips compilation when unchanged and healthy.
# - Zero false success: strict doctor exit-code verification; verifies executables, version output,
#   arch, and exits non-zero on any failure.
# - Persistent caches are never wiped during normal install or repair.
# - Emits structured JARVIS_STAGE / JARVIS_CACHE / JARVIS_META lines (no fake percentages).
set -euo pipefail

UPSTREAM_URL="https://github.com/edouard-claude/whatsapp-mcp.git"
UPSTREAM_REF="${WA_UPSTREAM_REF:-27b6aa5}"
BASE_DIR="${HOME}/.local/share/jarvis-wa-mcp"
SRC_DIR="${BASE_DIR}/src"
BIN_DIR="${BASE_DIR}/bin"
DATA_DIR="${BASE_DIR}/data"
LOG_DIR="${BASE_DIR}/logs"
CACHE_DIR="${BASE_DIR}/cache"
META_DIR="${BASE_DIR}/meta"
PATCH_FILE="${BASE_DIR}/0001-jarvis-qr-output.patch"
SUP_SCRIPT="${BASE_DIR}/supervisor.sh"
BOOT_SCRIPT="${HOME}/.termux/boot/jarvis-wa-mcp.sh"

# Persistent toolchain caches (never destroyed during normal install or repair).
export GOMODCACHE="${CACHE_DIR}/gomod"
export GOCACHE="${CACHE_DIR}/gocache"
export CARGO_HOME="${CACHE_DIR}/cargo"
export CARGO_TARGET_DIR="${CACHE_DIR}/cargo-target"

GO_BUILD_FLAGS="-trimpath -ldflags=-s -ldflags=-w"
CARGO_BUILD_FLAGS="--release --locked --bin wa-mcp"

BRIDGE_CACHE_STATUS="miss"
MCP_CACHE_STATUS="miss"
BRIDGE_MS=0
MCP_MS=0

mkdir -p "${BIN_DIR}" "${DATA_DIR}" "${LOG_DIR}" "${CACHE_DIR}" "${META_DIR}" \
  "${GOMODCACHE}" "${GOCACHE}" "${CARGO_HOME}" "${CARGO_TARGET_DIR}" \
  "${HOME}/.termux/boot"

now_ms() {
  date +%s%3N 2>/dev/null || echo "$(( $(date +%s) * 1000 ))"
}

sha256_str() {
  printf '%s' "$1" | sha256sum | awk '{print $1}'
}

detect_env() {
  echo "JARVIS_STAGE:env_detect"
  ARCH="$(uname -m 2>/dev/null || echo unknown)"
  if [[ -z "${PREFIX:-}" || ! -d "${PREFIX}" ]]; then
    echo "JARVIS_ERROR:termux_prefix_missing"
    echo "This installer must run inside Termux (PREFIX not set)."
    exit 2
  fi
  if ! command -v pkg >/dev/null 2>&1; then
    echo "JARVIS_ERROR:pkg_missing"
    echo "Termux package manager (pkg) not found in active terminal environment."
    exit 2
  fi
  if [[ "${ARCH}" != "aarch64" && "${ARCH}" != "arm64" && "${ARCH}" != "armv7l" && "${ARCH}" != "armv8l" ]]; then
    echo "JARVIS_WARN:unexpected_arch:${ARCH}"
  fi
  echo "JARVIS_ENV:arch=${ARCH}:prefix=${PREFIX}"
}

ensure_deps() {
  local missing=()
  command -v git >/dev/null 2>&1 || missing+=("git")
  command -v go >/dev/null 2>&1 || missing+=("golang")
  command -v cargo >/dev/null 2>&1 || missing+=("rust")
  command -v protoc >/dev/null 2>&1 || missing+=("protobuf")
  command -v curl >/dev/null 2>&1 || missing+=("curl")
  command -v flock >/dev/null 2>&1 || missing+=("util-linux")
  command -v sha256sum >/dev/null 2>&1 || missing+=("coreutils")
  if (( ${#missing[@]} > 0 )); then
    echo "JARVIS_STAGE:deps:${missing[*]}"
    pkg update -y
    pkg install -y "${missing[@]}"
  fi
  GO_VER="$(go version | awk '{print $3}')"
  RUST_VER="$(rustc --version | awk '{print $2}')"
  PROTOC_VER="$(protoc --version | awk '{print $2}')"
  ARCH="$(uname -m)"
  echo "JARVIS_TOOLCHAIN:go=${GO_VER}:rustc=${RUST_VER}:protoc=${PROTOC_VER}:arch=${ARCH}"
}

verify_binary_arch() {
  local bin="$1"
  local arch="$2"
  [[ -x "${bin}" ]] || { echo "JARVIS_ERROR:binary_missing_or_not_exec:${bin}"; return 1; }
  if command -v file >/dev/null 2>&1; then
    local desc
    desc="$(file -b "${bin}" 2>/dev/null || true)"
    case "${arch}" in
      aarch64|arm64)
        if [[ -n "${desc}" && "${desc}" != *"ARM aarch64"* && "${desc}" != *"aarch64"* ]]; then
          echo "JARVIS_ERROR:arch_mismatch:${bin}:${desc}"
          return 1
        fi
        ;;
      armv7l|armv8l)
        if [[ -n "${desc}" && "${desc}" != *"ARM"* ]]; then
          echo "JARVIS_ERROR:arch_mismatch:${bin}:${desc}"
          return 1
        fi
        ;;
    esac
  fi
  # Ensure it is not an x86_64 glibc desktop binary on Android/Bionic.
  if [[ -x "${bin}" ]]; then
    if ! "${bin}" --help >/dev/null 2>&1 && ! "${bin}" -h >/dev/null 2>&1 && ! "${bin}" --version >/dev/null 2>&1; then
      echo "JARVIS_ERROR:binary_exec_check_failed:${bin}"
      return 1
    fi
  fi
  return 0
}

sync_source() {
  echo "JARVIS_STAGE:source_verify"
  if [[ ! -d "${SRC_DIR}/.git" ]]; then
    git clone --depth=20 "${UPSTREAM_URL}" "${SRC_DIR}"
  fi
  local cur_commit
  cur_commit="$(git -C "${SRC_DIR}" rev-parse --short HEAD 2>/dev/null || true)"
  if [[ "${cur_commit}" != "${UPSTREAM_REF}"* ]]; then
    git -C "${SRC_DIR}" fetch --depth=20 origin "${UPSTREAM_REF}" || true
    git -C "${SRC_DIR}" checkout -f "${UPSTREAM_REF}"
  fi
  RESOLVED_COMMIT="$(git -C "${SRC_DIR}" rev-parse HEAD)"

  PATCH_HASH="none"
  if [[ -f "${PATCH_FILE}" ]]; then
    PATCH_HASH="$(sha256sum "${PATCH_FILE}" | awk '{print $1}')"
    if git -C "${SRC_DIR}" apply --check "${PATCH_FILE}" 2>/dev/null; then
      git -C "${SRC_DIR}" apply "${PATCH_FILE}"
      echo "JARVIS_PATCH:applied"
    elif git -C "${SRC_DIR}" apply --reverse --check "${PATCH_FILE}" 2>/dev/null; then
      echo "JARVIS_PATCH:already_applied"
    else
      echo "JARVIS_ERROR:patch_conflict"
      echo "Could not apply 0001-jarvis-qr-output.patch cleanly on ${RESOLVED_COMMIT}."
      exit 3
    fi
  fi
}

build_bridge_cached() {
  local fp
  fp="$(sha256_str "bridge|${RESOLVED_COMMIT}|${GO_VER}|${ARCH}|CGO_ENABLED=0|${GO_BUILD_FLAGS}")"
  local fp_file="${META_DIR}/bridge.fingerprint"
  local bin="${BIN_DIR}/wa-bridge"

  if [[ -x "${bin}" && -f "${fp_file}" && "$(cat "${fp_file}" 2>/dev/null)" == "${fp}" ]]; then
    if verify_binary_arch "${bin}" "${ARCH}"; then
      BRIDGE_CACHE_STATUS="hit"
      echo "JARVIS_CACHE:bridge=hit"
      return 0
    fi
  fi

  BRIDGE_CACHE_STATUS="miss"
  echo "JARVIS_CACHE:bridge=miss"
  echo "JARVIS_STAGE:building_bridge"
  local t0 t1
  t0="$(now_ms)"
  (
    cd "${SRC_DIR}/bridge"
    CGO_ENABLED=0 go build -trimpath -ldflags "-s -w" -o "${bin}.new" .
    mv "${bin}.new" "${bin}"
    chmod +x "${bin}"
  )
  t1="$(now_ms)"
  BRIDGE_MS="$(( t1 - t0 ))"
  verify_binary_arch "${bin}" "${ARCH}"
  printf '%s' "${fp}" > "${fp_file}"
}

build_mcp_cached() {
  local fp
  fp="$(sha256_str "mcp|${RESOLVED_COMMIT}|${PATCH_HASH}|${RUST_VER}|${PROTOC_VER}|${ARCH}|${CARGO_BUILD_FLAGS}")"
  local fp_file="${META_DIR}/mcp.fingerprint"
  local bin="${BIN_DIR}/wa-mcp"

  if [[ -x "${bin}" && -f "${fp_file}" && "$(cat "${fp_file}" 2>/dev/null)" == "${fp}" ]]; then
    if verify_binary_arch "${bin}" "${ARCH}"; then
      MCP_CACHE_STATUS="hit"
      echo "JARVIS_CACHE:mcp=hit"
      return 0
    fi
  fi

  MCP_CACHE_STATUS="miss"
  echo "JARVIS_CACHE:mcp=miss"
  echo "JARVIS_STAGE:building_mcp"
  local t0 t1
  t0="$(now_ms)"
  (
    cd "${SRC_DIR}"
    cargo build --release --locked --bin wa-mcp
    cp "${CARGO_TARGET_DIR}/release/wa-mcp" "${bin}.new"
    mv "${bin}.new" "${bin}"
    chmod +x "${bin}"
  )
  t1="$(now_ms)"
  MCP_MS="$(( t1 - t0 ))"
  verify_binary_arch "${bin}" "${ARCH}"
  printf '%s' "${fp}" > "${fp_file}"
}

write_supervisor() {
  echo "JARVIS_STAGE:supervisor"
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
  nohup "${BASE_DIR}/supervisor.sh" >/dev/null 2>&1 </dev/null &
fi
BOOTEOF
  chmod +x "${BOOT_SCRIPT}"
}

validate_and_doctor() {
  echo "JARVIS_STAGE:validating_binaries"
  verify_binary_arch "${BIN_DIR}/wa-bridge" "${ARCH}"
  verify_binary_arch "${BIN_DIR}/wa-mcp" "${ARCH}"
  MCP_VER="$("${BIN_DIR}/wa-mcp" --version 2>&1 | head -n 1 || true)"
  [[ -n "${MCP_VER}" ]] || { echo "JARVIS_ERROR:wa_mcp_version_empty"; exit 4; }
  echo "JARVIS_BIN_VERSION:wa_mcp=${MCP_VER}"

  echo "JARVIS_STAGE:doctor"
  # Strict: doctor MUST exit 0 for installation to succeed (never `|| true`).
  "${BIN_DIR}/wa-mcp" --data-dir "${DATA_DIR}" --bridge "${BIN_DIR}/wa-bridge" doctor
}

detect_env
ensure_deps
sync_source
build_bridge_cached
build_mcp_cached
write_supervisor
validate_and_doctor

printf '{"commit":"%s","arch":"%s","bridge_cache":"%s","mcp_cache":"%s","bridge_ms":%s,"mcp_ms":%s,"doctor":"ok"}\n' \
  "${RESOLVED_COMMIT}" "${ARCH}" "${BRIDGE_CACHE_STATUS}" "${MCP_CACHE_STATUS}" "${BRIDGE_MS}" "${MCP_MS}" \
  > "${META_DIR}/install-meta.json"

echo "JARVIS_META:bridge_cache=${BRIDGE_CACHE_STATUS} mcp_cache=${MCP_CACHE_STATUS} bridge_ms=${BRIDGE_MS} mcp_ms=${MCP_MS} doctor=ok arch=${ARCH}"
echo "JARVIS_INSTALL:ok"
