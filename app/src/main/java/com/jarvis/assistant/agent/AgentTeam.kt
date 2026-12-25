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
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

data class TeamTask(val name: String, val brief: String, val files: List<String>, val last: Boolean)
data class TeamPlan(val shared: String, val tasks: List<TeamTask>)

/** Plan by four-way discussion, build in parallel, review, fix, then judge. The order is fixed by code, not left to the model. */
class AgentTeam(
    private val manager: AgentManager,
    private val runner: suspend (AgentRole, prompt: String, claims: List<String>, onActivity: (String) -> Unit) -> String
) {
    private val slots = Semaphore(SubAgentTool.MAX_PARALLEL)

    private suspend fun agent(label: String, system: String, prompt: String, claims: List<String> = emptyList()): String {
        val writes = claims.isNotEmpty()
        val tools = if (writes) AgentRoles.WORKER.allowed else AgentRoles.EXPLORE.allowed
        val role = AgentRole("agent_team", label, if (writes) Risk.WRITE else Risk.READ, tools, system, "", maxRounds = 40, budgetMs = 420_000L, scoped = writes)
        return slots.withPermit {
            try {
                manager.runForeground("team:$label", prompt, claims, {}) { onActivity ->
                    // Team members never start helpers of their own.
                    withContext(AgentDepth(AgentDepth.MAX)) { runner(role, prompt, claims, onActivity) }
                }.trim()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "FAILED: ${e.message ?: e.javaClass.simpleName}"
            }
        }
    }

    private suspend fun panel(members: List<Pair<String, String>>, prompt: String): List<Pair<String, String>> = coroutineScope {
        members.map { (name, system) -> async { name to agent(name, system, prompt) } }.awaitAll()
    }

    private fun join(replies: List<Pair<String, String>>) = replies.joinToString("\n\n") { "## ${it.first}\n${it.second.take(4_000)}" }

    suspend fun execute(goal: String, folder: String): String {
        manager.teamStartedAt = manager.now()
        try {
            manager.headline = "Team 1/5 · Planning talk"
            var talk = ""
            for ((name, angle) in COUNCIL) {
                val reply = agent(name, "You are the $name in a planning meeting. $angle Answer the others where you disagree. Under 300 words. Change no files.",
                    "Goal:\n$goal\n\nDiscussion so far:\n${talk.ifEmpty { "You speak first." }}")
                if (reply.startsWith("FAILED:")) return "The team could not start: ${reply.removePrefix("FAILED: ")}"
                talk += "\n\n## $name\n${reply.take(2_500)}"
            }
            val planPrompt = "Goal:\n$goal\n\nDiscussion:$talk\n\n" +
                "Reply with only JSON: {\"shared\":\"names, interfaces and conventions every builder must follow\"," +
                "\"tasks\":[{\"name\":\"graphics\",\"brief\":\"what to build\",\"files\":[\"graphics.js\"],\"last\":false}]}. " +
                "Use 2 to 8 specialists. Each task owns different files, relative to the output folder. " +
                "Set last=true only for the task that joins the others together."
            val plan = parsePlan(agent("lead-planner", "You are the lead planner. Turn the discussion into a build plan. Change no files.", planPrompt), folder)
                ?: parsePlan(agent("lead-planner", "Reply with valid JSON only, no other words.", planPrompt), folder)
                ?: return "The team stopped: the planner did not return a usable plan."

            manager.headline = "Team 2/5 · Building (${plan.tasks.size} agents)"
            val built = mutableListOf<Pair<String, String>>()
            for (wave in waves(plan.tasks)) {
                built += coroutineScope {
                    wave.map { t ->
                        async {
                            t.name to agent(
                                t.name, "You are the ${t.name} specialist. Write complete, working files with no placeholders. " +
                                    "Write only your own files and follow the shared rules exactly.",
                                "Goal:\n$goal\n\nShared rules:\n${plan.shared}\n\nYour job:\n${t.brief}\n\nYour files:\n${t.files.joinToString("\n")}",
                                t.files
                            )
                        }
                    }.awaitAll()
                }
            }

            manager.headline = "Team 3/5 · Reviewing"
            val about = "Goal:\n$goal\n\nThe work is in the folder $folder. Read the files.\n\nShared rules:\n${plan.shared}\n\nBuilder reports:\n${join(built)}"
            val reviews = panel(REVIEWERS.map { (name, focus) ->
                name to "You are a reviewer. Look only for $focus. Report each problem with file, evidence and fix. " +
                    "If you find none, reply NO DEFECTS. Change no files."
            }, about)

            manager.headline = "Team 4/5 · Fixing"
            var fixes = if (reviews.all { it.second.startsWith("NO DEFECTS") }) "Reviewers found nothing to fix."
            else agent("fixer", "You fix the problems reviewers found. Verify each against the files first.", "$about\n\nFindings:\n${join(reviews)}", listOf(folder))

            manager.headline = "Team 5/5 · Judging"
            var verdicts = judge(about, fixes)
            var score = average(verdicts.map { it.second })
            if (score != null && score < PASS) {
                manager.headline = "Team · Second fix round"
                fixes = agent("fixer", "You fix what the judges marked down.", "$about\n\nJudges said:\n${join(verdicts)}", listOf(folder))
                manager.headline = "Team · Judging again"
                verdicts = judge(about, fixes)
                score = average(verdicts.map { it.second })
            }
            val rating = score?.let { String.format(java.util.Locale.US, "%.1f/10", it) } ?: "not scored"
            manager.headline = "Team finished · $rating"
            return "Team finished. Judges' average: $rating. Files are in $folder. Nothing was run or played; this was judged by reading the files.\n\n" +
                "Built by: ${built.joinToString { it.first }}\n\nFixes:\n${fixes.take(2_000)}\n\nJudges:\n${join(verdicts).take(4_000)}"
        } finally {
            if (manager.headline?.startsWith("Team finished") != true) manager.headline = null
        }
    }

    private suspend fun judge(about: String, fixes: String) = panel(JUDGES.map { (name, view) ->
        name to "You are a judge who cares about $view. Read the files yourself. Give your reasons briefly, " +
            "then end with one line: SCORE: n/10. Change no files."
    }, "$about\n\nFixes made:\n${fixes.take(3_000)}")

    companion object {
        private const val PASS = 7.0
        private const val MAX_TASKS = 8
        private val COUNCIL = listOf(
            "architect" to "Propose the structure and how the parts connect.",
            "designer" to "Think about what the user will see and enjoy.",
            "engineer" to "Point out what is hard and what can really be built.",
            "critic" to "Find gaps and risks in what was proposed."
        )
        private val REVIEWERS = listOf(
            "bug-reviewer" to "bugs that stop it working", "limits-reviewer" to "limits and edge cases",
            "integration-reviewer" to "parts that do not fit together", "quality-reviewer" to "missing or weak features against the goal"
        )
        private val JUDGES = listOf("judge-function" to "whether it works", "judge-design" to "user experience", "judge-goal" to "whether the goal was met")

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
