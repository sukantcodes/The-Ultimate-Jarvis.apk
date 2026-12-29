package com.jarvis.assistant.comm.whatsapp

/**
 * Shell scripts and minimal upstream patch payload used by [TermuxWhatsAppRuntimeManager]
 * to build, supervise, pair, and probe `edouard-claude/whatsapp-mcp` v0.2.0 inside Termux.
 *
 * Kept out of the manager class to avoid large chained `buildString` bytecode blocks during
 * Kotlin JVM compilation.
 */
internal object WhatsAppTermuxScripts {

    fun probeScript(alias: String, defaultPort: Int): String = """
BASE="${'$'}HOME/.local/share/jarvis-wa-mcp"
WM=0; [ -x "${'$'}BASE/bin/wa-mcp" ] && WM=1
WB=0; [ -x "${'$'}BASE/bin/wa-bridge" ] && WB=1
SUP=0; [ -f "${'$'}BASE/supervisor.pid" ] && kill -0 "${'$'}(cat "${'$'}BASE/supervisor.pid" 2>/dev/null)" 2>/dev/null && SUP=1
SES=0; [ -s "${'$'}BASE/data/accounts/$alias/session.db" ] && SES=1
PORT=$defaultPort; [ -s "${'$'}BASE/data/service/port" ] && PORT=${'$'}(tr -cd '0-9' < "${'$'}BASE/data/service/port")
ARCH=${'$'}(uname -m 2>/dev/null || echo unknown)
echo "JARVIS_PROBE:wa_mcp=${'$'}WM wa_bridge=${'$'}WB sup=${'$'}SUP session=${'$'}SES port=${'$'}PORT arch=${'$'}ARCH"
""".trimIndent()

    fun installScript(patchB64: String, upstreamRepo: String, upstreamCommit: String): String = """
set -euo pipefail
BASE="${'$'}HOME/.local/share/jarvis-wa-mcp"
SRC="${'$'}BASE/src"
BIN="${'$'}BASE/bin"
DATA="${'$'}BASE/data"
LOG="${'$'}BASE/logs"
mkdir -p "${'$'}BIN" "${'$'}DATA" "${'$'}LOG" "${'$'}HOME/.termux/boot"
cat <<'EOF_PATCH' | base64 -d > "${'$'}BASE/0001-jarvis-qr-output.patch"
$patchB64
EOF_PATCH
MISSING=()
command -v git >/dev/null 2>&1 || MISSING+=(git)
command -v go >/dev/null 2>&1 || MISSING+=(golang)
command -v cargo >/dev/null 2>&1 || MISSING+=(rust)
command -v protoc >/dev/null 2>&1 || MISSING+=(protobuf)
command -v curl >/dev/null 2>&1 || MISSING+=(curl)
command -v flock >/dev/null 2>&1 || MISSING+=(util-linux)
if (( ${'$'}{#MISSING[@]} > 0 )); then
  echo "JARVIS_STAGE:deps:${'$'}{MISSING[*]}"
  pkg update -y && pkg install -y "${'$'}{MISSING[@]}"
fi
echo "JARVIS_STAGE:toolchain:go=${'$'}(go version | awk '{print ${'$'}3}') rustc=${'$'}(rustc --version | awk '{print ${'$'}2}') arch=${'$'}(uname -m)"
if [ ! -d "${'$'}SRC/.git" ]; then
  git clone --depth=20 $upstreamRepo.git "${'$'}SRC"
fi
git -C "${'$'}SRC" fetch --depth=20 origin $upstreamCommit || true
git -C "${'$'}SRC" checkout -f $upstreamCommit
if git -C "${'$'}SRC" apply --check "${'$'}BASE/0001-jarvis-qr-output.patch" 2>/dev/null; then
  git -C "${'$'}SRC" apply "${'$'}BASE/0001-jarvis-qr-output.patch"
  echo "JARVIS_PATCH:applied"
fi
echo "JARVIS_STAGE:building_bridge"
(cd "${'$'}SRC/bridge" && CGO_ENABLED=0 go build -trimpath -ldflags "-s -w" -o "${'$'}BIN/wa-bridge.new" . && mv "${'$'}BIN/wa-bridge.new" "${'$'}BIN/wa-bridge" && chmod +x "${'$'}BIN/wa-bridge")
echo "JARVIS_STAGE:building_mcp"
(cd "${'$'}SRC" && cargo build --release --locked --bin wa-mcp && cp target/release/wa-mcp "${'$'}BIN/wa-mcp.new" && mv "${'$'}BIN/wa-mcp.new" "${'$'}BIN/wa-mcp" && chmod +x "${'$'}BIN/wa-mcp")
${supervisorAndBootBlock()}
"${'$'}BIN/wa-mcp" --data-dir "${'$'}DATA" --bridge "${'$'}BIN/wa-bridge" doctor || true
echo "JARVIS_INSTALL:ok"
""".trimIndent()

