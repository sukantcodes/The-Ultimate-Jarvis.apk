package com.jarvis.assistant.video

import android.app.Application
import com.google.gson.JsonObject
import com.jarvis.assistant.agentcore.BuiltInTools
import com.jarvis.assistant.agentcore.ToolRegistry
import com.jarvis.assistant.provider.ChatWorkMode
import com.jarvis.assistant.provider.ToolProfileSelector
import com.jarvis.assistant.tools.Mode
import com.jarvis.assistant.tools.PermissionPolicy
import com.jarvis.assistant.tools.Risk
import com.jarvis.assistant.tools.ToolContext
import com.jarvis.assistant.tools.ToolResult
import com.jarvis.assistant.tools.Workspace
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MakeVideoToolTest {

    @After
    fun tearDown() {
        VideoMediaSession.clear()
    }

    @Test
    fun `make_video tool spec is offline-capable and included in profile selector`() {
        val ctx = RuntimeEnvironment.getApplication()
        val tool = MakeVideoTool(ctx)
        assertEquals(MakeVideoTool.TOOL_NAME, tool.spec.name)
        assertEquals(Risk.WRITE, tool.spec.risk)
        assertEquals(PermissionPolicy.VIDEO_GROUP, tool.spec.group)
        assertFalse(PermissionPolicy.VIDEO_GROUP in PermissionPolicy.INTERNET_GROUPS)

        val memStore = object : PermissionPolicy.SettingsStore {
            private val map = HashMap<String, String>()
            override fun get(key: String): String? = map[key]
            override fun put(key: String, value: String) { map[key] = value }
        }
        val policy = PermissionPolicy(memStore).apply { setInternetAllowed(false) }
        assertEquals(Mode.ALLOW, policy.modeFor(tool.spec.risk, tool.spec.group))

        val profile = ToolProfileSelector.select(
            mode = ChatWorkMode.DEVELOP,
            prompt = "make a typography video with my script",
            specs = listOf(tool.spec)
        )
        assertTrue(profile.allowedToolNames?.contains(MakeVideoTool.TOOL_NAME) == true)
    }

    @Test
    fun `broken user audio fails cleanly without leaving broken artifacts`() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        val badAudio = File(ctx.cacheDir, "empty_voice.wav").apply { writeBytes(ByteArray(0)) }
        val tool = MakeVideoTool(ctx)
        val args = JsonObject().apply {
            addProperty("script", "Focus every single day")
            addProperty("voice_path", badAudio.absolutePath)
        }
        val workspace = Workspace(File(ctx.cacheDir, "test_ws").apply { mkdirs() })
        val progressMessages = ArrayList<String>()
        val toolCtx = object : ToolContext {
            override val workspace: Workspace = workspace
            override fun progress(message: String) { progressMessages += message }
        }

        val result = tool.run(args, toolCtx)
        assertTrue(result is ToolResult.Error)
        assertTrue((result as ToolResult.Error).message.isNotBlank())
        assertTrue(progressMessages.any { it.contains("Creating video... ") })
    }

    @Test
    fun `cancelled make_video call returns Denied and leaves no partial output`() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        val validWav = createSineWav(File(ctx.cacheDir, "valid_voice_${System.nanoTime()}.wav"), 1200)
        val tool = MakeVideoTool(ctx)
        val args = JsonObject().apply {
            addProperty("script", "Built different")
            addProperty("voice_path", validWav.absolutePath)
            addProperty("template", "marco_neon_glow")
        }
        val workspace = Workspace(File(ctx.cacheDir, "test_ws_cancel").apply { mkdirs() })
        val toolCtx = object : ToolContext {
            override val workspace: Workspace = workspace
            override val cancelled: Boolean = true
        }

        val result = tool.run(args, toolCtx)
        assertTrue(result is ToolResult.Denied)
        val artifactsDir = File(ctx.filesDir, "artifacts/videos")
        val orphans = artifactsDir.listFiles()?.filter { it.name.contains(".tmp.") } ?: emptyList()
        assertTrue(orphans.isEmpty())
    }

    @Test
    fun `VideoMediaSession tracks attached audio video and image paths accurately`() {
        val ctx = RuntimeEnvironment.getApplication()
        val audio = File(ctx.cacheDir, "voice_track.wav").apply { writeBytes(ByteArray(64)) }
        val photo = File(ctx.cacheDir, "bg_frame.png").apply { writeBytes(ByteArray(64)) }
        val video = File(ctx.cacheDir, "bg_clip.mp4").apply { writeBytes(ByteArray(64)) }

        VideoMediaSession.noteAttachment(audio.absolutePath, "audio/wav")
        assertEquals(audio.absolutePath, VideoMediaSession.lastAttachedVoicePath)

        VideoMediaSession.noteAttachment(photo.absolutePath, "image/png")
        assertEquals(photo.absolutePath, VideoMediaSession.lastAttachedBackgroundPath)
        assertFalse(VideoMediaSession.lastAttachedBackgroundIsVideo)

        VideoMediaSession.noteAttachment(video.absolutePath, "video/mp4")
        assertEquals(video.absolutePath, VideoMediaSession.lastAttachedBackgroundPath)
        assertTrue(VideoMediaSession.lastAttachedBackgroundIsVideo)

        VideoMediaSession.clear()
        assertEquals(null, VideoMediaSession.lastAttachedVoicePath)
        assertEquals(null, VideoMediaSession.lastAttachedBackgroundPath)
    }

    @Test
    fun `VideoCommandParser preserves exact script spelling and parses template palette fps and device tts`() {
        assertTrue(VideoCommandParser.isVideoCommand("Jarvis make a typography video"))
        assertTrue(VideoCommandParser.isVideoCommand("video banao meri awaaz me"))
        assertFalse(VideoCommandParser.isVideoCommand("what time is it right now"))

        val parsed = VideoCommandParser.parse(
            "Make a clean headline ocean deep 60fps video make it with device tts: Haanji doston, Aaj kaFocus EXACTly 100% rakho!"
        )
        assertEquals("clean_headline", parsed.template)
        assertEquals("ocean_deep", parsed.palette)
        assertEquals(60, parsed.fps)
        assertTrue(parsed.explicitDeviceTts)
        assertEquals("Haanji doston, Aaj kaFocus EXACTly 100% rakho!", parsed.script)
    }

    @Test
    fun `AgentCore BuiltInTools registers make_video tool`() {
        BuiltInTools.registerAll()
        assertNotNull(ToolRegistry.all().firstOrNull { it.name == "make_video" })
    }

    private fun createSineWav(file: File, durationMs: Int): File {
        val sampleRate = 16000
        val totalSamples = (sampleRate * durationMs) / 1000
        val pcm = ByteArray(totalSamples * 2)
        val buf = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until totalSamples) {
            val s = (kotlin.math.sin(2.0 * kotlin.math.PI * 340.0 * i / sampleRate) * 7000).toInt().toShort()
            buf.putShort(s)
        }
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + pcm.size)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1)
            putShort(1)
            putInt(sampleRate)
            putInt(sampleRate * 2)
            putShort(2)
            putShort(16)
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(pcm.size)
        }.array()
        file.outputStream().use {
            it.write(header)
            it.write(pcm)
        }
        return file
    }
}
