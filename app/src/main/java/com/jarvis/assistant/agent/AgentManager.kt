package com.jarvis.assistant.agent

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import java.io.File
import java.util.UUID
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** How many agents deep the current coroutine is. The main agent is 0. */
class AgentDepth(val depth: Int) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<AgentDepth> { const val MAX = 2 }
}

enum class AgentStatus { RUNNING, DONE, FAILED, STOPPED, INTERRUPTED }

data class AgentRun(
    val id: String,
    val agent: String,
    val task: String,
    val claims: List<String>,
    val startedAt: Long,
    val status: AgentStatus = AgentStatus.RUNNING,
    val activity: String = "",
    val report: String = ""
)

/** Every agent run: what is working now, what it said, and how to stop it. Finished runs survive a restart. */
class AgentManager(
    private val dir: File?,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val runs = LinkedHashMap<String, AgentRun>()
    private val jobs = HashMap<String, Job>()

    private val _changes = MutableStateFlow(0L)
    /** Goes up whenever a run or the team headline changes, so screens redraw only then. */
    val changes: StateFlow<Long> = _changes
    private fun changed() = _changes.update { it + 1 }

    init { load() }

    /** What the agent team is doing now, shown above the chat box. */
    @Volatile var headline: String? = null
        set(value) { field = value; changed() }
    @Volatile var teamStartedAt: Long = 0L
    @Volatile var teamStopRequested = false

    /** Stops the team: nothing new starts and its running members are cancelled. */
    fun stopTeam() {
        teamStopRequested = true
        list().filter { it.status == AgentStatus.RUNNING && it.agent.startsWith("team:") }.forEach { stop(it.id) }
        changed()
    }
    fun now(): Long = clock()

    @Synchronized fun list(): List<AgentRun> = runs.values.sortedByDescending { it.startedAt }
    @Synchronized fun get(id: String): AgentRun? = runs[id]

    /** Why a new run can not start, or null. Two writers must never own the same files. */
    @Synchronized private fun refusal(claims: List<String>): String? {
        val running = runs.values.filter { it.status == AgentStatus.RUNNING }
        if (running.size >= MAX_RUNNING) return "$MAX_RUNNING agents are already running. Wait for one to finish."
        val clash = running.firstOrNull { claims.isNotEmpty() && it.claims.isNotEmpty() && PathClaims.overlaps(claims, it.claims) }
        return clash?.let { "Agent ${it.id} is still writing some of those files. Wait for it or stop it." }
    }

    @Synchronized private fun open(agent: String, task: String, claims: List<String>): AgentRun {
        refusal(claims)?.let { throw IllegalStateException(it) }
        val run = AgentRun(UUID.randomUUID().toString().take(8), agent, task.take(4_000), claims, clock())
        runs[run.id] = run
        changed()
        return run
    }

    /** Starts the work and returns at once. */
    fun startBackground(agent: String, task: String, claims: List<String>, work: suspend ((String) -> Unit) -> String): AgentRun {
        val run = open(agent, task, claims)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                finish(run.id, AgentStatus.DONE, work { note(run.id, it) })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                finish(run.id, AgentStatus.FAILED, e.message ?: e.javaClass.simpleName)
            }
        }
        synchronized(this) { jobs[run.id] = job }
        job.invokeOnCompletion { finish(run.id, AgentStatus.STOPPED, "Stopped.") }
        job.start()
        return run
    }

    /** Runs the work while the caller waits, so it can still be watched and stopped. */
    suspend fun runForeground(
        agent: String, task: String, claims: List<String>, onActivity: (String) -> Unit,
        work: suspend ((String) -> Unit) -> String
    ): String {
        val run = open(agent, task, claims)
        return supervisorScope {
            val result = async { work { note(run.id, it); onActivity(it) } }
            synchronized(this@AgentManager) { jobs[run.id] = result }
            try {
                result.await().also { finish(run.id, AgentStatus.DONE, it) }
            } catch (e: CancellationException) {
                finish(run.id, AgentStatus.STOPPED, "Stopped.")
                // Rethrows when the whole turn was stopped; a Stop for this agent alone carries on.
                currentCoroutineContext().ensureActive()
                STOPPED_REPLY
            } catch (e: Exception) {
                finish(run.id, AgentStatus.FAILED, e.message ?: e.javaClass.simpleName)
                throw e
            }
        }
    }

    fun stop(id: String): Boolean {
        val job = synchronized(this) {
            if (runs[id]?.status != AgentStatus.RUNNING) return false
            jobs[id]
        }
        finish(id, AgentStatus.STOPPED, "Stopped.")
        job?.cancel()
        return true
    }

    @Synchronized private fun note(id: String, activity: String) {
        runs[id]?.let { if (it.status == AgentStatus.RUNNING) runs[id] = it.copy(activity = activity.take(200)); changed() }
    }

    @Synchronized private fun finish(id: String, status: AgentStatus, report: String) {
        val run = runs[id] ?: return
        if (run.status != AgentStatus.RUNNING) return
        val done = run.copy(status = status, report = report.take(20_000), activity = "")
        runs[id] = done
        jobs.remove(id)
        save(done)
        prune()
        changed()
    }

    private fun prune() {
        runs.values.filter { it.status != AgentStatus.RUNNING }.sortedByDescending { it.startedAt }.drop(KEEP).forEach {
            runs.remove(it.id)
            dir?.let { d -> File(d, "${it.id}.json").delete() }
        }
    }

    // Written field by field so names survive code shrinking across app updates.
    private fun save(run: AgentRun) {
        val d = dir ?: return
        runCatching {
            d.mkdirs()
            val o = JsonObject().apply {
                addProperty("id", run.id); addProperty("agent", run.agent); addProperty("task", run.task)
                add("claims", JsonArray().also { a -> run.claims.forEach(a::add) })
                addProperty("startedAt", run.startedAt); addProperty("status", run.status.name); addProperty("report", run.report)
            }
            File(d, "${run.id}.json").writeText(o.toString())
        }
    }

    @Synchronized private fun load() {
        dir?.listFiles { f -> f.name.endsWith(".json") }?.forEach { file ->
            runCatching {
                val o = JsonParser.parseString(file.readText()).asJsonObject
                val run = AgentRun(
                    o["id"].asString, o["agent"].asString, o["task"].asString, o.getAsJsonArray("claims").map { it.asString },
                    o["startedAt"].asLong, AgentStatus.valueOf(o["status"].asString), report = o["report"].asString
                )
                runs[run.id] = if (run.status == AgentStatus.RUNNING) run.copy(status = AgentStatus.INTERRUPTED) else run
            }
        }
    }

    companion object {
        const val MAX_RUNNING = 8
        const val STOPPED_REPLY = "The user stopped this agent before it finished."
        private const val KEEP = 50
    }
}
