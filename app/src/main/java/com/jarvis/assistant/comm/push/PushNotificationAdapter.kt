package com.jarvis.assistant.comm.push

import android.content.Context
import com.jarvis.assistant.comm.client.JcieApiClient
import com.jarvis.assistant.owner.DeviceTelemetry

/**
 * Optional FCM push adapter contract.
 * This repository does not currently include `google-services.json` or the Firebase Messaging
 * Gradle plugin; keeping this contract decoupled ensures Gradle builds stay intact until FCM
 * is explicitly configured by the owner.
 */
interface PushNotificationProvider {
    val providerName: String
    val isAvailable: Boolean
    suspend fun fetchCurrentToken(context: Context): String?
}

object NoOpPushProvider : PushNotificationProvider {
    override val providerName: String = "unconfigured_fcm"
    override val isAvailable: Boolean = false
    override suspend fun fetchCurrentToken(context: Context): String? = null
}

object PushTokenRegistrar {
    @Volatile
    private var provider: PushNotificationProvider = NoOpPushProvider

    fun installProvider(custom: PushNotificationProvider) {
        provider = custom
    }

    fun isPushConfigured(): Boolean = provider.isAvailable

    suspend fun syncToken(context: Context): JcieApiClient.Result<Boolean>? {
        val token = provider.fetchCurrentToken(context) ?: return null
        val installId = DeviceTelemetry.getOrCreateInstallId(context)
        return JcieApiClient.updateFcmToken(installId, token)
    }
}
