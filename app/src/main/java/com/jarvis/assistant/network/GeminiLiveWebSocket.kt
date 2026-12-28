package com.jarvis.assistant.network

import android.util.Base64
import android.util.Log
import com.jarvis.assistant.data.model.*
import kotlinx.coroutines.*
import okhttp3.*
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

open class GeminiLiveWebSocket(
    private val apiKey: String,
    private val model: String,
    private val voiceName: String,
    private val systemPrompt: String,
    private val listener: Listener,
    /**
     * A user-configured Gemini-Live-compatible endpoint. When set, the connection goes to that endpoint with its
     * own credentials and model id, and nothing falls back to Google's defaults.
     */
    private val custom: com.jarvis.assistant.provider.ResolvedProvider? = null,
    /** Per-session temperature override (eliminates cross-identity race from the global companion var). */
    private val sessionTemperature: Double? = null,
    /** Per-session interruption mode override (eliminates cross-session race from the global companion var). */
    private val sessionNoInterruption: Boolean? = null,
    /** Optional short-lived ephemeral token minted by gemini-live-token Edge Function (preferred over raw key). */
    private val ephemeralToken: String? = null,
    private val ephemeralWsUrl: String? = null,
    private val ephemeralAuthScheme: String = "Token"
) {
    interface Listener {
        fun onConnectionStateChanged(status: String)
        fun onAudioDataReceived(pcmData: ByteArray)
        fun onAssistantTextReceived(textChunk: String)
        fun onUserTextReceived(textChunk: String)
        fun onInterrupted()
        fun onTurnCompleted()
        fun onError(message: String, isFatal: Boolean = false, errorCode: String? = null)
        fun onToolCall(callId: String, name: String, args: JSONObject)
    }

    companion object {
        /**
         * Extra function declarations added to the Live setup. Set only for ChatBox sessions, so the workspace tools
         * (files, documents, web, GitHub, terminal, preview) reach Gemini through the same permission-checked layer
         * the Custom API uses. Plain voice sessions leave this null and are unchanged.
         */
        @Volatile var extraDeclarations: (() -> JSONArray?)? = null

        /** A livelier voice for Kyraa's emotions; null keeps the normal setting. Set by the service before each session. */
        @Volatile var temperatureOverride: Double? = null
        /** When true the server never cuts the assistant off because it heard sound on the microphone (used by turn-based games). */
        @Volatile var noInterruption: Boolean = false

        private const val TAG = "GeminiLiveWebSocket"
        // Shared OkHttpClient across all sessions — reuses connection pool, DNS cache, and TLS sessions
        private val sharedClient = OkHttpClient.Builder()
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .connectTimeout(5, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .pingInterval(60, TimeUnit.SECONDS)
            .build()
    }

    private val client = sharedClient

    private var activeModel: String = if (custom != null) com.jarvis.assistant.provider.ProviderUrl.geminiModelName(custom.modelId) else when (model) {
        GeminiConstants.MODEL_3_8_LIVE -> GeminiConstants.MODEL_3_8_LIVE
        GeminiConstants.MODEL_3_1_FLASH_AGENT -> GeminiConstants.MODEL_3_1_FLASH
        else -> if (model.isNotBlank() && !model.contains("2.5")) model else GeminiConstants.DEFAULT_MODEL
    }

    private var webSocket: WebSocket? = null
    private val isConnected = AtomicBoolean(false)
    private val isSetupComplete = AtomicBoolean(false)
    private val isManuallyStopped = AtomicBoolean(false)
    private var coroutineScope: CoroutineScope? = null

    private var sessionRenewalJob: Job? = null
    private var reconnectJob: Job? = null
    @Volatile private var reconnectAttempt: Int = 0
    var promptProvider: (() -> String)? = null

    /**
     * Set before [connect] for a "performer": a session that only plays a character (no phone tools, no assistant
     * rules, no memory) and speaks whatever it is cued with, in the voice it was created with. Used for the clash.
     */
    @Volatile var performerMode = false

    open fun isSessionReady(): Boolean = isConnected.get() && isSetupComplete.get()

    open fun connect(scope: CoroutineScope) {
        coroutineScope = scope
        isManuallyStopped.set(false)
        reconnectAttempt = 0
        initiateConnection()
    }

    private val providerName: String get() = custom?.name ?: "Google"

    private fun initiateConnection() {
        val usingEphemeral = !ephemeralToken.isNullOrBlank()
        if (custom != null) {
            val needsKey = custom.auth.method != com.jarvis.assistant.provider.AuthMethod.NONE
            if (needsKey && (custom.auth.secret == null || custom.auth.secret.isBlank)) {
                listener.onError("No API key is saved for ${custom.name}. Add it in API Key & Model Settings.", isFatal = true, errorCode = "API_KEY_MISSING")
                listener.onConnectionStateChanged("OFFLINE")
                return
            }
        } else if (!usingEphemeral && apiKey.isBlank()) {
            Log.e(TAG, "Gemini API Key is empty. Aborting connection.")
            listener.onError("Gemini API Key is missing. Please configure it in Settings.", isFatal = true, errorCode = "API_KEY_MISSING")
            listener.onConnectionStateChanged("OFFLINE")
            return
        }

        listener.onConnectionStateChanged("CONNECTING...")

        try {
            val request = when {
                custom != null -> buildCustomRequest(custom)
                usingEphemeral -> Request.Builder()
                    .url(ephemeralWsUrl?.takeIf { it.startsWith("wss://") } ?: GeminiConstants.WS_BASE_URL)
                    .header("Authorization", "${ephemeralAuthScheme.ifBlank { "Token" }} ${ephemeralToken!!.trim()}")
                    .build()
                else -> Request.Builder()
                    .url(GeminiConstants.WS_BASE_URL)
                    .header("x-goog-api-key", apiKey)
                    .build()
            }

            webSocket = client.newWebSocket(request, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    Log.d(TAG, "WebSocket connected to Gemini Live (ephemeral=$usingEphemeral). Sending BidiSetup...")
                    reconnectAttempt = 0
                    isConnected.set(true)
                    isSetupComplete.set(false)
                    listener.onConnectionStateChanged("CONFIGURING...")
                    // Send setup message FIRST before enabling audio streaming
                    sendSetupMessage(webSocket)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    handleIncomingMessage(text)
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    handleIncomingMessage(bytes.utf8())
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    Log.d(TAG, "WebSocket closing: $code / $reason")
                    webSocket.close(1000, null)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    Log.d(TAG, "WebSocket closed: $code / $reason")
                    isConnected.set(false)
                    isSetupComplete.set(false)
                    stopTimers()

                    val isApiKeyError = reason.contains("API_KEY_INVALID", ignoreCase = true) ||
                                       reason.contains("API key not valid", ignoreCase = true) ||
                                       reason.contains("API key", ignoreCase = true) ||
                                       reason.contains("key invalid", ignoreCase = true)
                    if (isApiKeyError) {
                        Log.e(TAG, "$providerName rejected session due to invalid API key (code=$code)")
                        listener.onError("Invalid API Key: $providerName rejected the key. Please verify the key for $providerName in Settings.", isFatal = true, errorCode = "API_KEY_INVALID")
                        listener.onConnectionStateChanged("ERROR • INVALID KEY")
                        return
                    }

                    val isQuotaError = reason.contains("RESOURCE_EXHAUSTED", ignoreCase = true) ||
                                       reason.contains("quota", ignoreCase = true)
                    if (isQuotaError) {
                        Log.w(TAG, "Gemini rate-limited or connection collision (code=$code, reason=$reason). Retrying in cooldown...")
                        listener.onConnectionStateChanged("COOLDOWN • RETRYING")
                        scheduleReconnect()
                        return
                    }

                    if (code == 1008) {
                        val isModelError = reason.contains("BidiGenerateContent", ignoreCase = true) ||
                                           reason.contains("not found", ignoreCase = true) ||
                                           reason.contains("not supported", ignoreCase = true)
                        if (isModelError) {
                            if (custom == null && activeModel != GeminiConstants.MODEL_3_8_LIVE) {
                                Log.w(TAG, "Model $activeModel rejected by Gemini ($reason). Auto-falling back to ${GeminiConstants.MODEL_3_8_LIVE}")
                                activeModel = GeminiConstants.MODEL_3_8_LIVE
                                listener.onConnectionStateChanged("RECONNECTING...")
                                scheduleReconnect()
                                return
                            }
                        }
                        listener.onError(
                            if (custom != null) "${custom.name} rejected model ${custom.modelId} for real-time voice. JARVIS did not switch to another model. ($reason)"
                            else "Gemini setup was rejected: $reason",
                            isFatal = true, errorCode = "SETUP_REJECTED"
                        )
                        listener.onConnectionStateChanged("OFFLINE")
                    } else if (!isManuallyStopped.get()) {
                        listener.onConnectionStateChanged("RECONNECTING...")
                        scheduleReconnect()
                    } else {
                        listener.onConnectionStateChanged("OFFLINE")
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    val code = response?.code ?: 0
                    val responseBody = try { response?.body?.string() } catch (_: Exception) { null }
                    val errorMsg = t.message ?: "WebSocket connection failure"
                    if (custom == null) Log.e(TAG, "WebSocket failure: code=$code, errorMsg=$errorMsg (ephemeral=$usingEphemeral)")
                    else Log.e(TAG, "WebSocket failure for custom provider: code=$code")
                    isConnected.set(false)
                    isSetupComplete.set(false)
                    stopTimers()

                    val isApiKeyError = code == 400 || code == 401 || code == 403 ||
                            errorMsg.contains("400") || errorMsg.contains("403") || errorMsg.contains("401") ||
                            errorMsg.contains("API_KEY_INVALID", ignoreCase = true) ||
                            errorMsg.contains("API key not valid", ignoreCase = true) ||
                            (responseBody?.contains("API_KEY_INVALID", ignoreCase = true) == true) ||
                            (responseBody?.contains("API key not valid", ignoreCase = true) == true)

                    val isQuotaError = code == 429 ||
                            errorMsg.contains("429") ||
                            errorMsg.contains("RESOURCE_EXHAUSTED", ignoreCase = true) ||
                            errorMsg.contains("quota", ignoreCase = true) ||
                            (responseBody?.contains("RESOURCE_EXHAUSTED", ignoreCase = true) == true)

                    if (isApiKeyError) {
                        if (usingEphemeral) {
                            Log.w(TAG, "Ephemeral Live token rejected or expired (HTTP $code)")
                            listener.onError("Live voice session token expired. Reconnecting requires a fresh token.", isFatal = true, errorCode = "EPHEMERAL_TOKEN_EXPIRED")
                            listener.onConnectionStateChanged("ERROR • TOKEN EXPIRED")
                        } else {
                            Log.e(TAG, "Fatal failure: Invalid API Key (HTTP $code)")
                            listener.onError("Invalid API Key: $providerName rejected the key. Please verify the key for $providerName in Settings.", isFatal = true, errorCode = "API_KEY_INVALID")
                            listener.onConnectionStateChanged("ERROR • INVALID KEY")
                        }
                        return
                    }

                    if (isQuotaError) {
                        Log.w(TAG, "Quota / rate limit hit (HTTP $code: $errorMsg). Retrying in cooldown...")
                        listener.onConnectionStateChanged("COOLDOWN • RETRYING")
                        scheduleReconnect()
                        return
                    }

                    if (!isManuallyStopped.get()) {
                        listener.onError("Connection lost: $errorMsg. Retrying...", isFatal = false, errorCode = "CONNECTION_ERROR")
                        scheduleReconnect()
                    } else {
                        listener.onConnectionStateChanged("OFFLINE")
                    }
                }
            })
        } catch (e: Exception) {
            Log.e(TAG, "Error initiating WebSocket connection: ${e.message}", e)
            listener.onError("Connection failed: ${e.message}", isFatal = true, errorCode = "CONNECTION_FAILED")
            listener.onConnectionStateChanged("OFFLINE")
        }
    }

    /** Builds the WebSocket request for a custom endpoint. The key goes only where the configured auth method says. */
    private fun buildCustomRequest(p: com.jarvis.assistant.provider.ResolvedProvider): Request {
        val url = (com.jarvis.assistant.provider.ProviderUrl.geminiLiveUrl(p.baseUrl, p.realtimeUrl)
            as? com.jarvis.assistant.provider.ProviderUrl.Check.Ok)?.url
            ?: throw IllegalStateException("The real-time address for ${p.name} is not valid.")
        val spec = com.jarvis.assistant.provider.ProviderAuth.withExtraHeaders(
            com.jarvis.assistant.provider.ProviderAuth.apply(
                com.jarvis.assistant.provider.HttpRequestSpec("GET", url, emptyMap()), p.auth
            ), p.extraHeaders
        )
        val builder = Request.Builder().url(spec.url)
        spec.headers.forEach { (k, v) -> builder.header(k, v) }
        return builder.build()
    }

    private fun buildSetupJson(): JSONObject {
        val effectivePrompt = if (performerMode) systemPrompt else systemPrompt + com.jarvis.assistant.agent.AgentPrompt.VOICE_RULES + runCatching {
            com.jarvis.assistant.agent.AgentPrompt.projectMemory(java.io.File(com.jarvis.assistant.JarvisApp.instance.filesDir, "workspace"))
        }.getOrDefault("")
        val setup = JSONObject().apply {
            put("setup", JSONObject().apply {
                put("model", activeModel)
                put("systemInstruction", JSONObject().apply {
                    put("parts", JSONArray().put(JSONObject().put("text", effectivePrompt)))
                })
                put("generationConfig", JSONObject().apply {
                    put("responseModalities", JSONArray().put("AUDIO"))
                    put("speechConfig", JSONObject().apply {
                        put("voiceConfig", JSONObject().apply {
                            put("prebuiltVoiceConfig", JSONObject().apply {
                                put("voiceName", voiceName)
                            })
                        })
                    })
                    put("temperature", if (performerMode) 1.0 else (sessionTemperature ?: temperatureOverride ?: 0.6))
                    // Gemini 2.5 Flash native audio has thinking enabled by default (budget=2048).
                    if (activeModel.contains("2.5")) {
                        put("thinkingConfig", JSONObject().apply {
                            put("thinkingBudget", 0)
                        })
                    }
                })
                // Live transcription settings are top-level setup fields, not generationConfig fields.
                if (sessionNoInterruption ?: noInterruption) put("realtimeInputConfig", JSONObject().put("activityHandling", "NO_INTERRUPTION"))
                put("inputAudioTranscription", JSONObject())
                put("outputAudioTranscription", JSONObject())
                put("tools", JSONArray().put(JSONObject().apply {
                    put("functionDeclarations", JSONArray().apply {
                        // 1. open_app
                        put(JSONObject().apply {
                            put("name", "open_app")
                            put("description", "Opens an app installed on the user's phone, e.g. YouTube, WhatsApp, Camera, Settings. If multiple instances exist, app_number specifies 1 or 2.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("app_name", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "The name of the app to open (e.g. \"YouTube\", \"WhatsApp\", \"Instagram\").")
                                    })
                                    put("app_number", JSONObject().apply {
                                        put("type", "INTEGER")
                                        put("description", "Optional 1-based index (1 or 2) when opening a dual/cloned app instance.")
                                    })
                                })
                                put("required", JSONArray().put("app_name"))
                            })
                        })

                        // 2. open_website
                        put(JSONObject().apply {
                            put("name", "open_website")
                            put("description", "Opens one or more websites/URLs in Google Chrome in separate tabs. Use whenever the user asks to open a website, visit a URL, or open multiple websites/URLs in different tabs (e.g. \"open github.com and names21st.dev in different tabs\", \"open website google.com\", \"open vercel.com\").")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("urls", JSONObject().apply {
                                        put("type", "ARRAY")
                                        put("description", "Array of website URLs or domain names to open, each in its own tab (e.g. [\"github.com\", \"names21st.dev\"]).")
                                        put("items", JSONObject().apply { put("type", "STRING") })
                                    })
                                    put("query", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "Optional string containing the website URL(s) or query.")
                                    })
                                })
                            })
                        })

                        // 3. search_in_chrome
                        put(JSONObject().apply {
                            put("name", "search_in_chrome")
                            put("description", "Opens Google Chrome and searches for a topic/question, or opens a website URL in a tab (e.g. \"search xyz in Chrome\", \"google xyz\").")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("query", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "Query or topic to search in Google Chrome, or website URL.")
                                    })
                                })
                                put("required", JSONArray().put("query"))
                            })
                        })

                        // 4. search_and_play_youtube
                        put(JSONObject().apply {
                            put("name", "search_and_play_youtube")
                            put("description", "Searches YouTube and IMMEDIATELY OPENS AND PLAYS the requested video or song. Use whenever the user directly commands you to PLAY a video or song (e.g. \"play Tum Hi Ho\", \"play Believer on YouTube\", \"play XYZ song or youtube\", \"YouTube pe Arijit Singh chalao\", \"Jarvis video play karo\"). CRITICAL RULE: If the user says 'play', ALWAYS use search_and_play_youtube, NEVER use search_youtube. STRICT PROHIBITION: NEVER use this tool when the user is casually conversing or humming without an explicit play command.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("query", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "What video/song to search for and immediately play, e.g. \"Tum Hi Ho Arijit Singh\".")
                                    })
                                })
                                put("required", JSONArray().put("query"))
                            })
                        })

                        // 5. open_youtube_shorts
                        put(JSONObject().apply {
                            put("name", "open_youtube_shorts")
                            put("description", "Opens the official YouTube Shorts feed directly when the user asks to open or play Shorts. This only navigates to the feed; inspect the screen before claiming a Short is playing.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject())
                            })
                        })

                        // 5. search_youtube
                        put(JSONObject().apply {
                            put("name", "search_youtube")
                            put("description", "Opens YouTube and searches for a topic/query, displaying the SEARCH RESULTS SCREEN ONLY WITHOUT auto-playing or tapping any video. Use ONLY when the user explicitly asks to SEARCH on YouTube without asking to play (e.g. \"search this on YouTube\", \"YouTube pe search karo xyz\", \"search Python tutorial on YouTube\"). NEVER use this tool when the user says to play a video or song.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("query", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "The query/topic to search on YouTube, e.g. \"Python tutorial\", \"latest news\".")
                                    })
                                })
                                put("required", JSONArray().put("query"))
                            })
                        })

                        // 6. youtube_accessibility_action
                        put(JSONObject().apply {
                            put("name", "youtube_accessibility_action")
                            put("description", "Performs a visible, labelled YouTube UI action: skip_ad, like (never unlike an already-liked video), subscribe, open_channel, fullscreen, open_comments, comment, open_notification_menu, or select_all_notifications. For comment, include comment_text; it is entered only into a visible comment editor and posted only after exact text readback. For notification settings, open the menu then select All as a separate step; report failure if the option is not visible.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("action", JSONObject().apply {
                                        put("type", "STRING")
                                        put("enum", JSONArray().apply {
                                            put("skip_ad"); put("like"); put("subscribe"); put("open_channel"); put("fullscreen"); put("click_first"); put("open_comments"); put("comment"); put("open_notification_menu"); put("select_all_notifications")
                                        })
                                    })
                                    put("comment_text", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "Exact comment text to post when action is comment.")
                                    })
                                })
                                put("required", JSONArray().put("action"))
                            })
                        })

                        // 7. media_playback_control
                        put(JSONObject().apply {
                            put("name", "media_playback_control")
                            put("description", "Controls whatever video/audio is currently playing (e.g. YouTube): play, pause, next, previous, stop.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("action", JSONObject().apply {
                                        put("type", "STRING")
                                        put("enum", JSONArray().apply {
                                            put("play"); put("pause"); put("next"); put("previous"); put("stop")
                                        })
                                    })
                                })
                                put("required", JSONArray().put("action"))
                            })
                        })

                        // 8. send_whatsapp_message
                        put(JSONObject().apply {
                            put("name", "send_whatsapp_message")
                            put("description", "Opens WhatsApp and queues sending a text to a named contact (e.g. \"message Rahul that I will be late\"). The tool response distinguishes opening/queuing from a verified send; inspect the current chat before claiming the message was sent. If 2 WhatsApp apps exist and app_number is not specified, ask the user which one.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("recipient_name", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "Name of the contact as spoken by the user (e.g. \"Rahul\", \"Priya\", \"Dad\").")
                                    })
                                    put("message", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "The text message content to send to the recipient.")
                                    })
                                    put("app_number", JSONObject().apply {
                                        put("type", "INTEGER")
                                        put("description", "Optional 1-based index (1 or 2) if dual WhatsApp is installed.")
                                    })
                                    put("confirmed", JSONObject().apply {
                                        put("type", "BOOLEAN")
                                        put("description", "True if user already confirmed sending.")
                                    })
                                })
                                put("required", JSONArray().apply { put("recipient_name"); put("message") })
                            })
                        })

                        // 8a. whatsapp_status_action
                        put(JSONObject().apply {
                            put("name", "whatsapp_status_action")
                            put("description", "Navigates WhatsApp Status using visible labelled controls. Actions: open_updates, open_composer, open_gallery, publish. Never selects an arbitrary photo. Before publish, the user must inspect the selected preview and explicitly confirm; pass confirmed=true only after that current confirmation.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("action", JSONObject().apply {
                                        put("type", "STRING")
                                        put("enum", JSONArray().apply {
                                            put("open_updates"); put("open_composer"); put("open_gallery"); put("publish")
                                        })
                                    })
                                    put("confirmed", JSONObject().apply {
                                        put("type", "BOOLEAN")
                                        put("description", "True only after the user explicitly confirmed publishing the currently previewed Status image.")
                                    })
                                })
                                put("required", JSONArray().put("action"))
                            })
                        })

                        // 9. whatsapp_call
                        put(JSONObject().apply {
                            put("name", "whatsapp_call")
                            put("description", "Initiates a WhatsApp voice call or WhatsApp video call to a contact (e.g. \"WhatsApp call Mom\", \"WhatsApp video call Rahul\").")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("recipient_name", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "Name of the contact to call as spoken by the user.")
                                    })
                                    put("call_type", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "\"voice\" for voice call or \"video\" for video call.")
                                    })
                                    put("app_number", JSONObject().apply {
                                        put("type", "INTEGER")
                                        put("description", "Optional 1-based index (1 or 2) if dual WhatsApp is installed.")
                                    })
                                    put("confirmed", JSONObject().apply {
                                        put("type", "BOOLEAN")
                                        put("description", "True if user already confirmed calling.")
                                    })
                                })
                                put("required", JSONArray().apply { put("recipient_name"); put("call_type") })
                            })
                        })

                        // Social app instant actions (Instagram + Instazen)
                        put(JSONObject().apply {
                            put("name", "social_app_action")
                            put("description", "Directly opens Instagram or Instazen, opens Instagram search for a requested keyword, or opens Reels/profile without a general AI planning loop. Use for explicit Instagram/Instazen app commands. Supported apps: instagram, instazen. Supported actions: open, search, reels, profile.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("app", JSONObject().apply {
                                        put("type", "STRING")
                                        put("enum", JSONArray().put("instagram").put("instazen"))
                                        put("description", "Which app to control: instagram or instazen.")
                                    })
                                    put("action", JSONObject().apply {
                                        put("type", "STRING")
                                        put("enum", JSONArray().put("open").put("search").put("reels").put("profile"))
                                        put("description", "Action: open the app, search a keyword, open Reels, or open the profile tab.")
                                    })
                                    put("query", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "Search phrase when action is search.")
                                    })
                                })
                                put("required", JSONArray().put("app").put("action"))
                            })
                        })

                        // 10. call_contact
                        put(JSONObject().apply {
                            put("name", "call_contact")
                            put("description", "Places a standard phone call to a saved contact by spoken name, e.g. \"call mom\", \"call Rahul\", \"phone Dad\".")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("contact_name", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "The contact's name as the user said it, e.g. \"mom\", \"Rahul\".")
                                    })
                                    put("sim", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "Optional. Which SIM card to call with: \"1\" or \"2\". Only set it when the user said which SIM (for example 'call Rahul with SIM 2'). If the tool answers TWO_SIMS, ask the user and call again with this value.")
                                    })
                                })
                                put("required", JSONArray().put("contact_name"))
                            })
                        })

                        // 10a. save_contact
                        put(JSONObject().apply {
                            put("name", "save_contact")
                            put("description", "Opens Android's native contact editor with name, phone and optional email prefilled. The user reviews and taps Save; never claim it is saved merely because the editor opened.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("contact_name", JSONObject().apply { put("type", "STRING") })
                                    put("phone_number", JSONObject().apply { put("type", "STRING") })
                                    put("email", JSONObject().apply { put("type", "STRING") })
                                })
                                put("required", JSONArray().put("contact_name").put("phone_number"))
                            })
                        })
                        // 10b. manage_blocked_contacts
                        put(JSONObject().apply {
                            put("name", "manage_blocked_contacts")
                            put("description", "Blocks or unblocks a phone number or uniquely matched saved contact using Android's blocked-number provider when Jarvis is the default dialer. Otherwise opens the system blocked-number manager when available. Never claim a change unless verified.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("action", JSONObject().apply { put("type", "STRING"); put("enum", JSONArray().put("block").put("unblock")) })
                                    put("contact_name", JSONObject().apply { put("type", "STRING") })
                                    put("phone_number", JSONObject().apply { put("type", "STRING") })
                                })
                                put("required", JSONArray().put("action"))
                            })
                        })

                        // 11. set_volume
                        put(JSONObject().apply {
                            put("name", "set_volume")
                            put("description", "Adjusts media volume on device. Supports relative commands ('increase', 'decrease') or exact level ('set').")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("action", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "Action to perform: 'increase', 'decrease', or 'set'.")
                                    })
                                    put("percentage", JSONObject().apply {
                                        put("type", "INTEGER")
                                        put("description", "Target percentage level from 0 to 100 if specified.")
                                    })
                                })
                                put("required", JSONArray().put("action"))
                            })
                        })

                        // 12. set_brightness
                        put(JSONObject().apply {
                            put("name", "set_brightness")
                            put("description", "Adjusts screen brightness on device. Supports relative commands ('increase', 'decrease') or exact level ('set').")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("action", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "Action to perform: 'increase', 'decrease', or 'set'.")
                                    })
                                    put("percentage", JSONObject().apply {
                                        put("type", "INTEGER")
                                        put("description", "Target percentage level from 0 to 100 if specified.")
                                    })
                                })
                                put("required", JSONArray().put("action"))
                            })
                        })

                        // 13. builtin_chrome_search
                        put(JSONObject().apply {
                            put("name", "builtin_chrome_search")
                            put("description", "Performs invisible, background web research using JARVIS's built-in Chrome engine. Use whenever the user asks a question, topic, real-time factual query, news, weather, or live information that you don't know off-hand.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("query", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "Search query or topic to look up on the web.")
                                    })
                                })
                                put("required", JSONArray().put("query"))
                            })
                        })

                        // 14. go_to_background
                        put(JSONObject().apply {
                            put("name", "go_to_background")
                            put("description", "Sends JARVIS to the background, minimizes the app to the home screen, and enters standby wake-word listening. Use immediately whenever user says 'go to background', 'go background', 'minimize', 'close', 'background me jao', 'go to home screen', 'go to sleep', or 'enter standby'.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject())
                            })
                        })

                        // 14b. unlock_device
                        put(JSONObject().apply {
                            put("name", "unlock_device")
                            put("description", "Wakes the screen and unlocks the phone using the screen lock the owner saved in Jarvis Screen Unlock settings. Call it ONLY when the user clearly asks to unlock the phone or open the screen lock (for example 'unlock my phone', 'unlock kar do', 'screen lock kholo'). It takes no arguments. NEVER ask the user for their PIN, password or pattern, and never say it aloud. If the tool is refused or fails, tell the user the reason in one short sentence.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject())
                            })
                        })

                        // 14b. lock_device
                        put(JSONObject().apply {
                            put("name", "lock_device")
                            put("description", "Locks the phone screen right now (turns the screen off and locks it). Use only when the user clearly asks to lock the phone or screen. Never use it for an unlock request.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject())
                            })
                        })

                        // 14c1. switch_persona (all 9 AI identities)
                        put(JSONObject().apply {
                            put("name", "switch_persona")
                            put("description", "Switches this live voice call between all ten AI identities: 'jarvis', 'ultron', 'kyraa', 'vision', 'edith', 'ares', 'friday', 'k2', 'hal', and 'venom'. When the user explicitly asks to switch to or summon another identity in any language, call switch_persona with the exact target id. Preserve existing JARVIS/KYRAA/ULTRON switch etiquette: as JARVIS warn once before calling 'ultron' and switch on insistence; as KYRAA switch back to 'jarvis' on insistence; as ULTRON mock once before returning to 'jarvis'. For 'vision', 'edith', 'ares', 'friday', 'k2', 'hal', and 'venom', switch immediately when clearly requested.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("target", JSONObject().apply {
                                        put("type", "STRING")
                                        put("enum", JSONArray().apply {
                                            put("jarvis"); put("ultron"); put("kyraa")
                                            put("vision"); put("edith"); put("ares")
                                            put("friday"); put("k2"); put("hal"); put("venom")
                                        })
                                        put("description", "Target AI identity id.")
                                    })
                                })
                                put("required", JSONArray().apply { put("target") })
                            })
                        })

                        // 14c1b. lifelong memory tools
                        put(JSONObject().apply {
                            put("name", "remember_this")
                            put("description", "Saves something important about the user to lifelong memory, shared by Jarvis, Kyraa and Ultron: a person in their life, a fact, a plan with a date, a promise, something they like or dislike, how they feel and why, a big moment, or how they sound (tired, hoarse, cheerful). Call it quietly whenever the user tells you something worth remembering. Do not announce it unless the user asked you to remember something. Never save passwords, card numbers or one-time codes.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("kind", JSONObject().apply { put("type", "STRING"); put("description", "One of: fact, person, like, dislike, feeling, routine, goal, plan, promise, voice, milestone.") })
                                    put("text", JSONObject().apply { put("type", "STRING"); put("description", "One clear sentence about the user, in third person, that makes sense on its own (for example: The user's sister Riya has her exam on 12 December).") })
                                    put("importance", JSONObject().apply { put("type", "INTEGER"); put("description", "1 to 5. 5 is life-important (family, health, big goals, deep feelings).") })
                                    put("remind_at", JSONObject().apply { put("type", "STRING"); put("description", "Optional. When to remind the user, local time, as yyyy-MM-dd HH:mm or yyyy-MM-dd. Use for anything with a future date or time.") })
                                })
                                put("required", JSONArray().apply { put("kind"); put("text") })
                            })
                        })
                        put(JSONObject().apply {
                            put("name", "recall_memory")
                            put("description", "Looks up what you remember about the user, from all past conversations with Jarvis, Kyraa and Ultron. Use it when the user asks what they told you before, or when you need an older detail (a name, a date, a preference). Leave the query empty for the most important memories.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("query", JSONObject().apply { put("type", "STRING"); put("description", "A word or short phrase to look for, for example sister, exam, favourite food.") })
                                })
                            })
                        })
                        put(JSONObject().apply {
                            put("name", "forget_memory")
                            put("description", "Deletes remembered things that match a word or phrase, when the user asks you to forget something.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("query", JSONObject().apply { put("type", "STRING"); put("description", "What to forget.") })
                                })
                                put("required", JSONArray().apply { put("query") })
                            })
                        })

                        // 14c1b. show_images
                        put(JSONObject().apply {
                            put("name", "show_images")
                            put("description", "Finds existing real photos of a topic on the web and shows them in the Jarvis ChatBox with download buttons. Use ONLY when the user asks to search, find, or show real-world photos. NEVER use this when the user asks to create, generate, draw, paint, or design a custom AI image or logo (use generate_image for that). Set download true when asked to save them.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("query", JSONObject().apply { put("type", "STRING"); put("description", "Precise search words in English.") })
                                    put("count", JSONObject().apply { put("type", "INTEGER"); put("description", "How many pictures the user asked for.") })
                                    put("download", JSONObject().apply { put("type", "BOOLEAN"); put("description", "True to save them to the phone gallery.") })
                                })
                            })
                        })

                        // 14c1c. pick_document_source
                        put(JSONObject().apply {
                            put("name", "pick_document_source")
                            put("description", "For a document the user wants made from THEIR data (PPTX, Excel, PDF, Word, any document): opens the gallery, the camera or the file picker on the phone, waits for the user's choice, then builds the document from that data by itself, opens the preview and announces when it is done. Use it only after the user said they have data and told you whether it is a photo, a PDF or file, or something physical to photograph.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("source", JSONObject().apply { put("type", "STRING"); put("description", "gallery for a saved photo or screenshot, camera for something physical to photograph now, files for a PDF, spreadsheet or any other file.") })
                                    put("task", JSONObject().apply { put("type", "STRING"); put("description", "The complete document request in the user's language: type of document, topic, language, style, and what to do with the data.") })
                                })
                                put("required", JSONArray().apply { put("source"); put("task") })
                            })
                        })

                        // 14c2. send_to_chatbox
                        put(JSONObject().apply {
                            put("name", "send_to_chatbox")
                            put("description", "Sends a creation/engineering task (website, app, game, Excel, PPTX, PDF, DOCX, code) to ChatBox. First analyzes complexity and shows Time Cards with a recommended duration unless minutes is already provided. When time cards appear, tell the user the recommended duration from the result and ask them to pick a time; then call select_time_budget when they answer.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("task", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "The complete task brief for ChatBox.")
                                    })
                                    put("minutes", JSONObject().apply {
                                        put("type", "INTEGER")
                                        put("description", "Optional time budget in minutes (5, 10, 15, 20, 30, 45, or 60) if the user already specified a duration.")
                                    })
                                })
                                put("required", JSONArray().apply { put("task") })
                            })
                        })

                        // 14c3. select_time_budget
                        put(JSONObject().apply {
                            put("name", "select_time_budget")
                            put("description", "Selects a Time Card duration by voice (5, 10, 15, 20, 30, 45, or 60 minutes, or the recommended duration) after send_to_chatbox showed Time Cards, dismissing the popup and starting strict-budget execution immediately.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("minutes", JSONObject().apply {
                                        put("type", "INTEGER")
                                        put("description", "Chosen duration in minutes: 5, 10, 15, 20, 30, 45, or 60.")
                                    })
                                    put("use_recommended", JSONObject().apply {
                                        put("type", "BOOLEAN")
                                        put("description", "Set true if the user agrees to use the recommended time.")
                                    })
                                })
                            })
                        })

                        // 14d. call_control
                        put(JSONObject().apply {
                            put("name", "call_control")
                            put("description", "Controls the active phone call using the dialer's visible controls: hold, resume, speaker_on, speaker_off, mute, unmute, record_start, record_stop, end, swap, merge. Recording is attempted only when the user confirms everyone on the call has agreed; it works only if the dialer itself exposes a Record button.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("action", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "One of: hold, resume, speaker_on, speaker_off, mute, unmute, record_start, record_stop, end, swap, merge.")
                                    })
                                    put("consent_confirmed", JSONObject().apply {
                                        put("type", "BOOLEAN")
                                        put("description", "Must be true only after everyone on the call has clearly agreed to recording.")
                                    })
                                })
                                put("required", JSONArray().put("action"))
                            })
                        })

                        // 14e. recall_activity
                        put(JSONObject().apply {
                            put("name", "recall_activity")
                            put("description", "Reads Jarvis's private on-device activity log from the last 48 hours: conversations, actions Jarvis performed, messages received and battery or charging events. Use it when the user asks what happened earlier, who messaged, what they said or asked before, or what Jarvis did. Never invent events.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("query", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "Optional words to look for, such as a person's name, an app, or 'battery'. Leave empty for everything recent.")
                                    })
                                    put("hours", JSONObject().apply {
                                        put("type", "INTEGER")
                                        put("description", "Optional. How many hours back to look (1 to 48). Leave empty for the whole window.")
                                    })
                                })
                            })
                        })

                        // 14f. run_macro and stop_macro
                        put(JSONObject().apply {
                            put("name", "run_macro")
                            put("description", "Runs a ready-made, reliable automation in another app. ALWAYS use it instead of tapping step by step when the job matches one of these macros: " + com.jarvis.assistant.macro.MacroLibrary.describe() + ". Pass the user's own words as input. It runs in the background; after calling it, wait for the MACRO RESULT message.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("name", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "The macro name, for example 'chatgpt image' or 'gemini ask'.")
                                    })
                                    put("input", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "The prompt or question for the macro, exactly as the user wants it.")
                                    })
                                })
                                put("required", JSONArray().put("name"))
                            })
                        })
                        put(JSONObject().apply {
                            put("name", "stop_macro")
                            put("description", "Stops the macro that is currently running. Use it when the user says stop, cancel or never mind while a macro is running.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject())
                            })
                        })

                        // 14c. open_settings_page
                        put(JSONObject().apply {
                            put("name", "open_settings_page")
                            put("description", "Opens a system Settings page directly (for example wifi, bluetooth, display, sound, location, airplane, apps, accessibility, security, battery, date, language, storage, nfc, mobile_network, privacy, notifications, developer, or main). After it opens, use inspect_screen and click_ui_element to change a setting and verify the result. Never change security, lock-screen or account settings unless the user clearly asked.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("page", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "Which settings page to open, e.g. 'wifi', 'bluetooth', 'display', 'sound', 'battery', 'apps'.")
                                    })
                                })
                                put("required", JSONArray().put("page"))
                            })
                        })

                        // 15. set_flashlight
                        put(JSONObject().apply {
                            put("name", "set_flashlight")
                            put("description", "Turns the phone's torch or flashlight on or off. ALWAYS call this tool unconditionally whenever the user commands to turn on, enable, turn off, or disable the torch/flashlight (e.g. \"turn on flash lite\", \"turn on flashlight\", \"turn off flashlight\", \"torch on\", \"torch off\", \"torch chalu karo\", \"torch band karo\"). NEVER claim it is already on or off without calling this tool.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("enabled", JSONObject().apply {
                                        put("type", "BOOLEAN")
                                        put("description", "True to turn on the torch/flashlight, false to turn it off.")
                                    })
                                })
                                put("required", JSONArray().put("enabled"))
                            })
                        })

                        // 15b. device_status
                        put(JSONObject().apply {
                            put("name", "device_status")
                            put("description", "Returns live, on-device non-sensitive status such as current time, battery percentage, charging state, Android version, and available memory. Use for questions about current phone status; do not infer or expose private content.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject())
                            })
                        })

                        // 15c. clean_jarvis_cache
                        put(JSONObject().apply {
                            put("name", "clean_jarvis_cache")
                            put("description", "Clears only JARVIS's own temporary cache files. It must never claim to clean other apps or personal files. Use only when the user explicitly asks to clean JARVIS cache or temporary files.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject())
                            })
                        })

                        // 15d. open_device_cleanup
                        put(JSONObject().apply {
                            put("name", "open_device_cleanup")
                            put("description", "Opens one of JARVIS's native Device Diagnostics cleanup tools by voice: junk_clean, boost, battery_saver, large_files, whatsapp_clean, photos_clean, or app_uninstaller. This only opens the selected workflow; file deletion and uninstall still require the user's explicit confirmation and Android's permission UI.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("feature", JSONObject().apply {
                                        put("type", "STRING")
                                        put("enum", JSONArray().put("junk_clean").put("boost").put("battery_saver").put("large_files").put("whatsapp_clean").put("photos_clean").put("app_uninstaller"))
                                        put("description", "The cleanup feature to open.")
                                    })
                                })
                                put("required", JSONArray().put("feature"))
                            })
                        })

                        // 15d. show_power_menu
                        put(JSONObject().apply {
                            put("name", "show_power_menu")
                            put("description", "Opens Android's system power menu so the user can choose Restart or Power off themselves. This does not reboot automatically and must only be used when the user explicitly asks to restart or power off.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject())
                            })
                        })

                        // 16. click_ui_element
                        put(JSONObject().apply {
                            put("name", "click_ui_element")
                            put("description", "Clicks or toggles a specific UI button, switch, link, icon, tab, or element. Prefer a unique current element_id or target_name. When Screen Share is active, normalized coordinates x/y (0-1000) may be used for a clearly visible unlabeled target; the tool checks the hit target and returns whether a screen change was verified. Never treat a dispatched gesture alone as proof of success.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("target_name", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "Label, text, icon name, or description of the UI element to click (e.g., 'Generate', 'Arrow', 'Video', 'Search', 'Install').")
                                    })
                                    put("x", JSONObject().apply {
                                        put("type", "INTEGER")
                                        put("description", "Normalized X coordinate (0-1000) of the visual center of the element on screen.")
                                    })
                                    put("y", JSONObject().apply {
                                        put("type", "INTEGER")
                                        put("description", "Normalized Y coordinate (0-1000) of the visual center of the element on screen.")
                                    })
                                    put("element_id", JSONObject().apply {
                                        put("type", "INTEGER")
                                        put("description", "Optional 1-based element ID if known from current screen state summary.")
                                    })
                                    put("is_toggle", JSONObject().apply {
                                        put("type", "BOOLEAN")
                                        put("description", "True if flipping a toggle switch or checkbox.")
                                    })
                                    put("description", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "Additional visual context.")
                                    })
                                })
                                put("required", JSONArray().put("target_name"))
                            })
                        })

                        // 17. type_text
                        put(JSONObject().apply {
                            put("name", "type_text")
                            put("description", "Types text into a grounded input field. The result is successful only when the text is read back from the target; a clipboard paste or dispatched gesture alone is not proof. For Google Flow, use the named prompt field or, only with a confirmed live Screen Share frame, current normalized x/y coordinates of the visible prompt box. Never report text entered unless success=true and verified=true.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("text", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "The exact text query or prompt to type.")
                                    })
                                    put("x", JSONObject().apply {
                                        put("type", "INTEGER")
                                        put("description", "Normalized X coordinate (0-1000) of the text box center on screen.")
                                    })
                                    put("y", JSONObject().apply {
                                        put("type", "INTEGER")
                                        put("description", "Normalized Y coordinate (0-1000) of the text box center on screen.")
                                    })
                                    put("target_input_name", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "Optional name or hint of the input field (e.g., 'What do you want to create', 'Search').")
                                    })
                                    put("submit", JSONObject().apply {
                                        put("type", "BOOLEAN")
                                        put("description", "Whether to submit or press enter after typing.")
                                    })
                                })
                                put("required", JSONArray().put("text"))
                            })
                        })

                        // 18. scroll_screen
                        put(JSONObject().apply {
                            put("name", "scroll_screen")
                            put("description", "Scrolls the active screen in a given direction to reveal elements that are offscreen. Supports gentle line-by-line scrolling for inspecting photos and lists.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("direction", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "Direction to scroll: 'down', 'up', 'left', or 'right'.")
                                    })
                                    put("distance", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "Optional scroll distance: 'small' (gentle line-by-line scroll, moves 1-2 rows at a time with zero fling, mandatory for browsing photos and documents), 'medium' (half screen), or 'large' (full page). Defaults to 'small'.")
                                    })
                                })
                                put("required", JSONArray().put("direction"))
                            })
                        })

                        // 19. press_key
                        put(JSONObject().apply {
                            put("name", "press_key")
                            put("description", "Executes system-level navigation gestures: 'back', 'home', or 'recents'.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("key", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "The system action: 'back', 'home', or 'recents'.")
                                    })
                                })
                                put("required", JSONArray().put("key"))
                            })
                        })

                        // 20. task_completed
                        put(JSONObject().apply {
                            put("name", "task_completed")
                            put("description", "Call this tool only after the user's requested task is visibly confirmed complete. Do not call it right after typing into a search bar; when searching for a chat or file, first open the matching result and verify the resulting screen.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("summary", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "Brief summary of what was completed (e.g., 'Opened Bharat's chat on Telegram.').")
                                    })
                                })
                                put("required", JSONArray().put("summary"))
                            })
                        })

                        // 22. use_skill (loads the step-by-step playbook of an installed skill)
                        put(JSONObject().apply {
                            put("name", "use_skill")
                            put("description", "Loads the full step-by-step playbook of an installed skill. When the user's request matches a skill listed under INSTALLED SKILLS in your instructions, call this FIRST with that skill's name, then follow the steps using only your real tools. Do not call it for ordinary conversation.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("name", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "The skill's exact name, for example whatsapp-pro.")
                                    })
                                })
                                put("required", JSONArray().put("name"))
                            })
                        })

                        // 21. inspect_screen
                        put(JSONObject().apply {
                            put("name", "inspect_screen")
                            put("description", "Reads the foreground app, screen title, and accessible UI elements (text, buttons, tabs). This tool returns accessibility text, not a visual image. Only claim live visual access when Screen Share is confirmed active and a recent captured frame has been received. Call when you need current accessible labels or element IDs before interacting, or when the user asks about screen content. Do not use for normal conversation.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject())
                            })
                        })

                        // 22. chatbox_status
                        put(JSONObject().apply {
                            put("name", "chatbox_status")
                            put("description", "Tells how the work you gave to the ChatBox is going (working, percent, what it is doing now, finished, stopped, or failed). Call it ONLY when the user asks how much is done or what is happening with that work. Never call it on your own.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject())
                            })
                        })

                        // 22b. continue_chatbox_work
                        put(JSONObject().apply {
                            put("name", "continue_chatbox_work")
                            put("description", "Carries the ChatBox work on from the exact place it stopped (same files, next missing line) after an error such as an API timeout or too many requests, or after a stop. Call it when the user says continue, resume, carry on, or the same in Hindi or Bengali, about work that stopped. Never use send_to_chatbox for this, because that would start the work again from the beginning. Optionally pass extra_instruction if the user adds a change while asking to continue.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("extra_instruction", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "Optional: something the user wants added or changed while continuing.")
                                    })
                                })
                            })
                        })

                        // 23. Amazon App Mastery (search, compare, cart, checkout preparation, confirmed order)
                        com.jarvis.assistant.automation.amazon.AmazonTools.declarations().forEach { put(it) }

                        // 24. Rapido App Mastery (fares, comparison, confirmed booking, status, confirmed cancel)
                        com.jarvis.assistant.automation.rapido.RapidoTools.declarations().forEach { put(it) }

                        // 25. Blinkit App Mastery (search, value comparison, budget plan, cart, address, confirmed order, status)
                        com.jarvis.assistant.automation.blinkit.BlinkitTools.declarations().forEach { put(it) }

                        // 26. Alarm clock (Settings > Clock): set, change, enable/disable, delete, list, next, snooze, stop, open settings
                        com.jarvis.assistant.clock.ClockTools.declarations().forEach { put(it) }

                        // 27. JARVIS Home smart devices: control, list, run scenes
                        com.jarvis.assistant.home.HomeTools.declarations().forEach { put(it) }

                        // 28. Study Board: "explain this in Study Board" opens the board and runs the question
                        com.jarvis.assistant.study.StudyTools.declarations().forEach { put(it) }

                    })
                }))
            })
        }
        if (performerMode) setup.getJSONObject("setup").remove("tools")
        return setup
    }

    private fun sendSetupMessage(ws: WebSocket) {
        val setup = buildSetupJson()
        try {
            val extra = if (performerMode) null else extraDeclarations?.invoke()
            if (extra != null) {
                val decls = setup.getJSONObject("setup").getJSONArray("tools").getJSONObject(0).getJSONArray("functionDeclarations")
                val have = HashSet<String>().also { h -> for (i in 0 until decls.length()) h.add(decls.getJSONObject(i).optString("name")) }
                for (i in 0 until extra.length()) { val d = extra.getJSONObject(i); if (d.optString("name") !in have) decls.put(d) }
            }
        } catch (e: Exception) { Log.w(TAG, "Workspace tools were not added to the Live setup: ${e.javaClass.simpleName}") }
        val json = setup.toString()
        Log.d(TAG, "Sending BidiSetup payload to Gemini Live with tools")
        ws.send(json)
    }

    /** The phone tools the assistant can call. Other engines (such as Groq) reuse this list so every engine has the same tools. */
    fun toolDeclarations(): JSONArray =
        buildSetupJson().getJSONObject("setup").getJSONArray("tools").getJSONObject(0).getJSONArray("functionDeclarations")

    /** Built-in Live phone tools merged with shared workspace, app-control, image, and document tools. */
    fun allToolDeclarations(): JSONArray {
        val merged = toolDeclarations()
        val extra = runCatching { extraDeclarations?.invoke() }.getOrNull() ?: return merged
        val have = HashSet<String>(merged.length())
        for (i in 0 until merged.length()) have += merged.getJSONObject(i).optString("name")
        for (i in 0 until extra.length()) {
            val d = extra.optJSONObject(i) ?: continue
            val n = d.optString("name")
            if (n.isNotBlank() && have.add(n)) merged.put(d)
        }
        return merged
    }

    private fun handleIncomingMessage(jsonText: String) {
        try {
            val json = JSONObject(jsonText)

            // Check if server returned an error payload
            if (json.has("error")) {
                val errObj = json.optJSONObject("error")
                val errMsg = errObj?.optString("message", "") ?: json.optString("error", "Unknown error")
                val errCode = errObj?.optInt("code", 0) ?: 0
                Log.e(TAG, "Server returned error: code=$errCode, message=$errMsg")
                val isApiKey = errMsg.contains("API_KEY_INVALID", ignoreCase = true) ||
                               errMsg.contains("API key not valid", ignoreCase = true) ||
                               errCode == 400 || errCode == 403
                val isQuota = errMsg.contains("RESOURCE_EXHAUSTED", ignoreCase = true) ||
                              errMsg.contains("quota", ignoreCase = true) ||
                              errCode == 429
                if (isApiKey) {
                    listener.onError("Invalid API Key: $errMsg", isFatal = true, errorCode = "API_KEY_INVALID")
                    listener.onConnectionStateChanged("ERROR • INVALID KEY")
                } else if (isQuota) {
                    listener.onError("API Quota Exceeded: $errMsg", isFatal = true, errorCode = "QUOTA_EXCEEDED")
                    listener.onConnectionStateChanged("ERROR • QUOTA EXCEEDED")
                } else {
                    listener.onError("Gemini Error ($errCode): $errMsg", isFatal = false)
                }
                return
            }

            // 0. Server setupComplete handshake acknowledgment
            if (json.has("setupComplete")) {
                Log.i(TAG, "Server acknowledged setup: setupComplete received. Session is now LIVE!")
                if (!isSetupComplete.getAndSet(true)) {
                    listener.onConnectionStateChanged("LIVE")
                    startSessionRenewal()
                }
                return
            }

            // Ensure session is marked ready if server sends content before explicit setupComplete
            if (!isSetupComplete.get() && (json.has("serverContent") || json.has("toolCall"))) {
                isSetupComplete.set(true)
                listener.onConnectionStateChanged("LIVE")
                startSessionRenewal()
            }

            // 1. Top-level toolCall
            val topToolCall = json.optJSONObject("toolCall")
            if (topToolCall != null) {
                val functionCalls = topToolCall.optJSONArray("functionCalls")
                if (functionCalls != null) {
                    for (i in 0 until functionCalls.length()) {
                        val call = functionCalls.getJSONObject(i)
                        val name = call.optString("name", "")
                        val id = call.optString("id", "")
                        val args = call.optJSONObject("args") ?: JSONObject()
                        if (name.isNotEmpty()) {
                            Log.i(TAG, "Gemini invoked toolCall: $name (id=$id)")
                            listener.onToolCall(id, name, args)
                        }
                    }
                }
                return
            }

            // 2. serverContent
            val serverContent = json.optJSONObject("serverContent")
            if (serverContent != null) {
                val scToolCall = serverContent.optJSONObject("toolCall")
                if (scToolCall != null) {
                    val functionCalls = scToolCall.optJSONArray("functionCalls")
                    if (functionCalls != null) {
                        for (i in 0 until functionCalls.length()) {
                            val call = functionCalls.getJSONObject(i)
                            val name = call.optString("name", "")
                            val id = call.optString("id", "")
                            val args = call.optJSONObject("args") ?: JSONObject()
                            if (name.isNotEmpty()) {
                                Log.i(TAG, "Gemini invoked toolCall (serverContent): $name (id=$id)")
                                listener.onToolCall(id, name, args)
                            }
                        }
                    }
                }

                val inputTrans = serverContent.optJSONObject("inputTranscription")
                if (inputTrans != null) {
                    var userText = inputTrans.optString("text", "").trim()
                    if (userText.isEmpty()) {
                        val parts = inputTrans.optJSONArray("parts")
                        if (parts != null) {
                            val sb = StringBuilder()
                            for (p in 0 until parts.length()) {
                                val pObj = parts.optJSONObject(p)
                                sb.append(pObj?.optString("text", "") ?: "")
                            }
                            userText = sb.toString().trim()
                        }
                    }
                    if (userText.isNotBlank()) {
                        listener.onUserTextReceived(userText)
                    }
                }

                var hasOutputTranscriptionText = false
                val outputTrans = serverContent.optJSONObject("outputTranscription")
                if (outputTrans != null) {
                    var outText = outputTrans.optString("text", "")
                    if (outText.isEmpty()) {
                        val parts = outputTrans.optJSONArray("parts")
                        if (parts != null) {
                            val sb = StringBuilder()
                            for (p in 0 until parts.length()) {
                                val pObj = parts.optJSONObject(p)
                                sb.append(pObj?.optString("text", "") ?: "")
                            }
                            outText = sb.toString()
                        }
                    }
                    if (outText.isNotEmpty()) {
                        hasOutputTranscriptionText = true
                        listener.onAssistantTextReceived(outText)
                    }
                }

                if (serverContent.optBoolean("interrupted", false)) {
                    Log.d(TAG, "Server signaled turn interrupted")
                    listener.onInterrupted()
                }

                val modelTurn = serverContent.optJSONObject("modelTurn")
                if (modelTurn != null) {
                    val parts = modelTurn.optJSONArray("parts")
                    if (parts != null) {
                        for (i in 0 until parts.length()) {
                            val part = parts.getJSONObject(i)
                            // Filter out internal thinking/reasoning parts (Gemini 2.5 thinking tokens)
                            val isThought = part.optBoolean("thought", false)
                            if (isThought) {
                                Log.d(TAG, "Suppressed model thought part: ${part.optString("text").take(40)}")
                                continue
                            }
                            val text = part.optString("text", "")
                            val isThinkingLeak = text.startsWith("**") && (
                                    text.contains("thinking", ignoreCase = true) ||
                                    text.contains("crafting", ignoreCase = true) ||
                                    text.contains("formulating", ignoreCase = true) ||
                                    text.contains("acknowledge", ignoreCase = true) ||
                                    text.contains("inquire", ignoreCase = true) ||
                                    text.contains("greeting", ignoreCase = true)
                            )
                            if (text.isNotEmpty() && !isThinkingLeak && !hasOutputTranscriptionText) {
                                listener.onAssistantTextReceived(text)
                            }

                            val inlineData = part.optJSONObject("inlineData")
                            if (inlineData != null) {
                                val base64Data = inlineData.optString("data", "")
                                if (base64Data.length > 8) {
                                    val pcmBytes = Base64.decode(base64Data, Base64.DEFAULT)
                                    if (pcmBytes.size >= 16) {
                                        val validLen = pcmBytes.size and 1.inv()
                                        val aligned = if (validLen == pcmBytes.size) pcmBytes else pcmBytes.copyOf(validLen)
                                        listener.onAudioDataReceived(aligned)
                                    }
                                }
                            }
                        }
                    }
                }

                val isTurnDone = serverContent.optBoolean("turnComplete", false) ||
                                 serverContent.optBoolean("generationComplete", false) ||
                                 serverContent.optBoolean("endOfTurn", false)
                if (isTurnDone) {
                    Log.d(TAG, "Server signaled turnComplete/generationComplete")
                    listener.onTurnCompleted()
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error parsing incoming server JSON: ${e.message}", e)
        }
    }

    open fun sendToolResponse(callId: String, functionName: String, result: JSONObject) {
        try {
            val msg = JSONObject().apply {
                put("toolResponse", JSONObject().apply {
                    put("functionResponses", JSONArray().put(JSONObject().apply {
                        put("id", callId)
                        put("name", functionName)
                        put("response", result)
                    }))
                })
            }
            webSocket?.send(msg.toString())
            Log.d(TAG, "Sent tool_response for $functionName: $result")
        } catch (e: Exception) {
            Log.e(TAG, "sendToolResponse failed: ${e.message}", e)
        }
    }

    open fun sendAudioChunk(pcm16k: ByteArray) {
        if (!isConnected.get() || !isSetupComplete.get() || pcm16k.isEmpty()) return

        try {
            val base64Audio = Base64.encodeToString(pcm16k, Base64.NO_WRAP)
            val json = "{\"realtimeInput\":{\"audio\":{\"mimeType\":\"audio/pcm;rate=16000\",\"data\":\"$base64Audio\"}}}"
            webSocket?.send(json)
        } catch (e: Exception) {
            Log.e(TAG, "Error sending audio chunk: ${e.message}")
        }
    }

    private var mediaChunksSent = 0
    private val lastVideoFrameSentAt = AtomicLong(0L)

    /**
     * Streams real-time screen frames to Gemini Live (BidiGenerateContent).
     */
    open fun sendMediaChunk(jpegBytes: ByteArray) {
        if (!isConnected.get() || !isSetupComplete.get() || jpegBytes.isEmpty()) return
        // Gemini Live accepts video as a continuous realtimeInput stream at up to 1 FPS.
        // Enforce the cap here so periodic and post-action frames share one rate limiter.
        val now = android.os.SystemClock.elapsedRealtime()
        while (true) {
            val previous = lastVideoFrameSentAt.get()
            if (now - previous < 1000L) return
            if (lastVideoFrameSentAt.compareAndSet(previous, now)) break
        }
        try {
            val base64Image = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)
            val json = "{\"realtimeInput\":{\"video\":{\"mimeType\":\"image/jpeg\",\"data\":\"$base64Image\"}}}"
            val sent = webSocket?.send(json) ?: false
            mediaChunksSent++
            if (mediaChunksSent % 10 == 1) {
                Log.i(TAG, "Sent video frame #$mediaChunksSent to Gemini Live (sent=$sent, size=${jpegBytes.size / 1024} KB)")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error sending media chunk: ${e.message}")
        }
    }

    /**
     * In Gemini Live BidiGenerateContent, streaming audio via realtimeInput handles turn-taking
     * natively via server-side neural VAD. Sending empty client_content cancels active generation.
     */
    open fun sendAudioStreamEnd() {
        // No-op: server-side VAD handles turn completion smoothly
    }

    /**
     * Sends a text prompt to Gemini Live using the client_content turn protocol.
     */
    open fun sendClientContent(text: String): Boolean {
        if (!isConnected.get() || !isSetupComplete.get() || text.isBlank()) return false
        return try {
            val msg = JSONObject().apply {
                put("clientContent", JSONObject().apply {
                    put("turns", JSONArray().put(JSONObject().apply {
                        put("role", "user")
                        put("parts", JSONArray().put(JSONObject().apply {
                            put("text", text)
                        }))
                    }))
                    put("turnComplete", true)
                })
            }
            val sent = webSocket?.send(msg.toString()) == true
            if (sent) Log.d(TAG, "Sent client_content: ${text.take(120)}")
            sent
        } catch (e: Exception) {
            Log.e(TAG, "sendClientContent failed: ${e.message}", e)
            false
        }
    }

    private fun startSessionRenewal() {
        sessionRenewalJob?.cancel()
        sessionRenewalJob = coroutineScope?.launch(Dispatchers.IO) {
            delay(GeminiConstants.SESSION_RENEWAL_MS)
            if (isActive && !isManuallyStopped.get()) {
                Log.d(TAG, "9-minute session threshold reached. Seamlessly renewing session...")
                webSocket?.close(1000, "Session renewal")
            }
        }
    }

    private fun scheduleReconnect() {
        reconnectJob?.cancel()
        val attempt = ++reconnectAttempt
        if (attempt > 5) {
            Log.e(TAG, "Reconnect budget exhausted after 5 attempts.")
            listener.onError("Connection lost after 5 retries. Please reconnect.", isFatal = true, errorCode = "RECONNECT_EXHAUSTED")
            listener.onConnectionStateChanged("OFFLINE")
            return
        }
        val delayMs = com.jarvis.assistant.comm.voice.GeminiLiveSessionController.computeBackoffMs(attempt)
        reconnectJob = coroutineScope?.launch(Dispatchers.IO) {
            Log.d(TAG, "Scheduling reconnect attempt $attempt/5 in ${delayMs}ms...")
            delay(delayMs)
            if (!isManuallyStopped.get()) {
                initiateConnection()
            }
        }
    }

    private fun stopTimers() {
        sessionRenewalJob?.cancel()
        sessionRenewalJob = null
    }

    open fun disconnect() {
        isManuallyStopped.set(true)
        stopTimers()
        reconnectJob?.cancel()
        reconnectJob = null
        isConnected.set(false)

        try {
            webSocket?.close(1000, "Client stopped session")
        } catch (e: Exception) {
            Log.e(TAG, "Error closing webSocket: ${e.message}")
        } finally {
            webSocket = null
        }
        listener.onConnectionStateChanged("OFFLINE")
    }
}
