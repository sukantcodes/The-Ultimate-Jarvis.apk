package com.jarvis.assistant.skills.lifetime

import android.content.Context
import com.jarvis.assistant.auth.AuthManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.TimeUnit

/**
 * The lifetime skill library. Installed skills are written to the phone at once and copied to the signed-in Google account,
 * so they stay for life across updates, reinstalls and new phones. Website and Document skills are put into the model's
 * instructions automatically on every such job (see [promptFor]).
 */
class LifetimeSkills private constructor(context: Context) {
    private val appContext = context.applicationContext
    val store = LifetimeSkillStore(File(appContext.filesDir, "lifetime_skills"), owner = { AuthManager.session.value?.userId ?: "guest" })
    private val http = OkHttpClient.Builder().addInterceptor(com.jarvis.assistant.network.NetworkGuard.shared).callTimeout(45, java.util.concurrent.TimeUnit.SECONDS).connectTimeout(12, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
    private val cloud = LifetimeSkillCloud(http)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncLock = Mutex()
    private val prefs = appContext.getSharedPreferences("jarvis_lifetime_skills", Context.MODE_PRIVATE)

    @Volatile var status: String = "Saved on this phone."
        private set

    init {
        // Whenever the signed-in account changes (sign-in, app start, switching), bring that account's skills up to date.
        scope.launch {
            AuthManager.session.distinctUntilChangedBy { it?.userId }.collect { syncNow() }
        }
    }

    // ---- Reading ------------------------------------------------------------------------------

    private fun builtIns(): List<LifetimeSkill> {
        val out = ArrayList<LifetimeSkill>()
        for (kind in SkillKind.values()) {
            val files = runCatching { appContext.assets.list("lifetime_skills/${kind.key}")?.filter { it.endsWith(".md") }?.sorted() }.getOrNull().orEmpty()
            for (file in files) {
                val text = runCatching { appContext.assets.open("lifetime_skills/${kind.key}/$file").bufferedReader().use { it.readText() } }.getOrNull() ?: continue
                val parsed = LifetimeSkillText.parse(text, file.removeSuffix(".md")) ?: continue
                val id = "builtin-" + LifetimeSkill.idFor(kind, parsed.name)
                out += LifetimeSkill(
                    id = id, kind = kind, name = parsed.name, description = parsed.description, body = parsed.body, source = "built into Jarvis",
                    enabled = prefs.getBoolean("builtin_on_$id", true), deleted = false, createdAtMs = 0L, updatedAtMs = 0L, builtIn = true
                )
            }
        }
        return out
    }

    /** Built-in skills first, then the owner's installed skills in install order. */
    fun all(): List<LifetimeSkill> = builtIns() + store.all()

    fun find(idOrName: String): LifetimeSkill? {
        val key = idOrName.trim().lowercase()
        return all().firstOrNull { it.id.lowercase() == key || it.name.lowercase() == key || LifetimeSkill.slug(it.name) == LifetimeSkill.slug(key) }
    }

    // ---- Changing -----------------------------------------------------------------------------

    fun install(kind: SkillKind, name: String, description: String, body: String, source: String): LifetimeSkill {
        require(name.isNotBlank()) { "The skill needs a name." }
        require(body.isNotBlank()) { "The skill has no instructions." }
        val saved = store.save(kind, name, description, body, source)
        syncSoon()
        return saved
    }

    /** Downloads a SKILL.md (or any markdown/text file) from GitHub and installs it. Blocking: run off the main thread. */
    fun installFromUrl(kind: SkillKind, url: String, nameOverride: String = "", descriptionOverride: String = ""): Result<LifetimeSkill> = runCatching {
        val candidates = rawCandidates(url)
        require(candidates.isNotEmpty()) { "Only github.com, raw.githubusercontent.com and gist.githubusercontent.com links can be installed." }
        var text: String? = null
        var used = ""
        var lastError: Exception? = null
        for (candidate in candidates) {
            try {
                text = download(candidate)
                used = candidate
                break
            } catch (e: Exception) {
                lastError = e
            }
        }
        val body = text ?: throw (lastError ?: IllegalStateException("Could not download that skill."))
        val fallback = nameOverride.ifBlank { used.substringBeforeLast('/').substringAfterLast('/').ifBlank { used.substringAfterLast('/').removeSuffix(".md") } }
        val parsed = LifetimeSkillText.parse(body, fallback) ?: error("That file has no usable skill instructions.")
        install(kind, nameOverride.ifBlank { parsed.name }, descriptionOverride.ifBlank { parsed.description }, parsed.body, url)
    }

    fun remove(idOrName: String): Boolean {
        val skill = store.find(idOrName) ?: return false
        val ok = store.remove(skill.id)
        if (ok) syncSoon()
        return ok
    }

    fun setEnabled(skill: LifetimeSkill, enabled: Boolean) {
        if (skill.builtIn) prefs.edit().putBoolean("builtin_on_${skill.id}", enabled).apply()
        else if (store.setEnabled(skill.id, enabled)) syncSoon()
    }

    // ---- What the model sees ------------------------------------------------------------------

    /** Instructions to add for this request: the mandatory Website / Document skills, plus the index of the Other shelf. */
    fun promptFor(userText: String, recentUserMessages: List<String>): String = runCatching {
        val skills = all()
        if (skills.isEmpty()) return@runCatching ""
        val kinds = LifetimeSkillPrompt.detect(userText, recentUserMessages)
        val mentioned = LifetimeSkillPrompt.mentionedOther(userText, skills)
        val mandatory = LifetimeSkillPrompt.mandatoryBlock(kinds, skills, mentioned)
        val index = LifetimeSkillPrompt.otherIndex(skills.filter { s -> mentioned.none { it.id == s.id } })
        listOf(mandatory, index).filter { it.isNotBlank() }.joinToString("\n")
    }.getOrDefault("")

    // ---- Account sync -------------------------------------------------------------------------

    fun syncSoon() { scope.launch { syncNow() } }

    suspend fun syncNow() = syncLock.withLock {
        if (!cloud.available) {
            status = if (AuthManager.session.value == null) "Saved on this phone. Sign in with Google to keep them for life." else "Saved on this phone. Cloud sync is not set up in this build."
            return@withLock
        }
        try {
            store.adoptGuestSkills()
            val remote = cloud.fetchAll()
            store.merge(remote)
            val remoteById = remote.associateBy { it.id }
            val toPush = store.all(includeDeleted = true).filter { mine -> (remoteById[mine.id]?.updatedAtMs ?: -1L) < mine.updatedAtMs }
            cloud.push(toPush)
            status = "Synced to your Google account at " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date()) + "."
        } catch (e: Exception) {
            status = "Saved on this phone. It will sync when the cloud is reachable (" + (e.message ?: "offline").take(80) + ")."
        }
    }

