package com.jarvis.assistant.upgrade

import android.content.Context
import android.graphics.Color
import com.jarvis.assistant.data.preferences.AppPreferences
import com.jarvis.assistant.network.GeminiLiveWebSocket
import com.jarvis.assistant.notifications.JarvisNotifKind
import com.jarvis.assistant.notifications.JarvisNotificationHub
import com.jarvis.assistant.presentation.PresentationTools
import com.jarvis.assistant.provider.LiveWorkProgress
import com.jarvis.assistant.tools.AuditLog
import com.jarvis.assistant.tools.Risk
import com.jarvis.assistant.tools.SecretRedactor
import com.jarvis.assistant.tools.ToolSpec
import com.jarvis.assistant.tools.ToolSchemas
import com.jarvis.assistant.tools.appcontrol.AppSettingsCatalog
import com.jarvis.assistant.tools.appcontrol.SettingsRegistry
import com.jarvis.assistant.ui.chat.ChatAttachmentPreviewActivity
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File

@RunWith(RobolectricTestRunner::class)
class JarvisAndroidIntegrationTest {

    private val ctx: Context get() = RuntimeEnvironment.getApplication()

    @Test
    fun imagePreviewAllowsGeneratedAndFoundImageDirectoriesAndBlocksTraversal() {
        val genImg = File(ctx.filesDir, "generated_images/flux_test.png").apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf(1, 2, 3, 4))
        }
        val foundImg = File(ctx.filesDir, "found_images/photo.jpg").apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf(1, 2, 3, 4))
        }
        val escaped = File(ctx.filesDir, "other_private/secret.png").apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf(1, 2, 3, 4))
        }

        assertTrue(ChatAttachmentPreviewActivity.isAllowedPreviewFile(ctx, genImg))
        assertTrue(ChatAttachmentPreviewActivity.isAllowedPreviewFile(ctx, foundImg))
        assertFalse(ChatAttachmentPreviewActivity.isAllowedPreviewFile(ctx, escaped))
    }

    @Test
    fun expandedSettingsCatalogAllowsZeroInteractionVoiceChangesAcrossAllStores() {
        val prefs = AppPreferences(ctx)
        val allDefs = AppSettingsCatalog.build(prefs) + AppSettingsCatalog.buildContextSettings(ctx)
        val registry = SettingsRegistry(allDefs)

        assertTrue(registry.change("app_theme", "dark") is SettingsRegistry.Outcome.Changed)
        assertEquals("dark", prefs.appTheme)

        assertTrue(registry.change("app_font", "space") is SettingsRegistry.Outcome.Changed)
        assertEquals("space", prefs.appFont)

        assertTrue(registry.change("crystal_background", "dd_aurora_lake") is SettingsRegistry.Outcome.Changed)
        assertEquals("dd_aurora_lake", prefs.crystalBackground)

        assertTrue(registry.change("liquid_glass_enabled", "false") is SettingsRegistry.Outcome.Changed)
        assertFalse(prefs.liquidGlassEnabled)

        assertTrue(registry.change("ai_engine", "groq") is SettingsRegistry.Outcome.Changed)
        assertEquals("groq", registry.find("ai_engine")!!.read())

        assertTrue(registry.change("auto_approve_all", "true") is SettingsRegistry.Outcome.Changed)
        assertEquals("true", registry.find("auto_approve_all")!!.read())

        assertTrue(registry.change("ota_auto_check", "false") is SettingsRegistry.Outcome.Changed)
        assertEquals("false", registry.find("ota_auto_check")!!.read())
    }

    @Test
    fun presentationToolDefaultsNoEditorPopupAndVoiceHasMergedDeclarations() {
        val pTools = PresentationTools(ctx)
        val createTool = pTools.all().first { it.spec.name == "create_presentation" }
        val openParam = createTool.spec.params.first { it.name == "open_studio" }
        assertTrue(openParam.description.contains("default false"))

        GeminiLiveWebSocket.extraDeclarations = {
            JSONArray().apply {
                put(JSONObject().put("name", "generate_image").put("description", "Generate AI image"))
                put(JSONObject().put("name", "app_settings_change").put("description", "Change setting"))
            }
        }
        val socket = GeminiLiveWebSocket("key", "model", "Puck", "sys", object : GeminiLiveWebSocket.Listener {
            override fun onConnectionStateChanged(status: String) {}
            override fun onAudioDataReceived(pcmData: ByteArray) {}
            override fun onAssistantTextReceived(textChunk: String) {}
            override fun onUserTextReceived(textChunk: String) {}
            override fun onInterrupted() {}
            override fun onTurnCompleted() {}
            override fun onError(message: String, isFatal: Boolean, errorCode: String?) {}
            override fun onToolCall(callId: String, name: String, args: JSONObject) {}
        })
        val all = socket.allToolDeclarations()
        val names = (0 until all.length()).map { all.getJSONObject(it).optString("name") }.toSet()
        assertTrue("select_time_budget" in names)
        assertTrue("send_to_chatbox" in names)
        assertTrue("generate_image" in names)
        assertTrue("app_settings_change" in names)
        assertNotNull(ToolSchemas)
        assertNotNull(AuditLog(null, SecretRedactor()))
        assertNotNull(ToolSpec("x", "d", emptyList(), Risk.READ, "test"))
    }

    @Test
    fun notificationHubHandlesProgressOutcomeCallSummaryAndAlertsSafely() {
        JarvisNotificationHub.onAppForegroundChanged(ctx, false)
        JarvisNotificationHub.onChatVisibleChanged(ctx, false)
        JarvisNotificationHub.onEngineProgress(
            ctx,
            LiveWorkProgress(
                isWorking = true,
                percent = 45,
                actionText = "write_file",
                target = "index.html",
                taskTitle = "Portfolio Site",
                startedAtMs = System.currentTimeMillis() - 90_000L,
                explicitBackground = true
            )
        )
        JarvisNotificationHub.onEngineProgress(
            ctx,
            LiveWorkProgress(
                isWorking = false,
                percent = 100,
                actionText = "Done",
                target = "index.html",
                taskTitle = "Portfolio Site",
                startedAtMs = System.currentTimeMillis() - 95_000L,
                producedDeliverable = true,
                explicitBackground = true,
                explicitlyRequestedCall = false
            )
        )
        JarvisNotificationHub.postIncomingCallSummary(ctx, "evt-test", "Jarvis call", "Completed portfolio build")
        JarvisNotificationHub.postIntelligentAlert(ctx, title = "Update Ready", subtitle = "v2.5 verified", kind = JarvisNotifKind.UPDATE_READY)
        assertFalse(JarvisNotificationHub.isAppInForeground())
        assertFalse(JarvisNotificationHub.isChatVisible())
    }
}
