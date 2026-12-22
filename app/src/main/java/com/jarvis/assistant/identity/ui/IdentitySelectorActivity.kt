package com.jarvis.assistant.identity.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.jarvis.assistant.identity.AIIdentityId

/**
 * Compatibility forwarding entry that routes legacy callers cleanly to the unified [ModesActivity]
 * hub (or straight into the requested identity's bespoke full-screen Mode Activity).
 */
class IdentitySelectorActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_IDENTITY_ID = "extra_identity_id"

        fun open(context: Context, id: AIIdentityId) {
            ModesActivity.openModeScreen(context, id)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val exact = AIIdentityId.findExact(intent?.getStringExtra(EXTRA_IDENTITY_ID))
        if (exact != null) {
            ModesActivity.openModeScreen(this, exact)
        } else {
            ModesActivity.open(this)
        }
        finish()
    }
}
