package com.jarvis.assistant.agents.opencode

import android.content.Context
import android.os.Build
import com.google.gson.JsonParser
import com.jarvis.assistant.agents.model.AgentRuntimeStatus
import com.jarvis.assistant.agents.model.OpenCodeReleaseInfo
import com.jarvis.assistant.tools.terminal.ShellQuote
import com.jarvis.assistant.tools.terminal.TermuxBackend
import java.io.File
import java.net.ServerSocket
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Honest Android runtime compatibility & Termux-backed OpenCode manager.
 *
 * Architectural reality (verified against `workspace/agy_ide_bridge/pkg/opencode/`):
 * - Upstream OpenCode ships ~250 MB Bun-compiled **glibc Linux ELF** binaries (`@opencode/cli-linux-*`).
 * - Stock Android uses Bionic libc and blocks direct execution of downloaded binaries from `filesDir`.
 * - Therefore JARVIS NEVER pretends to run a raw desktop executable in-process. Instead, local
 *   on-device execution runs transparently inside Termux via the existing [TermuxBackend] using
 *   an explicit glibc loader check, SHA-512 tarball verification, user-confirmed downloads, and
 *   PID-verified lifecycle management limited strictly to JARVIS-owned files (`~/.opencode/bin`
 *   and `~/.jarvis_opencode`).
 */
