package com.jarvis.assistant.provider

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RoutingSkillHubRepairTest {

    @Test
    fun legacy_skillhub_chat_gemini_route_is_cleared_so_active_custom_provider_wins() {
        val ctx = RuntimeEnvironment.getApplication()
        val store = RoutingStore(MemoryStore())
        // Simulate the buggy route written earlier by ApiSkillHubActivity when selecting a Flash/Pro model
        store.set(WorkCategory.CHAT, Route(Route.GEMINI, "gemini-2.5-flash"))

        ProviderRuntime.repairSkillHubChatOverrideOnce(ctx, store)

        assertNull("SkillHub-seeded CHAT route should clear back to follow active provider", store.get(WorkCategory.CHAT))
    }

    @Test
    fun explicit_work_routing_gemini_choice_without_skillhub_model_id_is_preserved() {
        val ctx = RuntimeEnvironment.getApplication()
        val store = RoutingStore(MemoryStore())
        // WorkRoutingActivity writes empty modelId for explicit "Gemini (built-in)" selection
        store.set(WorkCategory.CHAT, Route(Route.GEMINI, ""))

        ProviderRuntime.repairSkillHubChatOverrideOnce(ctx, store)

        val retained = store.get(WorkCategory.CHAT)
        assertTrue(retained != null && retained.isGemini)
        assertEquals("", retained?.modelId)
    }
}
