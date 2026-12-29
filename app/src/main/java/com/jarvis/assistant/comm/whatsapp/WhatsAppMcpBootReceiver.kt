package com.jarvis.assistant.comm.whatsapp

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Restores the Termux WhatsApp MCP keep-alive watchdog after device reboot or app update,
 * strictly when the user previously enabled WhatsApp MCP.
 */
class WhatsAppMcpBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        if (!TermuxWhatsAppRuntimeManager.isEnabledByUser(context)) return
        WhatsAppMcpKeepAliveService.start(context)
    }
}
