package com.jarvis.assistant.provider

import com.google.gson.JsonParser
import com.jarvis.assistant.tools.ToolArtifact
import com.jarvis.assistant.tools.ToolResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ExecutionAndPromptReliabilityTest {

    @Test
    fun executionLedgerCanonicalizesKeysAndReusesUnchangedReads() {
        val ledger = ExecutionLedger { 1234L }
        val a1 = JsonParser.parseString("""{"path":"src/index.html","offset":0}""").asJsonObject
        val a2 = JsonParser.parseString("""{"offset":0,"path":"src/index.html"}""").asJsonObject
        assertEquals(ledger.computeOpKey("read_file", a1), ledger.computeOpKey("read_file", a2))

        val first = ledger.beforeExecute("read_file", a1)
        assertTrue(first is PreExecutionDecision.Execute)
        ledger.recordOutcome((first as PreExecutionDecision.Execute).opKey, "read_file", "src/index.html", ToolResult.Ok("<html>hi</html>"))

        // Repeating read with identical unchanged epoch reuses cached output instead of re-executing
        val second = ledger.beforeExecute("read_file", a2)
        assertTrue(second is PreExecutionDecision.ReuseCached)
        assertTrue((second as PreExecutionDecision.ReuseCached).message.contains("<html>hi</html>"))

        // Mutating workspace advances epoch and invalidates prior read cache
        val writeArgs = JsonParser.parseString("""{"path":"src/index.html","content":"<html/>"}""").asJsonObject
        val w = ledger.beforeExecute("write_file", writeArgs) as PreExecutionDecision.Execute
        ledger.recordOutcome(w.opKey, "write_file", "src/index.html", ToolResult.Ok("wrote", listOf(ToolArtifact("src/index.html", "index.html", "text/html"))))

        val third = ledger.beforeExecute("read_file", a1)
        assertTrue(third is PreExecutionDecision.Execute)
        assertEquals(1, ledger.reusableArtifacts().size)
    }

    @Test
    fun executionLedgerNeverBlindRetriesConsequentialFailure() {
        val ledger = ExecutionLedger { 1000L }
        val args = JsonParser.parseString("""{"path":"important.pdf"}""").asJsonObject
        val exec = ledger.beforeExecute("delete_path", args) as PreExecutionDecision.Execute
        ledger.recordOutcome(exec.opKey, "delete_path", "important.pdf", ToolResult.Error("Permission denied"))

        val retry = ledger.beforeExecute("delete_path", args)
        assertTrue(retry is PreExecutionDecision.BlockRepeat)
        assertTrue((retry as PreExecutionDecision.BlockRepeat).reason.contains("Safety guard"))
    }

    @Test
    fun longPromptCapturesStartMiddleAndEndWithoutSilentDropOrTopicDrift() {
        val longPrompt = buildString {
            appendLine("Build an interactive cyberpunk analytics dashboard website in clean HTML/CSS/JS.")
            appendLine("1. Must render smoothly on 320px compact mobile screens.")
            appendLine("2. Include a real-time glowing telemetry line chart using canvas.")
            repeat(18) { idx ->
                appendLine("- Middle module $idx: support keyboard navigation and collapsible metric card.")
            }
            appendLine("Strict rule: Do not use React or Tailwind CSS.")
            appendLine("Final deliverable: verify layout cleanly and export downloadable CSV report.")
        }

        val spec = PromptContextManager.extractSpecification(longPrompt)
        assertEquals(TaskIntent.EXECUTE, spec.intent)
        assertTrue(spec.intent.expectsAction)
        assertTrue(spec.requirements.isNotEmpty())
        assertTrue(spec.exclusions.any { it.contains("Do not use React", ignoreCase = true) })
        assertTrue(spec.deliverables.any { it.contains("HTML", ignoreCase = true) })
        assertTrue(spec.primaryObjective.contains("cyberpunk", ignoreCase = true))

        // Base system prompt with noisy Maps/StudyBoard blocks gets pruned when unrelated
        val baseSys = "Core agent.\n[GOOGLE MAPS]: open_maps directions\n[STUDY BOARD]: study deck\n[YOUR OWN APP]: settings"
        val scoped = PromptContextManager.buildScopedSystemPrompt(baseSys, longPrompt)
        assertFalse(scoped.contains("[GOOGLE MAPS]"))
        assertFalse(scoped.contains("[STUDY BOARD]"))
        assertFalse(scoped.contains("[YOUR OWN APP]"))

        // Explicit overflow check against small model context window never silently truncates current prompt
        val hugePrompt = "Build system requirement. ".repeat(5_000)
        val overflow = PromptContextManager.buildContextSafely(
            history = emptyList(),
            newText = hugePrompt,
            attachments = emptyList(),
            systemText = "sys",
            tokenMode = TokenMode.BALANCED,
            modelContextTokens = 4_096L
        )
        assertTrue(overflow is ContextFitResult.ExceedsModelCapacity)
    }

    @Test
    fun intentClassifierDistinguishesExecuteExplainContinueAndPromptGen() {
        assertEquals(TaskIntent.CONTINUE, PromptContextManager.classifyIntent("Continue from step 3"))
        assertEquals(TaskIntent.EXPLAIN, PromptContextManager.classifyIntent("Explain how OkHttp connection pooling works"))
        assertEquals(TaskIntent.MODIFY_PROJECT, PromptContextManager.classifyIntent("Fix the RecyclerView nested scroll glitch in ChatFragment.kt"))
        assertEquals(TaskIntent.GENERATE_PROMPT, PromptContextManager.classifyIntent("Engineer a better prompt for my coffee shop website"))
    }

    @Test
    fun promptEngineerActivatesSmartlyAndSelfReviewsAnswers() {
        // Skips casual & detailed specs
        assertFalse(PromptEngineer.shouldActivate("hi"))
        assertFalse(PromptEngineer.shouldActivate("Explain what TCP congestion control is"))
        assertFalse(PromptEngineer.shouldActivate("Create a responsive coffee shop landing page with dark espresso gold palette, hero banner, tasting menu cards, footer, and online reservation modal using vanilla HTML and CSS".repeat(3)))

        // Activates for underspecified creative brief & explicit request
        assertTrue(PromptEngineer.shouldActivate("create a website for my cafe"))
        assertTrue(PromptEngineer.shouldActivate("make a logo"))
        assertTrue(PromptEngineer.shouldActivate("engineer a prompt for a futuristic space deck"))

        val spec = runBlocking {
            PromptEngineer.engineer("create a website for my cafe", isImageIntent = false)
        }
        assertEquals(PromptDomainKind.WEBSITE, spec.domain)
        assertTrue(spec.clarifications.isNotEmpty())
        assertTrue(spec.reviewNotes.isNotEmpty())

        val answered = spec.withAnswers(mapOf(spec.clarifications.first().id to "Warm minimalist luxury aesthetic"))
        assertFalse(answered.needsClarification)
        assertTrue(answered.enhancedPrompt.contains("Warm minimalist luxury aesthetic"))
    }

    @Test
    fun auditCompletionFlagsUnfulfilledActionAndFailures() {
        val spec = PromptContextManager.extractSpecification("Build a complete interactive HTML landing page website with tests.")
        val emptyLedger = ExecutionLedger()
        val auditMissing = PromptContextManager.auditCompletion(spec, "Here is how you could build an HTML page.", emptyLedger)
        assertFalse(auditMissing.allClear)
        assertTrue(auditMissing.missingDeliverables.isNotEmpty())

        val failedLedger = ExecutionLedger()
        val args = JsonParser.parseString("""{"path":"index.html"}""").asJsonObject
        val exec = failedLedger.beforeExecute("write_file", args) as PreExecutionDecision.Execute
        failedLedger.recordOutcome(exec.opKey, "write_file", "index.html", ToolResult.Error("Disk full"))
        val auditErr = PromptContextManager.auditCompletion(spec, "Done.", failedLedger)
        assertFalse(auditErr.allClear)
        assertEquals(1, auditErr.unresolvedFailures.size)
    }
}