class OpenCodeLocalRuntime(
    private val context: Context,
    private val prefs: OpenCodePreferences
) {
    private val appContext = context.applicationContext
    private val termux = TermuxBackend(appContext)
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    fun detectTargetPlatform(): Result<String> = runCatching {
        val abis = Build.SUPPORTED_ABIS.orEmpty()
        when {
            abis.any { it == "arm64-v8a" } -> "linux-arm64"
            abis.any { it == "x86_64" } -> "linux-x64-baseline"
            else -> error(
                "Unsupported CPU architecture (${abis.joinToString().ifBlank { "unknown" }}). " +
                    "Upstream OpenCode only publishes linux-arm64 and linux-x64 builds."
            )
        }
    }

    /** Fetches real version, npm tarball URL, SHA-512 integrity, and exact Content-Length before prompting the user. */
    suspend fun inspectLatestRelease(): Result<OpenCodeReleaseInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val target = detectTargetPlatform().getOrThrow()
            val latestJson = httpGetString("https://opencode.ai/update/api/latest/cli/npm")
            val latestObj = JsonParser.parseString(latestJson).asObjOrNull()
                ?: error("Invalid response from opencode.ai version endpoint.")
            val version = latestObj.str("version")?.trim().orEmpty()
            require(version.isNotBlank()) { "Version service returned no OpenCode version." }
            val pkg = latestObj.obj("metadata")?.str("package")
                ?: latestObj.str("package")
                ?: "@opencode/cli"
            val targetPkg = pkg.removeSuffix("/cli") + "/cli-$target"
            val encodedPkg = URLEncoder.encode(targetPkg, "UTF-8").replace("%40", "@")
            val metaJson = httpGetString("https://registry.npmjs.org/$encodedPkg/${URLEncoder.encode(version, "UTF-8")}")
            val metaObj = JsonParser.parseString(metaJson).asObjOrNull()
                ?: error("No OpenCode $version package metadata for $target.")
            val dist = metaObj.obj("dist") ?: error("Registry metadata missing dist object.")
            val tarball = dist.str("tarball").orEmpty()
            require(tarball.startsWith("https://")) { "Registry returned invalid tarball URL." }
            val integrity = dist.str("integrity")
            val sizeBytes = runCatching {
                val headReq = Request.Builder().url(tarball).head().build()
                http.newCall(headReq).execute().use { r ->
                    r.header("Content-Length")?.toLongOrNull() ?: 0L
                }
            }.getOrDefault(0L)
            OpenCodeReleaseInfo(
                version = version,
                packageName = targetPkg,
                targetPlatform = target,
                tarballUrl = tarball,
                integritySha512 = integrity,
                contentLengthBytes = sizeBytes
            )
        }
    }

    /** Probes Termux availability, RUN_COMMAND permission, OpenCode binary, glibc loader, and live owned server. */
    suspend fun probeEnvironment(): AgentRuntimeStatus = withContext(Dispatchers.IO) {
        val arch = detectTargetPlatform().getOrElse { null }
        val archErr = detectTargetPlatform().exceptionOrNull()?.message
        val termuxInstalled = TermuxBackend.isInstalled(appContext)
        val permGranted = termuxInstalled && TermuxBackend.hasRunCommandPermission(appContext)
        val port = prefs.termuxServerPort()
        val pw = prefs.loadTermuxServerPassword()
        val loopbackAlive = if (port in 1..65535 && !pw.isNullOrBlank()) {
            pingServer("http://127.0.0.1:$port", pw)
        } else false

        if (!termuxInstalled || !permGranted) {
            val msg = when {
                archErr != null -> archErr
                !termuxInstalled -> "Termux is not installed. Install Termux (F-Droid/GitHub) for local OpenCode execution, or switch to Workspace Bridge / Direct Server mode."
                else -> "Grant JARVIS the 'Run commands in Termux environment' permission and enable allow-external-apps=true in ~/.termux/termux.properties."
            }
            return@withContext AgentRuntimeStatus(
                installed = false,
                running = loopbackAlive,
                archTarget = arch,
                termuxInstalled = termuxInstalled,
                termuxPermissionGranted = permGranted,
                serverUrl = if (loopbackAlive) "http://127.0.0.1:$port" else null,
                error = msg
            )
        }

        val probeScript = """
            BIN="${'$'}HOME/.opencode/bin/opencode"
            if [ ! -x "${'$'}BIN" ]; then
              BIN="$(command -v opencode 2>/dev/null || true)"
            fi
            GLIBC_LOADER=""
            if [ -f "${'$'}PREFIX/glibc/lib/ld-linux-aarch64.so.1" ]; then
              GLIBC_LOADER="${'$'}PREFIX/glibc/lib/ld-linux-aarch64.so.1"
            elif [ -f "${'$'}PREFIX/glibc/lib/ld-linux-x86-64.so.2" ]; then
              GLIBC_LOADER="${'$'}PREFIX/glibc/lib/ld-linux-x86-64.so.2"
            fi
            if [ -n "${'$'}GLIBC_LOADER" ] || command -v grun >/dev/null 2>&1 || [ -f /lib/ld-linux-aarch64.so.1 ]; then
              echo "GLIBC=1"
            else
              echo "GLIBC=0"
            fi
            if [ -n "${'$'}BIN" ] && [ -x "${'$'}BIN" ]; then
              echo "INSTALLED=1"
              echo "BIN=${'$'}BIN"
              if [ -n "${'$'}GLIBC_LOADER" ]; then
                if [ -f "${'$'}PREFIX/glibc/lib/libantigem_sigsys.so" ] && [ "${'$'}GLIBC_LOADER" = "${'$'}PREFIX/glibc/lib/ld-linux-x86-64.so.2" ]; then
                  VER="$(env -u LD_PRELOAD LD_AUDIT="${'$'}PREFIX/glibc/lib/libantigem_sigsys.so" timeout 8 "${'$'}GLIBC_LOADER" --library-path "${'$'}PREFIX/glibc/lib" "${'$'}BIN" --version 2>/dev/null | head -n 1 || true)"
                else
                  VER="$(env -u LD_PRELOAD timeout 8 "${'$'}GLIBC_LOADER" --library-path "${'$'}PREFIX/glibc/lib" "${'$'}BIN" --version 2>/dev/null | head -n 1 || true)"
                fi
              else
                VER="$(timeout 8 "${'$'}BIN" --version 2>/dev/null | head -n 1 || true)"
              fi
              echo "VER=${'$'}VER"
            else
              echo "INSTALLED=0"
            fi
            echo "ARCH=$(uname -m 2>/dev/null || echo unknown)"
        """.trimIndent()

        val lines = StringBuffer()
        val cmd = runCatching {
            termux.launch(probeScript, File("/"), emptyMap()) { chunk -> lines.append(chunk) }
        }.getOrElse { e ->
            return@withContext AgentRuntimeStatus(
                installed = false,
                running = loopbackAlive,
                archTarget = arch,
                termuxInstalled = true,
                termuxPermissionGranted = true,
                serverUrl = if (loopbackAlive) "http://127.0.0.1:$port" else null,
                error = "Could not query Termux: ${e.message}"
            )
        }
        cmd.waitFor(12_000L)
        if (cmd.isAlive) cmd.kill(500L)
        val kv = parseKeyValues(lines.toString())
        val installed = kv["INSTALLED"] == "1"
        val glibc = kv["GLIBC"] == "1"
        val err = when {
            archErr != null -> archErr
            !installed -> "OpenCode is not installed in Termux yet. Tap Install to review the download size and install."
            !glibc -> "glibc loader not detected in Termux. Upstream OpenCode requires glibc (e.g. Termux glibc-repo / glibc-runner) or use Workspace Bridge / Direct Server mode."
            else -> null
        }
        AgentRuntimeStatus(
            installed = installed,
            running = loopbackAlive,
            binaryPath = kv["BIN"]?.takeIf { it.isNotBlank() },
            version = kv["VER"]?.removePrefix("opencode")?.trim()?.takeIf { it.isNotBlank() },
            archTarget = arch ?: kv["ARCH"],
            glibcAvailable = glibc,
            termuxInstalled = true,
            termuxPermissionGranted = true,
            serverUrl = if (loopbackAlive) "http://127.0.0.1:$port" else null,
            error = err
        )
    }

    /** Downloads, SHA-512 verifies, extracts, and installs OpenCode strictly inside `$HOME/.opencode/bin`. */
    suspend fun installOrUpdate(
        release: OpenCodeReleaseInfo,
        onLog: (String) -> Unit
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            require(TermuxBackend.isInstalled(appContext) && TermuxBackend.hasRunCommandPermission(appContext)) {
                "Termux and RUN_COMMAND permission are required to install OpenCode locally."
            }
            val qUrl = ShellQuote.quote(release.tarballUrl)
            val qIntegrity = ShellQuote.quote(release.integritySha512.orEmpty())
            val script = """
                set -eu
                INSTALL_DIR="${'$'}HOME/.opencode/bin"
                mkdir -p "${'$'}INSTALL_DIR"
                TMP_TGZ="$(mktemp "${'$'}INSTALL_DIR/.download-XXXXXX.tgz")"
                TMP_BIN="${'$'}INSTALL_DIR/opencode.new"
                cleanup() { rm -f "${'$'}TMP_TGZ" "${'$'}TMP_BIN"; }
                trap cleanup EXIT

                echo "Downloading ${release.packageName}@${release.version} (${release.sizeMbLabel})..."
                if command -v curl >/dev/null 2>&1; then
                  curl -fSL --progress-bar $qUrl -o "${'$'}TMP_TGZ"
                elif command -v wget >/dev/null 2>&1; then
                  wget -qO "${'$'}TMP_TGZ" $qUrl
                else
                  echo "ERROR: Neither curl nor wget is installed in Termux (run: pkg install curl)."
                  exit 1
                fi

                EXPECT=$qIntegrity
                if [ -n "${'$'}EXPECT" ]; then
                  case "${'$'}EXPECT" in
                    sha512-*)
                      WANT="${'$'}{EXPECT#sha512-}"
                      if command -v openssl >/dev/null 2>&1; then
                        GOT="$(openssl dgst -sha512 -binary "${'$'}TMP_TGZ" | base64 | tr -d '\n')"
                        if [ "${'$'}GOT" != "${'$'}WANT" ]; then
                          echo "ERROR: SHA-512 checksum mismatch! Aborting install."
                          exit 1
                        fi
                        echo "Checksum OK (SHA-512 verified)."
                      else
                        echo "WARNING: openssl missing; skipping SHA-512 verification."
                      fi
                      ;;
                  esac
                fi

                echo "Extracting opencode binary..."
                tar -xzOf "${'$'}TMP_TGZ" package/bin/opencode > "${'$'}TMP_BIN"
                chmod 755 "${'$'}TMP_BIN"
                mv -f "${'$'}TMP_BIN" "${'$'}INSTALL_DIR/opencode"
                echo "Verifying binary..."
                if [ -f "${'$'}PREFIX/glibc/lib/ld-linux-aarch64.so.1" ]; then
                  env -u LD_PRELOAD "${'$'}PREFIX/glibc/lib/ld-linux-aarch64.so.1" --library-path "${'$'}PREFIX/glibc/lib" "${'$'}INSTALL_DIR/opencode" --version
                elif [ -f "${'$'}PREFIX/glibc/lib/ld-linux-x86-64.so.2" ]; then
                  if [ -f "${'$'}PREFIX/glibc/lib/libantigem_sigsys.so" ]; then
                    env -u LD_PRELOAD LD_AUDIT="${'$'}PREFIX/glibc/lib/libantigem_sigsys.so" "${'$'}PREFIX/glibc/lib/ld-linux-x86-64.so.2" --library-path "${'$'}PREFIX/glibc/lib" "${'$'}INSTALL_DIR/opencode" --version
                  else
                    env -u LD_PRELOAD "${'$'}PREFIX/glibc/lib/ld-linux-x86-64.so.2" --library-path "${'$'}PREFIX/glibc/lib" "${'$'}INSTALL_DIR/opencode" --version
                  fi
                else
                  if ! "${'$'}INSTALL_DIR/opencode" --version; then
                    echo "ERROR: OpenCode binary installed at ${'$'}INSTALL_DIR/opencode, but could not execute because Termux glibc loader (${'$'}PREFIX/glibc/lib) is missing."
                    exit 2
                  fi
                fi
                echo "DONE: Installed OpenCode ${release.version} at ${'$'}INSTALL_DIR/opencode"
            """.trimIndent()

            val cmd = termux.launch(script, File("/"), emptyMap(), onLog)
            val finished = cmd.waitFor(15 * 60_000L)
            if (!finished) {
                cmd.kill(1000L)
                error("OpenCode installation timed out after 15 minutes.")
            }
            if (cmd.exitCode != 0) {
                error("OpenCode installation failed (exit code ${cmd.exitCode}). Check Termux output above.")
            }
        }
    }

    /** Uninstalls strictly JARVIS/user-owned `~/.opencode/bin/opencode` (and optional XDG data only if requested). */
    suspend fun uninstall(deleteData: Boolean, onLog: (String) -> Unit): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            stopOwnedServer(onLog)
            val dataBlock = if (deleteData) {
                """
                rm -rf "${'$'}HOME/.local/share/opencode" "${'$'}HOME/.config/opencode" "${'$'}HOME/.local/state/opencode" "${'$'}HOME/.cache/opencode" "${'$'}HOME/.opencode"
                echo "Removed OpenCode binary and data folders."
                """.trimIndent()
            } else {
                """
                rm -f "${'$'}HOME/.opencode/bin/opencode" "${'$'}HOME/.opencode/bin/opencode.new" "${'$'}HOME/.opencode/bin"/.download-*.tgz
                rmdir "${'$'}HOME/.opencode/bin" 2>/dev/null || true
                rmdir "${'$'}HOME/.opencode" 2>/dev/null || true
                echo "Removed OpenCode binary. Chats, settings, and logins were kept."
                """.trimIndent()
            }
            val cmd = termux.launch(dataBlock, File("/"), emptyMap(), onLog)
            cmd.waitFor(30_000L)
            if (cmd.exitCode != 0) error("Uninstall exited with code ${cmd.exitCode}")
        }
    }

    /**
     * Starts ONE owned `opencode serve --hostname 127.0.0.1 --port <freePort>` inside Termux
     * using an encrypted random password saved only in AndroidKeyVault, and waits until `/api/info` answers.
     */
    suspend fun startOwnedServer(workingDir: String, onLog: (String) -> Unit): Result<Pair<String, String>> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(TermuxBackend.isInstalled(appContext) && TermuxBackend.hasRunCommandPermission(appContext)) {
                    "Termux and RUN_COMMAND permission are required."
                }
                // Reuse existing healthy owned server instead of spawning duplicates
                val existingPort = prefs.termuxServerPort()
                val existingPw = prefs.loadTermuxServerPassword()
                if (existingPort in 1..65535 && !existingPw.isNullOrBlank() && pingServer("http://127.0.0.1:$existingPort", existingPw)) {
                    onLog("Reusing running OpenCode server on 127.0.0.1:$existingPort.")
                    return@runCatching "http://127.0.0.1:$existingPort" to existingPw
                }

                val port = pickFreeLoopbackPort()
                val password = randomHex(24)
                check(prefs.saveTermuxServerPassword(password)) {
                    "Secure Keystore vault unavailable; refusing to store OpenCode password in plaintext."
                }
                prefs.setTermuxServerPort(port)

                val qDir = ShellQuote.quote(workingDir.trim())
                val qPw = ShellQuote.quote(password)
                val script = """
                    set -eu
                    STATE_DIR="${'$'}HOME/.jarvis_opencode"
                    mkdir -p "${'$'}STATE_DIR"
                    PID_FILE="${'$'}STATE_DIR/serve.pid"
                    if [ -f "${'$'}PID_FILE" ]; then
                      OLD="$(cat "${'$'}PID_FILE" 2>/dev/null || true)"
                      if [ -n "${'$'}OLD" ] && [ -r "/proc/${'$'}OLD/cmdline" ] && grep -qi opencode "/proc/${'$'}OLD/cmdline" 2>/dev/null; then
                        kill "${'$'}OLD" 2>/dev/null || true
                        sleep 0.4
                      fi
                    fi
                    BIN="${'$'}HOME/.opencode/bin/opencode"
                    if [ ! -x "${'$'}BIN" ]; then
                      echo "ERROR: OpenCode binary missing at ${'$'}BIN."
                      exit 1
                    fi
                    WORKDIR=$qDir
                    if [ -z "${'$'}WORKDIR" ] || [ ! -d "${'$'}WORKDIR" ]; then
                      WORKDIR="${'$'}HOME"
                    fi
                    cd "${'$'}WORKDIR"
                    export OPENCODE_SERVER_PASSWORD=$qPw
                    export OPENCODE_DISABLE_AUTOUPDATE=1
                    export TMPDIR="${'$'}PREFIX/tmp"
                    if [ -f "${'$'}PREFIX/glibc/lib/ld-linux-aarch64.so.1" ]; then
                      unset LD_PRELOAD
                      nohup "${'$'}PREFIX/glibc/lib/ld-linux-aarch64.so.1" --library-path "${'$'}PREFIX/glibc/lib" "${'$'}BIN" serve --hostname 127.0.0.1 --port $port > "${'$'}STATE_DIR/serve.log" 2>&1 < /dev/null &
                    elif [ -f "${'$'}PREFIX/glibc/lib/ld-linux-x86-64.so.2" ]; then
                      unset LD_PRELOAD
                      if [ -f "${'$'}PREFIX/glibc/lib/libantigem_sigsys.so" ]; then
                        export LD_AUDIT="${'$'}PREFIX/glibc/lib/libantigem_sigsys.so"
                      fi
                      nohup "${'$'}PREFIX/glibc/lib/ld-linux-x86-64.so.2" --library-path "${'$'}PREFIX/glibc/lib" "${'$'}BIN" serve --hostname 127.0.0.1 --port $port > "${'$'}STATE_DIR/serve.log" 2>&1 < /dev/null &
                    else
                      echo "ERROR: Missing glibc dynamic loader in Termux (${'$'}PREFIX/glibc/lib). Install glibc-repo/glibc-runner or switch to Workspace Bridge / Direct Server mode."
                      exit 2
                    fi
                    echo ${'$'}! > "${'$'}PID_FILE"
                    echo "STARTED_PID=${'$'}!"
                """.trimIndent()

                val launchOut = StringBuffer()
                val cmd = termux.launch(script, File("/"), emptyMap()) { chunk ->
                    launchOut.append(chunk)
                    onLog(chunk.replace(password, "***"))
                }
                cmd.waitFor(20_000L)
                if (cmd.exitCode != 0) {
                    error("Failed to launch OpenCode server (exit ${cmd.exitCode}).")
                }
                val spawnedPid = parseKeyValues(launchOut.toString())["STARTED_PID"]?.toLongOrNull()

                val url = "http://127.0.0.1:$port"
                val deadline = System.currentTimeMillis() + 45_000L
                while (System.currentTimeMillis() < deadline) {
                    if (pingServer(url, password)) {
                        onLog("OpenCode server ready on 127.0.0.1:$port.")
                        return@runCatching url to password
                    }
                    if (spawnedPid != null && !isOwnedPidAlive(spawnedPid)) {
                        val tail = readServeLogTail()
                        stopOwnedServer(onLog)
                        error(
                            "OpenCode server (PID $spawnedPid) exited immediately before answering /api/info." +
                                if (tail.isNotBlank()) "\n$tail" else " Check ~/.jarvis_opencode/serve.log in Termux."
                        )
                    }
                    delay(400L)
                }
                val tail = readServeLogTail()
                stopOwnedServer(onLog)
                error(
                    "OpenCode server did not answer /api/info within 45s." +
                        if (tail.isNotBlank()) "\n$tail" else " Check glibc compatibility and ~/.jarvis_opencode/serve.log in Termux."
                )
            }
        }

    suspend fun stopOwnedServer(onLog: (String) -> Unit = {}): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (!TermuxBackend.isInstalled(appContext) || !TermuxBackend.hasRunCommandPermission(appContext)) return@runCatching
            val script = """
                kill_tree() {
                  sig="${'$'}1"
                  root="${'$'}2"
                  for f in /proc/[0-9]*/stat; do
                    [ -r "${'$'}f" ] || continue
                    pid="${'$'}{f#/proc/}"
                    pid="${'$'}{pid%/stat}"
                    ppid="$(sed 's/.*) [^ ]* \([0-9]*\) .*/\1/' "${'$'}f" 2>/dev/null || true)"
                    if [ "${'$'}ppid" = "${'$'}root" ] && [ "${'$'}pid" != "${'$'}root" ]; then
                      kill_tree "${'$'}sig" "${'$'}pid"
                    fi
                  done
                  kill "-${'$'}sig" "${'$'}root" 2>/dev/null || true
                }
                PID_FILE="${'$'}HOME/.jarvis_opencode/serve.pid"
                if [ -f "${'$'}PID_FILE" ]; then
                  PID="$(cat "${'$'}PID_FILE" 2>/dev/null || true)"
                  if [ -n "${'$'}PID" ] && [ -r "/proc/${'$'}PID/cmdline" ] && grep -qi opencode "/proc/${'$'}PID/cmdline" 2>/dev/null; then
                    kill_tree TERM "${'$'}PID"
                    sleep 0.8
                    if [ -r "/proc/${'$'}PID/cmdline" ] && grep -qi opencode "/proc/${'$'}PID/cmdline" 2>/dev/null; then
                      kill_tree KILL "${'$'}PID"
                    fi
                    echo "Stopped owned OpenCode PID ${'$'}PID (and child processes)."
                  fi
                  rm -f "${'$'}PID_FILE"
                fi
            """.trimIndent()
            val cmd = termux.launch(script, File("/"), emptyMap(), onLog)
            cmd.waitFor(10_000L)
            prefs.setTermuxServerPort(0)
        }
    }

    private fun isOwnedPidAlive(pid: Long): Boolean {
        val out = StringBuffer()
        val script = """[ -r "/proc/$pid/cmdline" ] && grep -qi opencode "/proc/$pid/cmdline" 2>/dev/null && echo ALIVE=1 || echo ALIVE=0"""
        val cmd = runCatching {
            termux.launch(script, File("/"), emptyMap()) { out.append(it) }
        }.getOrNull() ?: return true // fail open if probe itself cannot launch
        cmd.waitFor(5_000L)
        if (cmd.isAlive) cmd.kill(300L)
        return parseKeyValues(out.toString())["ALIVE"] != "0"
    }

    private fun readServeLogTail(): String {
        val out = StringBuffer()
        val script = """tail -n 12 "${'$'}HOME/.jarvis_opencode/serve.log" 2>/dev/null || true"""
        val cmd = runCatching {
            termux.launch(script, File("/"), emptyMap()) { out.append(it) }
        }.getOrNull() ?: return ""
        cmd.waitFor(5_000L)
        if (cmd.isAlive) cmd.kill(300L)
        return out.toString().trim().takeLast(600)
    }

    private fun pingServer(baseUrl: String, password: String): Boolean = runCatching {
        val req = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/api/info")
            .header("Authorization", Credentials.basic("opencode", password))
            .get()
            .build()
        http.newBuilder().readTimeout(3, TimeUnit.SECONDS).build().newCall(req).execute().use { it.isSuccessful }
    }.getOrDefault(false)

    private fun httpGetString(url: String): String {
        val req = Request.Builder().url(url).get().build()
        return http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code} from $url")
            resp.body?.string().orEmpty()
        }
    }

    private fun pickFreeLoopbackPort(): Int = ServerSocket(0).use { it.localPort }

    private fun randomHex(byteCount: Int): String {
        val buf = ByteArray(byteCount)
        SecureRandom().nextBytes(buf)
        return buf.joinToString("") { "%02x".format(it) }
    }

    private fun parseKeyValues(raw: String): Map<String, String> =
        raw.lineSequence()
            .map { it.trim() }
            .filter { it.contains('=') }
            .associate { line ->
                line.substringBefore('=').trim() to line.substringAfter('=').trim()
            }
}
