package com.jarvis.assistant.comm.voip

import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Pure-Kotlin ICE (STUN/TURN) configuration and privacy-preserving signaling topic helpers.
 * No third-party credentials are hardcoded; public Google/Cloudflare STUN works out of the box
 * and optional user-configured TURN credentials are stored encrypted on-device.
 */
object VoipIceConfig {
    val DEFAULT_STUN_URLS: List<String> = listOf(
        "stun:stun.l.google.com:19302",
        "stun:stun1.l.google.com:19302",
        "stun:stun.cloudflare.com:3478"
    )

    private val ROOM_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private val rng = SecureRandom()

    data class IceServerSpec(
        val urls: List<String>,
        val username: String = "",
        val credential: String = ""
    ) {
        val isTurn: Boolean get() = urls.any { it.startsWith("turn:", true) || it.startsWith("turns:", true) }
    }

    /** Generates an unambiguous 8-character room code (no 0/O/1/I). */
    fun generateRoomCode(): String {
        val sb = StringBuilder(8)
        repeat(8) { idx ->
            if (idx == 4) sb.append('-')
            sb.append(ROOM_ALPHABET[rng.nextInt(ROOM_ALPHABET.length)])
        }
        return sb.toString()
    }

    fun normalizeRoomCode(raw: String): String =
        raw.trim().uppercase().replace(Regex("[^A-Z0-9-]"), "")

    fun isValidRoomCode(raw: String): Boolean =
        normalizeRoomCode(raw).replace("-", "").length >= 6

    /** Hashes the room code with SHA-256 so raw room codes never appear in Realtime channel names. */
    fun roomChannelTopic(roomCode: String): String {
        val normalized = normalizeRoomCode(roomCode).replace("-", "")
        val digest = MessageDigest.getInstance("SHA-256").digest("jarvis-voip-v1:$normalized".toByteArray(Charsets.UTF_8))
        val hex = digest.take(12).joinToString("") { "%02x".format(it) }
        return "realtime:voip_$hex"
    }

    fun buildIceServerSpecs(
        turnUrl: String?,
        turnUsername: String?,
        turnCredential: String?
    ): List<IceServerSpec> {
        val list = mutableListOf<IceServerSpec>()
        DEFAULT_STUN_URLS.forEach { stun ->
            list.add(IceServerSpec(urls = listOf(stun)))
        }
        val parsedUrls = turnUrl?.split(",")
            ?.map { it.trim() }
            ?.filter { isValidTurnUrl(it) }
            .orEmpty()
        if (parsedUrls.isNotEmpty()) {
            list.add(
                IceServerSpec(
                    urls = parsedUrls,
                    username = turnUsername?.trim().orEmpty(),
                    credential = turnCredential?.trim().orEmpty()
                )
            )
        }
        return list
    }

    fun isValidTurnUrl(url: String): Boolean {
        val lower = url.trim().lowercase()
        return (lower.startsWith("turn:") || lower.startsWith("turns:") || lower.startsWith("stun:")) &&
            lower.length > 6 && !lower.contains(" ")
    }

    fun isValidTurnUrlList(raw: String): Boolean {
        val parts = raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        return parts.isNotEmpty() && parts.all { isValidTurnUrl(it) }
    }

    /** Converts `https://proj.supabase.co` into the Supabase Realtime Phoenix WebSocket endpoint. */
    fun supabaseRealtimeWssUrl(supabaseUrl: String, publishableKey: String): String {
        val base = supabaseUrl.trim().trimEnd('/')
        val wssBase = when {
            base.startsWith("https://") -> "wss://" + base.removePrefix("https://")
            base.startsWith("http://") -> "ws://" + base.removePrefix("http://")
            else -> return ""
        }
        if (publishableKey.isBlank()) return ""
        return "$wssBase/realtime/v1/websocket?apikey=${java.net.URLEncoder.encode(publishableKey, "UTF-8")}&vsn=1.0.0"
    }
}
