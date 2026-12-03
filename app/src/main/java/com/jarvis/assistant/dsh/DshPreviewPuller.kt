package com.jarvis.assistant.dsh

import android.content.Context
import android.util.Base64
import com.jarvis.assistant.tools.terminal.TermuxBackend
import java.io.File

/**
 * DSH builds inside Termux, whose files the app cannot read directly. After a web build this copies the newest
 * web project (index.html and its assets) out of Termux into the Jarvis workspace so Jarvis can serve and open it.
 */
object DshPreviewPuller {
    private const val TERMUX_HOME = "/data/data/com.termux/files/home"

    fun pull(context: Context, workdir: String?, sinceMinutes: Int, targetRoot: File): File? {
        if (!TermuxBackend.isInstalled(context)) return null
        val base = workdir?.trim()?.takeIf { it.startsWith("/") } ?: "$TERMUX_HOME/jarvis-workspace"
        val out = StringBuffer()
        val cmd = try {
            TermuxBackend(context).launch(buildScript(base, sinceMinutes), File("/"), emptyMap()) { out.append(it) }
        } catch (_: Exception) {
            return null
        }
        if (!cmd.waitFor(60_000L)) {
            cmd.kill()
            return null
        }
        return parse(out.toString(), targetRoot)
    }

    internal fun buildScript(base: String, sinceMinutes: Int): String {
        val q = "'" + base.replace("'", "'\\''") + "'"
        return """
B=$q
pick() { find "${'$'}B" -maxdepth 4 -type f -name "${'$'}1" -mmin -$sinceMinutes -not -path '*/node_modules/*' -printf '%T@ %p\n' 2>/dev/null | sort -nr | head -1 | cut -d' ' -f2-; }
IDX="${'$'}(pick index.html)"
[ -z "${'$'}IDX" ] && IDX="${'$'}(pick '*.html')"
if [ -z "${'$'}IDX" ]; then echo "@@NONE"; exit 0; fi
D="${'$'}(dirname "${'$'}IDX")"
cd "${'$'}D" || { echo "@@NONE"; exit 0; }
echo "@@DIR ${'$'}(basename "${'$'}D")"
find . -maxdepth 4 -type f \( -name '*.html' -o -name '*.css' -o -name '*.js' -o -name '*.json' -o -name '*.svg' -o -name '*.png' -o -name '*.jpg' -o -name '*.jpeg' -o -name '*.webp' -o -name '*.gif' -o -name '*.ico' -o -name '*.mp3' -o -name '*.wav' -o -name '*.woff2' -o -name '*.txt' \) -not -path '*/node_modules/*' -size -3000k 2>/dev/null | head -80 | while IFS= read -r f; do printf '@@FILE %s\n' "${'$'}f"; base64 -w0 "${'$'}f"; printf '\n@@END\n'; done
echo "@@DONE"
""".trimIndent()
    }

    internal fun parse(output: String, targetRoot: File): File? {
        var dirName: String? = null
        var current: String? = null
        var root: File? = null
        var written = 0
        for (raw in output.lineSequence()) {
            val line = raw.trimEnd('\r')
            when {
                line.startsWith("@@NONE") -> return null
                line.startsWith("@@DIR ") -> {
                    dirName = line.removePrefix("@@DIR ").trim().replace(Regex("[^A-Za-z0-9._-]"), "-").ifBlank { "preview" }
                    if (dirName == "." || dirName == "..") dirName = "preview"
                    root = File(targetRoot, dirName).also { it.mkdirs() }
                }
                line.startsWith("@@FILE ") -> current = line.removePrefix("@@FILE ").trim()
                line == "@@END" -> current = null
                current != null && root != null && line.isNotBlank() -> {
                    val rel = current.removePrefix("./")
                    val dest = File(root, rel)
                    val inside = dest.canonicalPath.startsWith(root.canonicalPath + File.separator)
                    if (inside) {
                        try {
                            dest.parentFile?.mkdirs()
                            dest.writeBytes(Base64.decode(line, Base64.DEFAULT))
                            written++
                        } catch (_: Exception) { }
                    }
                    current = null
                }
            }
        }
        return if (written > 0) root else null
    }
}