    fun pairQrScript(alias: String): String = """
BASE="${'$'}HOME/.local/share/jarvis-wa-mcp"
mkdir -p "${'$'}BASE/data"
export WA_EMIT_RAW_QR=1
exec "${'$'}BASE/bin/wa-mcp" --data-dir "${'$'}BASE/data" --bridge "${'$'}BASE/bin/wa-bridge" pair $alias
""".trimIndent()

    fun pairPhoneScript(alias: String, phoneDigits: String): String = """
BASE="${'$'}HOME/.local/share/jarvis-wa-mcp"
mkdir -p "${'$'}BASE/data"
export WA_EMIT_RAW_QR=1
exec "${'$'}BASE/bin/wa-mcp" --data-dir "${'$'}BASE/data" --bridge "${'$'}BASE/bin/wa-bridge" pair $alias --phone $phoneDigits
""".trimIndent()

    fun startScript(port: Int): String = """
set -euo pipefail
BASE="${'$'}HOME/.local/share/jarvis-wa-mcp"
mkdir -p "${'$'}BASE/data" "${'$'}BASE/logs"
touch "${'$'}BASE/enabled"
rm -f "${'$'}BASE/stop.requested"
${supervisorAndBootBlock()}
WA_SERVICE_PORT=$port nohup "${'$'}BASE/supervisor.sh" >/dev/null 2>&1 </dev/null &
sleep 2
TOK_FILE="${'$'}BASE/data/service/token"
for i in ${'$'}(seq 1 15); do
  [ -s "${'$'}TOK_FILE" ] && break
  sleep 1
done
if [ -s "${'$'}TOK_FILE" ]; then
  echo "JARVIS_TOKEN_BEGIN"
  cat "${'$'}TOK_FILE"
  echo "JARVIS_TOKEN_END"
fi
""".trimIndent()

    fun stopScript(): String = """
BASE="${'$'}HOME/.local/share/jarvis-wa-mcp"
mkdir -p "${'$'}BASE"
touch "${'$'}BASE/stop.requested"
if [ -f "${'$'}BASE/wa-mcp.pid" ]; then kill "${'$'}(cat "${'$'}BASE/wa-mcp.pid" 2>/dev/null)" 2>/dev/null || true; fi
if [ -f "${'$'}BASE/supervisor.pid" ]; then kill "${'$'}(cat "${'$'}BASE/supervisor.pid" 2>/dev/null)" 2>/dev/null || true; fi
sleep 1
rm -f "${'$'}BASE/wa-mcp.pid" "${'$'}BASE/supervisor.pid"
""".trimIndent()