    // ---- Downloading --------------------------------------------------------------------------

    private fun download(url: String): String {
        val request = Request.Builder().url(url).header("Accept", "text/plain").build()
        return http.newCall(request).execute().use { r ->
            if (!r.isSuccessful) error("GitHub answered HTTP ${r.code} for $url")
            val source = r.body?.byteStream() ?: error("Empty answer from GitHub.")
            val buffer = java.io.ByteArrayOutputStream()
            val chunk = ByteArray(8192)
            var read = source.read(chunk)
            while (read >= 0) {
                buffer.write(chunk, 0, read)
                if (buffer.size() > MAX_DOWNLOAD_BYTES) error("That file is too large to be a skill.")
                read = source.read(chunk)
            }
            buffer.toString(Charsets.UTF_8.name())
        }
    }

    companion object {
        private const val MAX_DOWNLOAD_BYTES = 400 * 1024

        /** Turns a GitHub link into the raw file addresses to try, best first. Empty when the host is not allowed. */
        fun rawCandidates(input: String): List<String> {
            val url = input.trim().trimEnd('/')
            val match = Regex("^https://(www\\.)?([a-z0-9.]+)/(.*)$", RegexOption.IGNORE_CASE).find(url) ?: return emptyList()
            val host = match.groupValues[2].lowercase()
            val path = match.groupValues[3]
            if (host == "raw.githubusercontent.com" || host == "gist.githubusercontent.com") return listOf(url)
            if (host != "github.com") return emptyList()
            val parts = path.split('/').filter { it.isNotEmpty() }
            if (parts.size < 2) return emptyList()
            val owner = parts[0]
            val repo = parts[1].removeSuffix(".git")
            if (parts.size >= 5 && (parts[2] == "blob" || parts[2] == "raw")) {
                return listOf("https://raw.githubusercontent.com/$owner/$repo/${parts[3]}/${parts.drop(4).joinToString("/")}")
            }
            if (parts.size >= 4 && parts[2] == "tree") {
                val dir = parts.drop(4).joinToString("/")
                val base = "https://raw.githubusercontent.com/$owner/$repo/${parts[3]}" + if (dir.isEmpty()) "" else "/$dir"
                return listOf("$base/SKILL.md", "$base/README.md")
            }
            val base = "https://raw.githubusercontent.com/$owner/$repo"
            return listOf("$base/main/SKILL.md", "$base/master/SKILL.md", "$base/main/README.md", "$base/master/README.md")
        }

        @Volatile private var instance: LifetimeSkills? = null
        fun get(context: Context): LifetimeSkills =
            instance ?: synchronized(this) { instance ?: LifetimeSkills(context).also { instance = it } }
    }
}
