package com.jarvis.assistant.agent

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections

class AgentTeamTest {
    private val plan = """{"shared":"x","tasks":[{"name":"Graphics","brief":"g","files":["g.js"]},
        {"name":"cars","brief":"c","files":["c.js","../bad"]},{"name":"join","brief":"j","files":["index.html"],"last":true}]}"""

    @Test fun plan_stays_in_the_folder_and_joining_runs_last() {
        val parsed = AgentTeam.parsePlan("Here: $plan", "game")!!
        assertEquals(listOf("game/c.js"), parsed.tasks[1].files)
        assertEquals(listOf(listOf("graphics", "cars"), listOf("join")), AgentTeam.waves(parsed.tasks).map { w -> w.map { it.name } })
        assertNull(AgentTeam.parsePlan("no json", "game"))
        assertEquals(7.0, AgentTeam.average(listOf("ok SCORE: 6/10", "SCORE: 8/10", "none"))!!, 0.001)
    }

    @Test fun runs_every_stage() = runBlocking {
        val seen = Collections.synchronizedList(mutableListOf<String>())
        val team = AgentTeam(AgentManager(null), runner = { role, _, _, _ ->
            seen.add(role.description)
            when {
                role.description == "lead-planner" -> plan
                role.description.startsWith("judge") -> "SCORE: 9/10"
                else -> "found a bug"
            }
        })
        val result = team.execute("a game", "game")
        assertTrue(result, result.contains("9.0/10"))
        // 4 planners, 1 lead, 3 builders, 4 reviewers, 1 fixer, 3 judges
        assertEquals(16, seen.size)
    }

    @Test fun a_missing_file_gets_one_retry_and_stop_ends_the_team() = runBlocking {
        val seen = Collections.synchronizedList(mutableListOf<String>())
        val manager = AgentManager(null)
        var stopAt = ""
        val team = AgentTeam(manager, check = { files -> if (files.any { it.endsWith("g.js") }) listOf("g.js is missing") else emptyList() }, runner = { role, _, _, _ ->
            seen.add(role.description)
            if (role.description == stopAt) manager.stopTeam()
            when {
                role.description == "lead-planner" -> plan
                role.description.startsWith("judge") -> "SCORE: 9/10"
                else -> "NO DEFECTS"
            }
        })
        team.execute("a game", "game")
        assertEquals(2, seen.count { it == "graphics" })
        seen.clear()
        stopAt = "architect"
        assertTrue(team.execute("a game", "game").startsWith("The user stopped"))
        assertEquals(listOf("architect"), seen.toList())
        assertNull(manager.headline)
    }
}
