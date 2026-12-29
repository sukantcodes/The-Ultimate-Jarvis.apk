package com.jarvis.assistant.comm.whatsapp

import android.content.Context
import android.util.Base64

/**
 * Loads the single canonical `install-termux.sh` and `0001-jarvis-qr-output.patch` from
 * `assets/whatsapp_mcp/` (mirrored byte-for-byte from `cloud-worker/edouard-whatsapp-mcp/`)
 * plus lightweight probe/pair/start/stop wrappers executed inside JARVIS's active terminal.
 */
internal object WhatsAppTermuxScripts {
    private const val ASSET_INSTALLER = "whatsapp_mcp/install-termux.sh"
    private const val ASSET_PATCH = "whatsapp_mcp/0001-jarvis-qr-output.patch"

    fun canonicalInstallCommand(context: Context, upstreamCommit: String): String {
        val installerBytes = context.assets.open(ASSET_INSTALLER).use { it.readBytes() }
        val patchBytes = context.assets.open(ASSET_PATCH).use { it.readBytes() }
        val installerB64 = Base64.encodeToString(installerBytes, Base64.NO_WRAP)
        val patchB64 = Base64.encodeToString(patchBytes, Base64.NO_WRAP)
        return """
set -euo pipefail
BASE="${'$'}HOME/.local/share/jarvis-wa-mcp"
mkdir -p "${'$'}BASE"
cat <<'EOF_PATCH' | base64 -d > "${'$'}BASE/0001-jarvis-qr-output.patch"
$patchB64
EOF_PATCH
cat <<'EOF_INST' | base64 -d > "${'$'}BASE/install-termux.sh"
$installerB64
EOF_INST
chmod +x "${'$'}BASE/install-termux.sh"
WA_UPSTREAM_REF="$upstreamCommit" bash "${'$'}BASE/install-termux.sh"
""".trimIndent()
    }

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

    fun pairQrScript(alias: String): String = """
BASE="${'$'}HOME/.local/share/jarvis-wa-mcp"
mkdir -p "${'$'}BASE/data"
export WA_EMIT_RAW_QR=1
exec "${'$'}BASE/bin/wa-mcp" --data-dir "${'$'}BASE/data" --bridge "${'$'}BASE/bin/wa-bridge" pair $alias
""".trimIndent()

    fun startScript(port: Int): String = """
set -euo pipefail
BASE="${'$'}HOME/.local/share/jarvis-wa-mcp"
mkdir -p "${'$'}BASE/data" "${'$'}BASE/logs"
touch "${'$'}BASE/enabled"
rm -f "${'$'}BASE/stop.requested"
if [ ! -x "${'$'}BASE/supervisor.sh" ]; then
  echo "JARVIS_ERROR:supervisor_missing"
  exit 2
fi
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
}
