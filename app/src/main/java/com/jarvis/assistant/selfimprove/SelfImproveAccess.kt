package com.jarvis.assistant.selfimprove

import com.jarvis.assistant.auth.AuthManager
import com.jarvis.assistant.tools.ToolSpec

/**
 * The one place that decides who may see the self-improvement feature: the owner account, and nobody else.
 *
 * This is only the first lock, used to hide the feature. The real lock is on the server (the `self-improve` Edge
 * Function re-checks the confirmed email on every request), so tampering with the app can not grant access.
 * Guests and every other account get no tools, no prompt text, no settings row and no mention at all.
 */
object SelfImproveAccess {
    const val OWNER_EMAIL = "sukantxplodeprime@gmail.com"

    /** Tool group name. Tools in this group exist only for the owner. */
    const val GROUP = "self_improve"

    /** Same comparison the server makes: trimmed, case-insensitive, exact (no aliases, no plus-addressing). */
    fun isOwnerEmail(email: String?): Boolean = email != null && email.trim().equals(OWNER_EMAIL, ignoreCase = true)

    fun isOwner(): Boolean = isOwnerEmail(AuthManager.email)

    /** Registry filter: every tool is visible except self-improvement tools, which are visible to the owner only. */
    fun canSee(spec: ToolSpec): Boolean = canSee(spec, isOwner())

    /** The rule itself, free of any app state so it can be tested directly. */
    fun canSee(spec: ToolSpec, owner: Boolean): Boolean = spec.group != GROUP || owner
}
