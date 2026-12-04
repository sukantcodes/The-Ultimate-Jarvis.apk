package com.jarvis.assistant.creation.skills

import android.content.Context
import java.io.File

/**
 * Shared singleton accessor for JARVIS's Native Universal Skills Engine stored strictly inside
 * application-private storage (`context.filesDir/universal_skills`) — requiring zero root access and
 * zero extra storage permissions.
 */
object UniversalSkillRuntime {
    @Volatile
    private var instance: UniversalSkillEngine? = null

    fun get(context: Context): UniversalSkillEngine {
        return instance ?: synchronized(this) {
            instance ?: create(context.applicationContext).also { instance = it }
        }
    }

    private fun create(appContext: Context): UniversalSkillEngine {
        val root = File(appContext.filesDir, "universal_skills")
        val assetSource = AndroidBundledSkillAssetSource(appContext)
        return UniversalSkillEngine(
            storageRoot = root,
            assetSource = assetSource,
            fetcher = HttpResumableSkillFetcher()
        )
    }

    internal fun resetForTest(engine: UniversalSkillEngine? = null) {
        synchronized(this) {
            instance = engine
        }
    }
}
