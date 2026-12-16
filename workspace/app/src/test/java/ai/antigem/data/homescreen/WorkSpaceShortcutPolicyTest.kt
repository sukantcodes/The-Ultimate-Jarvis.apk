package ai.antigem.data.homescreen

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class WorkSpaceShortcutPolicyTest {

    private class InMemoryPrefs : SharedPreferences {
        val data = linkedMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = LinkedHashMap(data)
        override fun getString(key: String?, defValue: String?): String? = data[key] as? String ?: defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? {
            @Suppress("UNCHECKED_CAST")
            return (data[key] as? Set<String>)?.toMutableSet() ?: defValues
        }
        override fun getInt(key: String?, defValue: Int): Int = data[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = data[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = data[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = linkedMapOf<String, Any?>()
            private var clearAll = false

            override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { if (key != null) pending[key] = values?.toSet() }
            override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
            override fun remove(key: String?) = apply { if (key != null) pending[key] = null }
            override fun clear() = apply { clearAll = true }

            override fun commit(): Boolean {
                apply()
                return true
            }

            override fun apply() {
                if (clearAll) data.clear()
                pending.forEach { (k, v) ->
                    if (v == null) data.remove(k) else data[k] = v
                }
            }
        }
    }

    @Test
    fun firstLaunchShowsOnceAndPersistsDeclineWithoutMarkingConfirmed() {
        val prefs = InMemoryPrefs()

        assertTrue(WorkSpaceShortcutPromptPolicy.shouldShowFirstLaunchPrompt(prefs, isAlreadyPinned = false))

        WorkSpaceShortcutPromptPolicy.markPromptDeclined(prefs)

        assertTrue(WorkSpaceShortcutPromptPolicy.isPromptHandled(prefs))
        assertTrue(WorkSpaceShortcutPromptPolicy.wasPromptDeclined(prefs))
        assertFalse(WorkSpaceShortcutPromptPolicy.isShortcutConfirmed(prefs))
        assertFalse(WorkSpaceShortcutPromptPolicy.shouldShowFirstLaunchPrompt(prefs, isAlreadyPinned = false))
    }

    @Test
    fun unsupportedLauncherOrAwaitingConfirmationNeverMarksShortcutCreated() {
        val awaitingPrefs = InMemoryPrefs()
        WorkSpaceShortcutPromptPolicy.markPromptAwaitingConfirmation(awaitingPrefs)
        assertTrue(WorkSpaceShortcutPromptPolicy.isPromptHandled(awaitingPrefs))
        assertFalse(WorkSpaceShortcutPromptPolicy.isShortcutConfirmed(awaitingPrefs))
        assertFalse(awaitingPrefs.getBoolean(WorkSpaceShortcutPromptPolicy.KEY_PROMPT_ACCEPTED, false))
        assertFalse(WorkSpaceShortcutPromptPolicy.shouldShowFirstLaunchPrompt(awaitingPrefs, isAlreadyPinned = false))

        val unsupportedPrefs = InMemoryPrefs()
        WorkSpaceShortcutPromptPolicy.markPromptUnsupportedOrFailed(unsupportedPrefs)
        assertTrue(WorkSpaceShortcutPromptPolicy.isPromptHandled(unsupportedPrefs))
        assertFalse(WorkSpaceShortcutPromptPolicy.wasPromptDeclined(unsupportedPrefs))
        assertFalse(WorkSpaceShortcutPromptPolicy.isShortcutConfirmed(unsupportedPrefs))
        assertFalse(unsupportedPrefs.getBoolean(WorkSpaceShortcutPromptPolicy.KEY_PROMPT_ACCEPTED, false))

        // Only system confirmation sets confirmed=true
        WorkSpaceShortcutPromptPolicy.markShortcutConfirmed(awaitingPrefs)
        assertTrue(WorkSpaceShortcutPromptPolicy.isShortcutConfirmed(awaitingPrefs))
        assertTrue(awaitingPrefs.getBoolean(WorkSpaceShortcutPromptPolicy.KEY_PROMPT_ACCEPTED, false))
        assertFalse(WorkSpaceShortcutPromptPolicy.wasPromptDeclined(awaitingPrefs))
    }

    @Test
    fun alreadyPinnedShortcutSuppressesFirstLaunchPrompt() {
        val prefs = InMemoryPrefs()
        assertFalse(WorkSpaceShortcutPromptPolicy.shouldShowFirstLaunchPrompt(prefs, isAlreadyPinned = true))
        assertTrue(WorkSpaceShortcutPromptPolicy.isShortcutConfirmed(prefs))
        assertTrue(WorkSpaceShortcutPromptPolicy.isPromptHandled(prefs))
    }

    @Test
    fun workspaceManifestOmitsOrdinaryLauncherAndKeepsMainDefaultEntryPoint() {
        val manifest = listOf(
            File("src/main/AndroidManifest.xml"),
            File("workspace/app/src/main/AndroidManifest.xml")
        ).firstOrNull { it.isFile }
            ?: error("Could not locate workspace AndroidManifest.xml from ${System.getProperty("user.dir")}")

        val androidNs = "http://schemas.android.com/apk/res/android"
        val doc = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
        }.newDocumentBuilder().parse(manifest)

        fun hasAction(component: Element, actionName: String): Boolean {
            val actions = component.getElementsByTagName("action")
            for (i in 0 until actions.length) {
                val el = actions.item(i) as? Element ?: continue
                if (el.getAttributeNS(androidNs, "name") == actionName) return true
            }
            return false
        }

        fun hasCategory(component: Element, categoryName: String): Boolean {
            val cats = component.getElementsByTagName("category")
            for (i in 0 until cats.length) {
                val el = cats.item(i) as? Element ?: continue
                if (el.getAttributeNS(androidNs, "name") == categoryName) return true
            }
            return false
        }

        val activities = doc.getElementsByTagName("activity")
        var mainActivity: Element? = null
        for (i in 0 until activities.length) {
            val act = activities.item(i) as? Element ?: continue
            val name = act.getAttributeNS(androidNs, "name")
            if (name == ".MainActivity" || name == "ai.antigem.MainActivity") {
                mainActivity = act
            }
            assertFalse(
                "No enabled activity may declare android.intent.category.LAUNCHER ($name)",
                hasCategory(act, "android.intent.category.LAUNCHER") &&
                    act.getAttributeNS(androidNs, "enabled") != "false"
            )
        }
        assertNotNull("Expected .MainActivity in WorkSpace AndroidManifest.xml", mainActivity)
        assertEquals("true", mainActivity!!.getAttributeNS(androidNs, "exported"))
        assertTrue(
            "WorkSpace MainActivity must declare ACTION_MAIN",
            hasAction(mainActivity, "android.intent.action.MAIN")
        )
        assertTrue(
            "WorkSpace MainActivity must declare CATEGORY_DEFAULT",
            hasCategory(mainActivity, "android.intent.category.DEFAULT")
        )
        assertFalse(
            "WorkSpace MainActivity must NOT declare CATEGORY_LAUNCHER",
            hasCategory(mainActivity, "android.intent.category.LAUNCHER")
        )

        val aliases = doc.getElementsByTagName("activity-alias")
        for (i in 0 until aliases.length) {
            val alias = aliases.item(i) as? Element ?: continue
            if (hasCategory(alias, "android.intent.category.LAUNCHER")) {
                assertEquals(
                    "Optional launcher alias must default to enabled=false (${alias.getAttributeNS(androidNs, "name")})",
                    "false",
                    alias.getAttributeNS(androidNs, "enabled")
                )
            }
        }

        assertEquals("JARVIS WorkSpace", WorkSpaceLauncherShortcutManager.SHORTCUT_LABEL)
        assertEquals("ai.antigem.MainActivity", WorkSpaceShortcutPromptPolicy.WORKSPACE_ENTRY_CLASS)
    }
}
