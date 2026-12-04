package com.jarvis.assistant.ui.chat

import com.jarvis.assistant.provider.ActivityStep
import com.jarvis.assistant.provider.StepState
import com.jarvis.assistant.provider.TurnActivity
import org.junit.Assert.assertEquals
import org.junit.Test

class CreationStagesTest {
    private fun step(tool: String) = ActivityStep(tool, tool, "index.html", "html", StepState.DONE, "")

    @Test fun stagesFollowTheToolsThatRan() {
        assertEquals(-1, CreationStages.of(TurnActivity("t", 1, steps = listOf(step("web_search")))))
        assertEquals(1, CreationStages.of(TurnActivity("t", 1, steps = listOf(step("write_file")))))
        assertEquals(2, CreationStages.of(TurnActivity("t", 1, steps = listOf(step("write_file"), step("project_check")))))
        assertEquals(3, CreationStages.of(TurnActivity("t", 1, steps = listOf(step("write_file"), step("preview_start")))))
        assertEquals(4, CreationStages.of(TurnActivity("t", 1, endedAt = 2, steps = listOf(step("write_file")))))
    }

    @Test fun stageNeverGoesBackAndPausedJobsAreNotDelivered() {
        val running = TurnActivity("t", 1, steps = listOf(step("write_file"), step("project_check"), step("write_file")))
        assertEquals(2, CreationStages.of(running))
        val paused = TurnActivity("t", 1, endedAt = 2, interrupted = true, steps = listOf(step("write_file"), step("project_check")))
        assertEquals(2, CreationStages.of(paused))
        val failed = TurnActivity("t", 1, endedAt = 2, failed = true, steps = listOf(step("write_file")))
        assertEquals(1, CreationStages.of(failed))
    }
}