    fun supervisorAndBootBlock(): String = """
cat > "${'$'}BASE/supervisor.sh" <<'SUPEOF'
#!/data/data/com.termux/files/usr/bin/bash
set -u
BASE_DIR="${'$'}HOME/.local/share/jarvis-wa-mcp"
BIN="${'$'}BASE_DIR/bin/wa-mcp"
BRIDGE="${'$'}BASE_DIR/bin/wa-bridge"
DATA="${'$'}BASE_DIR/data"
LOG="${'$'}BASE_DIR/logs/wa-mcp.log"
LOCK="${'$'}BASE_DIR/supervisor.lock"
PIDFILE="${'$'}BASE_DIR/supervisor.pid"
CHILD_PIDFILE="${'$'}BASE_DIR/wa-mcp.pid"
STOPFILE="${'$'}BASE_DIR/stop.requested"
PORT="${'$'}{WA_SERVICE_PORT:-47311}"
mkdir -p "${'$'}DATA" "${'$'}BASE_DIR/logs"
rm -f "${'$'}STOPFILE"
exec 9>"${'$'}LOCK"
if ! flock -n 9; then exit 0; fi
echo "${'$'}${'$'}" > "${'$'}PIDFILE"
command -v termux-wake-lock >/dev/null 2>&1 && termux-wake-lock >/dev/null 2>&1 || true
cleanup() {
  [ -f "${'$'}CHILD_PIDFILE" ] && kill "${'$'}(cat "${'$'}CHILD_PIDFILE" 2>/dev/null)" 2>/dev/null || true
  rm -f "${'$'}CHILD_PIDFILE" "${'$'}PIDFILE"
  command -v termux-wake-unlock >/dev/null 2>&1 && termux-wake-unlock >/dev/null 2>&1 || true
}
trap cleanup EXIT INT TERM
backoff=2
while [ ! -f "${'$'}STOPFILE" ]; do
  "${'$'}BIN" --data-dir "${'$'}DATA" --bridge "${'$'}BRIDGE" service --port "${'$'}PORT" >> "${'$'}LOG" 2>&1 &
  child=${'$'}!
  echo "${'$'}child" > "${'$'}CHILD_PIDFILE"
  wait "${'$'}child"
  rc=${'$'}?
  rm -f "${'$'}CHILD_PIDFILE"
  [ -f "${'$'}STOPFILE" ] && break
  echo "${'$'}(date -Iseconds) wa-mcp exited (${'$'}rc); retry in ${'$'}backoff s" >> "${'$'}LOG"
  sleep "${'$'}backoff"
  backoff=${'$'}(( backoff * 2 ))
  [ "${'$'}backoff" -gt 120 ] && backoff=120
done
SUPEOF
chmod +x "${'$'}BASE/supervisor.sh"
cat > "${'$'}HOME/.termux/boot/jarvis-wa-mcp.sh" <<'BOOTEOF'
#!/data/data/com.termux/files/usr/bin/bash
BASE_DIR="${'$'}HOME/.local/share/jarvis-wa-mcp"
if [ -f "${'$'}BASE_DIR/enabled" ] && [ -x "${'$'}BASE_DIR/supervisor.sh" ]; then
  nohup "${'$'}BASE_DIR/supervisor.sh" >/dev/null 2>&1 </dev/null &
fi
BOOTEOF
chmod +x "${'$'}HOME/.termux/boot/jarvis-wa-mcp.sh"
""".trimIndent()

    // Mirrors cloud-worker/edouard-whatsapp-mcp/patches/0001-jarvis-qr-output.patch verbatim.
    const val QR_PATCH = """diff --git a/crates/wa-mcp/src/main.rs b/crates/wa-mcp/src/main.rs
index 557c801..848e9ce 100644
--- a/crates/wa-mcp/src/main.rs
+++ b/crates/wa-mcp/src/main.rs
@@ -558,13 +558,21 @@ async fn event_loop(
                         eprintln!("[{}] code d'appairage : {}", p.account, p.code);
                         eprintln!("  WhatsApp > Appareils connectés > Connecter un appareil > Connecter avec le numéro de téléphone");
                     }
-                    BridgeEvent::PairSuccess(p) => eprintln!("[{}] appairé : {}", p.account, p.jid),
+                    BridgeEvent::PairSuccess(p) => {
+                        if std::env::var_os("WA_EMIT_RAW_QR").is_some() {
+                            eprintln!("JARVIS_PAIR_STATE:{}:pair_success:{}", p.account, p.jid);
+                        }
+                        eprintln!("[{}] appairé : {}", p.account, p.jid);
+                    }
                     BridgeEvent::Connection(c) => {
                         let (account, state, detail) = (c.account.clone(), c.state(), c.detail.clone());
                         let jid = c.jid.clone();
                         ingest.connection(c).await?;
                         match state {
                             State::Connected => {
+                                if std::env::var_os("WA_EMIT_RAW_QR").is_some() {
+                                    eprintln!("JARVIS_PAIR_STATE:{account}:connected:{jid}");
+                                }
                                 eprintln!("[{account}] connecté ({jid})");
                                 if is_target(&account) {
                                     match std::mem::replace(&mut mode, Mode::Run) {
@@ -580,6 +588,9 @@ async fn event_loop(
                                 }
                             }
                             State::LoggedOut | State::StreamReplaced | State::ClientOutdated => {
+                                if std::env::var_os("WA_EMIT_RAW_QR").is_some() {
+                                    eprintln!("JARVIS_PAIR_STATE:{account}:{}:{detail}", state.as_str_name().to_lowercase());
+                                }
                                 eprintln!("[{account}] {} : {detail}", state.as_str_name());
                                 if is_target(&account) {
                                     bail!("compte {account} arrêté : {} {detail}", state.as_str_name());
@@ -603,6 +614,9 @@ async fn event_loop(
 }
 
 fn print_qr(account: &str, code: &str) {
+    if std::env::var_os("WA_EMIT_RAW_QR").is_some() {
+        eprintln!("JARVIS_QR_DATA:{account}:{code}");
+    }
     use qrcode::render::unicode::Dense1x2;
     match qrcode::QrCode::new(code) {
         Ok(qr) => {
"""
}
