#!/data/data/com.termux/files/usr/bin/bash
# Canonical installer for edouard-claude/whatsapp-mcp v0.2.0 (MIT + whatsmeow MPL-2.0)
# inside JARVIS's active Termux environment.
#
# Strategy:
# 1. FAST PATH (default): Downloads pre-built native Android Bionic binaries (arm64 / armv7)
#    built by GitHub Actions from the exact pinned commit (27b6aa5 + QR patch), verifies
#    SHA-256 checksums strictly against SHA256SUMS, validates architecture/executability,
#    and completes in ~15-45s without installing Go/Rust or risking OOM kills on phones.
# 2. FALLBACK PATH (only if pre-built download fails or unsupported arch, or WA_FORCE_SOURCE_BUILD=1):
#    Content-aware persistent source build with GOMAXPROCS/CARGO_BUILD_JOBS capped at 2
#    and persistent caches (CARGO_HOME, CARGO_TARGET_DIR, GOMODCACHE, GOCACHE).
#
# Guarantees:
# - Zero false success: strict doctor exit-code verification; exits non-zero on any failure.
# - Persistent caches are never wiped during normal install or repair.
# - Emits structured JARVIS_STAGE / JARVIS_CACHE / JARVIS_META lines (no fake percentages).
set -euo pipefail

UPSTREAM_URL="https://github.com/edouard-claude/whatsapp-mcp.git"
UPSTREAM_REF="${WA_UPSTREAM_REF:-27b6aa5}"
PREBUILT_TAG="${WA_PREBUILT_TAG:-wa-mcp-v0.2.0-jarvis-1}"
PREBUILT_BASE_URL="${WA_PREBUILT_BASE_URL:-https://github.com/sukantcodes/The-Ultimate-Jarvis.apk/releases/download/${PREBUILT_TAG}}"

BASE_DIR="${HOME}/.local/share/jarvis-wa-mcp"
SRC_DIR="${BASE_DIR}/src"
BIN_DIR="${BASE_DIR}/bin"
DATA_DIR="${BASE_DIR}/data"
LOG_DIR="${BASE_DIR}/logs"
CACHE_DIR="${BASE_DIR}/cache"
META_DIR="${BASE_DIR}/meta"
PREBUILT_DIR="${CACHE_DIR}/prebuilt"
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
RESOLVED_COMMIT="${UPSTREAM_REF}"
ARCH="unknown"
ABI=""

mkdir -p "${BIN_DIR}" "${DATA_DIR}" "${LOG_DIR}" "${CACHE_DIR}" "${META_DIR}" "${PREBUILT_DIR}" \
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
  case "${ARCH}" in
    aarch64|arm64) ABI="arm64" ;;
    armv7l|armv8l|arm) ABI="armv7" ;;
    *)
      ABI=""
      echo "JARVIS_WARN:unexpected_arch:${ARCH}"
      ;;
  esac
  echo "JARVIS_ENV:arch=${ARCH}:abi=${ABI:-unsupported}:prefix=${PREFIX}"
}

