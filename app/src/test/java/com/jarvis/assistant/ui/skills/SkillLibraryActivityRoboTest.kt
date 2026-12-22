package com.jarvis.assistant.ui.skills

import android.app.Application
import android.view.ViewGroup
import android.widget.TextView
import com.jarvis.assistant.skills.library.SkillLibraryStore
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SkillLibraryActivityRoboTest {

    @After
    fun tearDown() {
        val app = RuntimeEnvironment.getApplication()
        val store = SkillLibraryStore.get(app)
        store.listAllIncludingDeleted().forEach {
            store.deleteSkill(it.id)
            store.purgeDeletedTombstone(it.id)
        }
        File(app.filesDir, "skill_library").deleteRecursively()
    }

    @Test
    fun `SkillLibraryActivity launches renders stored skills and reports honest storage`() {
        val app = RuntimeEnvironment.getApplication()
        val store = SkillLibraryStore.get(app)
        val created = store.createOrUpdateSkill(
            name = "Reels Polish",
            description = "Marco Neon Glow checklist",
            instructionFileName = "reels.md",
            rawInstructions = "Keep 72px safe margins."
        )
        store.attachReferenceFromStream(
            created.skill.id,
            "palette.txt",
            "text/plain",
            ByteArrayInputStream("Gold and Cyan".toByteArray())
        )

        val controller = Robolectric.buildActivity(SkillLibraryActivity::class.java).setup()
        try {
            val activity = controller.get()
            val texts = ArrayList<String>()
            collectTextViews(activity.window.decorView, texts)

            assertTrue(texts.any { it.contains("Skill Library") })
            assertTrue(texts.any { it.contains("Reels Polish") })
            assertTrue(texts.any { it.contains("Storage used:") && it.contains("1 skills") && it.contains("1 references") })
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun collectTextViews(view: android.view.View, out: MutableList<String>) {
        if (view is TextView) {
            out += view.text?.toString().orEmpty()
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                collectTextViews(view.getChildAt(i), out)
            }
        }
    }
}
