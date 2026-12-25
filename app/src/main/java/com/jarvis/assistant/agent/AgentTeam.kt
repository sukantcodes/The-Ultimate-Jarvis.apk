package com.jarvis.assistant.agent

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jarvis.assistant.tools.Risk
import com.jarvis.assistant.tools.Tool
import com.jarvis.assistant.tools.ToolContext
import com.jarvis.assistant.tools.ToolParam
import com.jarvis.assistant.tools.ToolResult
import com.jarvis.assistant.tools.ToolSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

data class TeamTask(val name: String, val brief: String, val files: List<String>, val last: Boolean)
data class TeamPlan(val shared: String, val tasks: List<TeamTask>)

/** Plan by four-way discussion, build in parallel, review, fix, then judge. The order is fixed by code, not left to the model. */
class AgentTeam(
    private val manager: AgentManager,
    /** Problems with the files a builder claimed, such as a missing or empty file. */
    private val check: (List<String>) -> List<String> = { emptyList() },
    private val runner: suspend (AgentRole, prompt: String, claims: List<String>, onActivity: (String) -> Unit) -> String
) {
    private val slots = Semaphore(SubAgentTool.MAX_PARALLEL)
    private val oneTeam = Mutex()

    private class Stopped : RuntimeException()

    private fun checkStopped() {
        if (manager.teamStopRequested) throw Stopped()
    }

    private fun failed(reply: String) = reply.startsWith(FAILED)

    private suspend fun agent(member: TeamMember, prompt: String, claims: List<String> = emptyList()): String {
        val writes = claims.isNotEmpty()
        val tools = if (writes) AgentRoles.WORKER.allowed else AgentRoles.EXPLORE.allowed
        val role = AgentRole(
            "agent_team", member.name, if (writes) Risk.WRITE else Risk.READ, tools, member.system, "",
            maxRounds = if (writes) 60 else 30, budgetMs = if (writes) 600_000L else 300_000L, scoped = writes
        )
        return slots.withPermit {
            checkStopped()
            try {
                val reply = manager.runForeground("team:${member.name}", prompt, claims, {}) { onActivity ->
                    // Team members never start helpers of their own.
                    withContext(AgentDepth(AgentDepth.MAX)) { runner(role, prompt, claims, onActivity) }
                }.trim()
                when (reply) {
                    "" -> "$FAILED no reply"
                    AgentManager.STOPPED_REPLY -> "$FAILED stopped by the user"
                    else -> reply
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "$FAILED ${e.message ?: e.javaClass.simpleName}"
            }
        }
    }

    private suspend fun panel(members: List<TeamMember>, prompt: String): List<Pair<String, String>> = coroutineScope {
        members.map { m -> async { m.name to agent(m, prompt) } }.awaitAll()
    }

    /** A builder gets one more try when it fails or leaves its files missing or unfinished. */
    private suspend fun build(task: TeamTask, brief: String): Pair<String, String> {
        val member = TeamRoster.builder(task)
        var reply = agent(member, brief, task.files)
        val problems = if (failed(reply)) listOf(reply) else check(task.files)
        if (problems.isNotEmpty() && !reply.contains("stopped by the user")) {
            reply = agent(member, "$brief\n\nYour first try had these problems, fix them:\n${problems.take(8).joinToString("\n")}", task.files)
        }
        return task.name to reply
    }

    private fun join(replies: List<Pair<String, String>>) = replies.joinToString("\n\n") { "## ${it.first}\n${it.second.take(4_000)}" }

    private fun stage(text: String) {
        checkStopped()
        manager.headline = text
    }

    suspend fun execute(goal: String, folder: String): String {
        if (!oneTeam.tryLock()) return "An agent team is already working. Wait for it or stop it first."
        var ending: String? = null
        try {
            manager.teamStopRequested = false
            manager.teamStartedAt = manager.now()

            stage("Team 1/5 · Planning talk")
            var talk = ""
            for (member in TeamRoster.COUNCIL) {
                val reply = agent(member, "Goal:\n$goal\n\nDiscussion so far:\n${talk.ifEmpty { "You speak first." }}")
                // One silent planner does not sink the meeting, but a first speaker who cannot run means none can.
                if (!failed(reply)) talk += "\n\n## ${member.name}\n${reply.take(2_500)}"
                else if (talk.isEmpty()) { checkStopped(); return "The team could not start: ${reply.removePrefix(FAILED).trim()}" }
            }
            val planPrompt = "Goal:\n$goal\n\nDiscussion:$talk\n\n" +
                "Reply with only JSON: {\"shared\":\"names, interfaces and conventions every builder must follow\"," +
                "\"tasks\":[{\"name\":\"graphics\",\"brief\":\"what to build\",\"files\":[\"graphics.js\"],\"last\":false}]}. " +
                "Use 2 to 8 specialists. Each task owns different files, relative to the output folder. " +
                "Set last=true only for the task that joins the others together."
            var plan = parsePlan(agent(TeamRoster.LEAD, planPrompt), folder)
            if (plan == null) {
                checkStopped()
                plan = parsePlan(agent(TeamRoster.LEAD, "$planPrompt\nYour last reply was not valid JSON. Reply with the JSON only."), folder)
            }
            if (plan == null) { checkStopped(); return "The team stopped: the planner did not return a usable plan." }

            stage("Team 2/5 · Building (${plan.tasks.size} agents)")
            val built = mutableListOf<Pair<String, String>>()
            for (wave in waves(plan.tasks)) {
                checkStopped()
                built += coroutineScope {
                    wave.map { t ->
                        async {
                            build(t, "Goal:\n$goal\n\nShared rules:\n${plan.shared}\n\nYour job:\n${t.brief}\n\nYour files:\n${t.files.joinToString("\n")}")
                        }
                    }.awaitAll()
                }
            }

            stage("Team 3/5 · Reviewing")
            val about = "Goal:\n$goal\n\nThe work is in the folder $folder. Read the files.\n\nShared rules:\n${plan.shared}\n\nBuilder reports:\n${join(built)}"
            val reviews = panel(TeamRoster.REVIEWERS, about)
            val findings = reviews.filter { !failed(it.second) && !it.second.startsWith("NO DEFECTS") }

            stage("Team 4/5 · Fixing")
            var fixes = when {
                findings.isNotEmpty() -> agent(TeamRoster.FIXER, "$about\n\nFindings:\n${join(findings)}", listOf(folder))
                reviews.all { failed(it.second) } -> "No reviewer could run, so nothing was checked or fixed."
                else -> "Reviewers found nothing to fix."
            }

            stage("Team 5/5 · Judging")
            var verdicts = panel(TeamRoster.JUDGES, "$about\n\nFixes made:\n${fixes.take(3_000)}")
            var score = average(verdicts.map { it.second })
            if (score != null && score < PASS) {
                stage("Team · Second fix round")
                fixes = agent(TeamRoster.FIXER, "$about\n\nThe judges marked this down:\n${join(verdicts)}", listOf(folder))
                stage("Team · Judging again")
                verdicts = panel(TeamRoster.JUDGES, "$about\n\nFixes made:\n${fixes.take(3_000)}")
                score = average(verdicts.map { it.second })
            }
            checkStopped()
            val rating = score?.let { String.format(java.util.Locale.US, "%.1f/10", it) } ?: "not scored"
            ending = "Team finished · $rating"
            val broken = built.filter { failed(it.second) }.map { it.first }
            return "Team finished. Judges' average: $rating. Files are in $folder. Nothing was run or played; this was judged by reading the files.\n\n" +
                "Built by: ${built.joinToString { it.first }}" + (if (broken.isEmpty()) "" else "\nFAILED builders: ${broken.joinToString()}") +
                "\n\nFixes:\n${fixes.take(2_000)}\n\nJudges:\n${join(verdicts).take(4_000)}"
        } catch (e: Stopped) {
            return "The user stopped the agent team. Files written so far are in $folder."
        } finally {
            manager.headline = ending
            oneTeam.unlock()
        }
    }

    companion object {
        private const val PASS = 7.0
        private const val MAX_TASKS = 8
        private const val FAILED = "FAILED:"

        fun average(verdicts: List<String>): Double? = verdicts
            .mapNotNull { Regex("SCORE:\\s*(\\d+(?:\\.\\d+)?)\\s*/\\s*10").findAll(it).lastOrNull()?.groupValues?.get(1)?.toDoubleOrNull() }
            .filter { it <= 10 }.takeIf { it.isNotEmpty() }?.average()

        /** Null when the reply is not a plan. File paths that would leave the output folder are refused. */
        fun parsePlan(reply: String, folder: String): TeamPlan? = runCatching {
            val o = JsonParser.parseString(reply.substring(reply.indexOf('{'), reply.lastIndexOf('}') + 1)).asJsonObject
            fun JsonObject.text(key: String) = get(key)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
            val tasks = o.getAsJsonArray("tasks").take(MAX_TASKS).mapNotNull { element ->
                val t = element.asJsonObject
                val name = t.text("name").lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(30)
                val files = t.getAsJsonArray("files").map { it.asString.trim().replace('\\', '/') }
                    .filter { f -> f.isNotEmpty() && !f.startsWith("/") && f.split('/').none { it == ".." || it == ".jarvis" || it == "." } }
                    .map { "${folder.trimEnd('/')}/$it" }
                if (name.isEmpty() || files.isEmpty()) null
                else TeamTask(name, t.text("brief"), files, t.text("last") == "true")
            }
            if (tasks.isEmpty()) null else TeamPlan(o.text("shared").take(4_000), tasks)
        }.getOrNull()

        /** Tasks that share files never run together, and joining tasks run after the rest. */
        fun waves(tasks: List<TeamTask>): List<List<TeamTask>> {
            val out = mutableListOf<MutableList<TeamTask>>()
            for (group in listOf(tasks.filter { !it.last }, tasks.filter { it.last })) {
                val start = out.size
                for (task in group) {
                    val wave = out.drop(start).firstOrNull { w -> w.none { PathClaims.overlaps(it.files, task.files) } }
                    if (wave == null) out.add(mutableListOf(task)) else wave.add(task)
                }
            }
            return out
        }
    }
}

class AgentTeamTool(private val team: AgentTeam) : Tool {
    override val spec = ToolSpec(
        "agent_team",
        "Run a full agent team for a big build such as a game, app or website: four planners discuss, specialists build in parallel, " +
            "four reviewers look for defects, a fixer repairs them and three judges score it. Use it when the user asks for a team or many agents, " +
            "or the job is large. It costs many model calls, so never use it for small jobs.",
        listOf(
            ToolParam("goal", required = true, description = "Everything the user wants, in full."),
            ToolParam("folder", required = true, description = "New workspace folder for the result, e.g. car-game")
        ),
        Risk.WRITE, "agent"
    )

    override val timeoutMs: Long = 3_600_000L

    override fun describe(args: JsonObject) = "Agent team: " + args.get("goal")?.asString.orEmpty().take(80)

    override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
        val goal = args.get("goal")?.asString?.trim().orEmpty()
        val folder = args.get("folder")?.asString?.trim()?.trimEnd('/').orEmpty()
        if (goal.isEmpty() || folder.isEmpty() || folder == "." || folder.startsWith("/") || folder.split('/').any { it == ".." || it == ".jarvis" }) {
            return ToolResult.Error("Give a goal and a plain folder name inside the workspace.")
        }
        return ToolResult.Ok(team.execute(goal, folder))
    }
}