ensure_fast_deps() {
  local missing=()
  command -v curl >/dev/null 2>&1 || missing+=("curl")
  command -v flock >/dev/null 2>&1 || missing+=("util-linux")
  command -v sha256sum >/dev/null 2>&1 || missing+=("coreutils")
  if (( ${#missing[@]} > 0 )); then
    echo "JARVIS_STAGE:deps:${missing[*]}"
    pkg update -y
    pkg install -y "${missing[@]}"
  fi
}

ensure_build_deps() {
  local missing=()
  command -v git >/dev/null 2>&1 || missing+=("git")
  command -v go >/dev/null 2>&1 || missing+=("golang")
  command -v cargo >/dev/null 2>&1 || missing+=("rust")
  command -v protoc >/dev/null 2>&1 || missing+=("protobuf")
  command -v clang >/dev/null 2>&1 || missing+=("clang")
  command -v make >/dev/null 2>&1 || missing+=("make")
  command -v pkg-config >/dev/null 2>&1 || missing+=("pkg-config")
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
      armv7l|armv8l|arm)
        if [[ -n "${desc}" && "${desc}" != *"ARM"* ]]; then
          echo "JARVIS_ERROR:arch_mismatch:${bin}:${desc}"
          return 1
        fi
        ;;
    esac
  fi
  # Ensure it is executable on Android/Bionic (never a desktop glibc binary) without hanging on stdin.
  local run_check
  if command -v timeout >/dev/null 2>&1; then
    run_check="timeout 5"
  else
    run_check=""
  fi
  if ! ${run_check} "${bin}" --help >/dev/null 2>&1 && \
     ! ${run_check} "${bin}" -h >/dev/null 2>&1 && \
     ! ${run_check} "${bin}" --version >/dev/null 2>&1; then
    echo "JARVIS_ERROR:binary_exec_check_failed:${bin}"
    return 1
  fi
  return 0
}

try_install_prebuilt() {
  if [[ "${WA_FORCE_SOURCE_BUILD:-0}" == "1" ]]; then
    echo "JARVIS_WARN:prebuilt_skipped:force_source_build"
    return 1
  fi
  if [[ -z "${ABI}" ]]; then
    echo "JARVIS_WARN:prebuilt_skipped:unsupported_arch:${ARCH}"
    return 1
  fi

  local bridge_name="wa-bridge-android-${ABI}"
  local mcp_name="wa-mcp-android-${ABI}"
  local bridge_dst="${BIN_DIR}/wa-bridge"
  local mcp_dst="${BIN_DIR}/wa-mcp"
  local fp_file="${META_DIR}/prebuilt.fingerprint"
  local patch_hash="none"
  [[ -f "${PATCH_FILE}" ]] && patch_hash="$(sha256sum "${PATCH_FILE}" | awk '{print $1}')"
  local fp
  fp="$(sha256_str "prebuilt|${PREBUILT_TAG}|${UPSTREAM_REF}|${ABI}|${patch_hash}")"

  # Ultra-fast path: already downloaded and verified for this exact release tag + arch + patch.
  if [[ -x "${bridge_dst}" && -x "${mcp_dst}" && -f "${fp_file}" && "$(cat "${fp_file}" 2>/dev/null)" == "${fp}" ]]; then
    if verify_binary_arch "${bridge_dst}" "${ARCH}" && verify_binary_arch "${mcp_dst}" "${ARCH}"; then
      BRIDGE_CACHE_STATUS="prebuilt_hit"
      MCP_CACHE_STATUS="prebuilt_hit"
      echo "JARVIS_CACHE:bridge=hit"
      echo "JARVIS_CACHE:mcp=hit"
      return 0
    fi
  fi

  echo "JARVIS_STAGE:downloading_prebuilt"
  echo "Fetching pre-built Android (${ABI}) binaries from ${PREBUILT_TAG}..."

  local sums_file="${PREBUILT_DIR}/SHA256SUMS"
  local bridge_tmp="${PREBUILT_DIR}/${bridge_name}.part"
  local mcp_tmp="${PREBUILT_DIR}/${mcp_name}.part"
  local t0 t1 t2

  if ! curl -fSL --silent --show-error --retry 3 --retry-delay 2 --connect-timeout 15 --max-time 60 \
      "${PREBUILT_BASE_URL}/SHA256SUMS" -o "${sums_file}"; then
    echo "JARVIS_WARN:prebuilt_download_failed:SHA256SUMS"
    return 1
  fi

  local expected_bridge expected_mcp
  expected_bridge="$(awk -v name="${bridge_name}" '$2 == name {print $1}' "${sums_file}" | head -n 1)"
  expected_mcp="$(awk -v name="${mcp_name}" '$2 == name {print $1}' "${sums_file}" | head -n 1)"
  if [[ -z "${expected_bridge}" || -z "${expected_mcp}" ]]; then
    echo "JARVIS_WARN:prebuilt_checksum_entry_missing:${ABI}"
    return 1
  fi

  t0="$(now_ms)"
  echo "Downloading ${bridge_name}..."
  if ! curl -fSL --silent --show-error --retry 3 --retry-delay 2 --connect-timeout 15 --max-time 180 \
      "${PREBUILT_BASE_URL}/${bridge_name}" -o "${bridge_tmp}"; then
    rm -f "${bridge_tmp}"
    echo "JARVIS_WARN:prebuilt_download_failed:${bridge_name}"
    return 1
  fi
  local actual_bridge
  actual_bridge="$(sha256sum "${bridge_tmp}" | awk '{print $1}')"
  if [[ "${actual_bridge}" != "${expected_bridge}" ]]; then
    rm -f "${bridge_tmp}"
    echo "JARVIS_ERROR:prebuilt_sha256_mismatch:${bridge_name}"
    return 1
  fi
  t1="$(now_ms)"
  BRIDGE_MS="$(( t1 - t0 ))"

  echo "Downloading ${mcp_name}..."
  if ! curl -fSL --silent --show-error --retry 3 --retry-delay 2 --connect-timeout 15 --max-time 180 \
      "${PREBUILT_BASE_URL}/${mcp_name}" -o "${mcp_tmp}"; then
    rm -f "${bridge_tmp}" "${mcp_tmp}"
    echo "JARVIS_WARN:prebuilt_download_failed:${mcp_name}"
    return 1
  fi
  local actual_mcp
  actual_mcp="$(sha256sum "${mcp_tmp}" | awk '{print $1}')"
  if [[ "${actual_mcp}" != "${expected_mcp}" ]]; then
    rm -f "${bridge_tmp}" "${mcp_tmp}"
    echo "JARVIS_ERROR:prebuilt_sha256_mismatch:${mcp_name}"
    return 1
  fi
  t2="$(now_ms)"
  MCP_MS="$(( t2 - t1 ))"

  chmod +x "${bridge_tmp}" "${mcp_tmp}"
  if ! verify_binary_arch "${bridge_tmp}" "${ARCH}" || ! verify_binary_arch "${mcp_tmp}" "${ARCH}"; then
    rm -f "${bridge_tmp}" "${mcp_tmp}"
    echo "JARVIS_WARN:prebuilt_arch_exec_failed:${ABI}"
    return 1
  fi

  mv -f "${bridge_tmp}" "${bridge_dst}"
  mv -f "${mcp_tmp}" "${mcp_dst}"
  printf '%s' "${fp}" > "${fp_file}"
  RESOLVED_COMMIT="${UPSTREAM_REF}"
  BRIDGE_CACHE_STATUS="prebuilt"
  MCP_CACHE_STATUS="prebuilt"
  echo "JARVIS_PREBUILT:ok:${ABI}:bridge_ms=${BRIDGE_MS}:mcp_ms=${MCP_MS}"
  echo "JARVIS_CACHE:bridge=prebuilt"
  echo "JARVIS_CACHE:mcp=prebuilt"
  return 0
}

sync_source() {
  echo "JARVIS_STAGE:source_verify"
  if [[ ! -d "${SRC_DIR}/.git" ]]; then
    git clone --depth=50 "${UPSTREAM_URL}" "${SRC_DIR}"
  fi
  local cur_commit
  cur_commit="$(git -C "${SRC_DIR}" rev-parse --short HEAD 2>/dev/null || true)"
  if [[ "${cur_commit}" != "${UPSTREAM_REF}"* ]]; then
    git -C "${SRC_DIR}" fetch --depth=50 origin "${UPSTREAM_REF}" || git -C "${SRC_DIR}" fetch --unshallow origin || true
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
    # Cap CPU/RAM to avoid OOM kills on 4-6 GB Android devices, and stream verbose Go progress.
    export GOMAXPROCS="${GOMAXPROCS:-2}"
    local go_minor
    go_minor="$(go version | sed -n 's/.*go1\.\([0-9]*\).*/\1/p')"
    if [[ -n "${go_minor}" && "${go_minor}" -ge 26 ]]; then
      export GOTOOLCHAIN=local
    else
      echo "Local Go is older than 1.26 (${GO_VER}); Go may download toolchain 1.26 automatically."
    fi
    CGO_ENABLED=0 go build -v -trimpath -ldflags "-s -w" -o "${bin}.new" .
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
    # Cap parallel rustc jobs to keep memory bounded on Android phones/tablets.
    export CARGO_BUILD_JOBS="${CARGO_BUILD_JOBS:-2}"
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
  # Strict: doctor MUST exit 0 for installation to succeed.
  "${BIN_DIR}/wa-mcp" --data-dir "${DATA_DIR}" --bridge "${BIN_DIR}/wa-bridge" doctor
}

detect_env
ensure_fast_deps
if ! try_install_prebuilt; then
  echo "Pre-built download unavailable; falling back to capped on-device source build (GOMAXPROCS=2, CARGO_BUILD_JOBS=2)..."
  ensure_build_deps
  sync_source
  build_bridge_cached
  build_mcp_cached
fi
write_supervisor
validate_and_doctor

printf '{"commit":"%s","arch":"%s","bridge_cache":"%s","mcp_cache":"%s","bridge_ms":%s,"mcp_ms":%s,"doctor":"ok"}\n' \
  "${RESOLVED_COMMIT}" "${ARCH}" "${BRIDGE_CACHE_STATUS}" "${MCP_CACHE_STATUS}" "${BRIDGE_MS}" "${MCP_MS}" \
  > "${META_DIR}/install-meta.json"

echo "JARVIS_META:bridge_cache=${BRIDGE_CACHE_STATUS} mcp_cache=${MCP_CACHE_STATUS} bridge_ms=${BRIDGE_MS} mcp_ms=${MCP_MS} doctor=ok arch=${ARCH}"
echo "JARVIS_INSTALL:ok"
