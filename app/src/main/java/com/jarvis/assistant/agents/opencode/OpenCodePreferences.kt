package com.jarvis.assistant.agents.opencode

import android.content.Context
import com.jarvis.assistant.agents.model.AgentRuntimeMode
import com.jarvis.assistant.provider.AndroidKeyVault
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Isolated preferences for JARVIS Agents Mode (OpenCode).
 *
 * Strictly separate from Main Chat's `jarvis_chat_history`, `jarvis_providers`, and `AppPreferences`.
 * All credentials (bridge token, direct server password, custom provider API keys) are stored
 * exclusively inside [AndroidKeyVault] — never in plain SharedPreferences or logs.
 */
class OpenCodePreferences(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
    private val vault = AndroidKeyVault(appContext)

    private val _runtimeMode = MutableStateFlow(AgentRuntimeMode.fromId(prefs.getString(KEY_RUNTIME_MODE, null)))
    val runtimeMode: StateFlow<AgentRuntimeMode> = _runtimeMode.asStateFlow()
    val hasExplicitRuntimeMode: Boolean get() = prefs.contains(KEY_RUNTIME_MODE)
    val isRuntimeModePinned: Boolean get() = prefs.getBoolean(KEY_USER_PINNED_MODE, false)

    private val _bridgeUrl = MutableStateFlow(loadInitialBridgeUrl())
    val bridgeUrl: StateFlow<String> = _bridgeUrl.asStateFlow()

    private fun loadInitialBridgeUrl(): String {
        val raw = prefs.getString(KEY_BRIDGE_URL, DEFAULT_BRIDGE_URL).orEmpty().trim().trimEnd('/')
        // Migrate stale pre-discovery bogus default (127.0.0.1:4321) when no manual bridge token exists.
        if (raw == LEGACY_DEFAULT_BRIDGE_URL && !hasBridgeToken() && !isRuntimeModePinned) {
            prefs.edit().remove(KEY_BRIDGE_URL).apply()
            return ""
        }
        return raw
    }

    private val _directServerUrl = MutableStateFlow(prefs.getString(KEY_DIRECT_URL, "").orEmpty())
    val directServerUrl: StateFlow<String> = _directServerUrl.asStateFlow()

    private val _workingDirectory = MutableStateFlow(prefs.getString(KEY_WORKDIR, "").orEmpty())
    val workingDirectory: StateFlow<String> = _workingDirectory.asStateFlow()

    private val _defaultModelId = MutableStateFlow(prefs.getString(KEY_MODEL, "").orEmpty())
    val defaultModelId: StateFlow<String> = _defaultModelId.asStateFlow()

    private val _activeRole = MutableStateFlow(prefs.getString(KEY_ROLE, "build") ?: "build")
    val activeRole: StateFlow<String> = _activeRole.asStateFlow()

    private val _permissionMode = MutableStateFlow(prefs.getString(KEY_PERMISSION_MODE, MODE_ASK) ?: MODE_ASK)
    val permissionMode: StateFlow<String> = _permissionMode.asStateFlow()

    private val _pickerProvider = MutableStateFlow(prefs.getString(KEY_PICKER_PROVIDER, "").orEmpty())
    val pickerProvider: StateFlow<String> = _pickerProvider.asStateFlow()

    private val _lastSessionId = MutableStateFlow(prefs.getString(KEY_LAST_SESSION_ID, "").orEmpty())
    val lastSessionId: StateFlow<String> = _lastSessionId.asStateFlow()

    private val _hiddenModels = MutableStateFlow(prefs.getStringSet(KEY_HIDDEN_MODELS, null)?.toSet().orEmpty())
    val hiddenModels: StateFlow<Set<String>> = _hiddenModels.asStateFlow()

    private val _hiddenProviders = MutableStateFlow(prefs.getStringSet(KEY_HIDDEN_PROVIDERS, null)?.toSet().orEmpty())
    val hiddenProviders: StateFlow<Set<String>> = _hiddenProviders.asStateFlow()

    fun setRuntimeMode(mode: AgentRuntimeMode, userPinned: Boolean = false) {
        prefs.edit()
            .putString(KEY_RUNTIME_MODE, mode.id)
            .putBoolean(KEY_USER_PINNED_MODE, userPinned)
            .apply()
        _runtimeMode.value = mode
    }

    fun setBridgeUrl(url: String) {
        val clean = url.trim().trimEnd('/')
        prefs.edit().putString(KEY_BRIDGE_URL, clean).apply()
        _bridgeUrl.value = clean
    }

    fun saveWorkspaceBridgeHeaders(framedHeader: String, edgeName: String, edgeValue: String): Boolean {
        val saved = vault.store(VAULT_WORKSPACE_FRAMED_HEADER, framedHeader) &&
            if (edgeName.isNotBlank() && edgeValue.isNotBlank()) {
                vault.store(VAULT_WORKSPACE_EDGE_HEADER_NAME, edgeName) &&
                    vault.store(VAULT_WORKSPACE_EDGE_HEADER_VALUE, edgeValue)
            } else true
        if (!saved) {
            clearWorkspaceBridgeHeaders()
            return false
        }
        if (edgeName.isBlank() || edgeValue.isBlank()) {
            vault.delete(VAULT_WORKSPACE_EDGE_HEADER_NAME)
            vault.delete(VAULT_WORKSPACE_EDGE_HEADER_VALUE)
        }
        return true
    }

    fun workspaceBridgeHeaders(): Triple<String?, String?, String?> = Triple(
        vault.load(VAULT_WORKSPACE_FRAMED_HEADER)?.reveal(),
        vault.load(VAULT_WORKSPACE_EDGE_HEADER_NAME)?.reveal(),
        vault.load(VAULT_WORKSPACE_EDGE_HEADER_VALUE)?.reveal()
    )

    fun clearWorkspaceBridgeHeaders() {
        vault.delete(VAULT_WORKSPACE_FRAMED_HEADER)
        vault.delete(VAULT_WORKSPACE_EDGE_HEADER_NAME)
        vault.delete(VAULT_WORKSPACE_EDGE_HEADER_VALUE)
    }

    fun setDirectServerUrl(url: String) {
        val clean = url.trim().trimEnd('/')
        prefs.edit().putString(KEY_DIRECT_URL, clean).apply()
        _directServerUrl.value = clean
    }

    fun setWorkingDirectory(path: String) {
        val clean = path.trim()
        prefs.edit().putString(KEY_WORKDIR, clean).apply()
        _workingDirectory.value = clean
    }

    fun setDefaultModelId(modelId: String) {
        val clean = modelId.trim()
        prefs.edit().putString(KEY_MODEL, clean).apply()
        _defaultModelId.value = clean
    }

    fun setActiveRole(role: String) {
        val clean = role.trim().ifBlank { "build" }
        prefs.edit().putString(KEY_ROLE, clean).apply()
        _activeRole.value = clean
    }

    fun setPermissionMode(mode: String) {
        val clean = when (mode) {
            MODE_DEFAULT, MODE_ASK, MODE_AUTO -> mode
            else -> MODE_ASK
        }
        prefs.edit().putString(KEY_PERMISSION_MODE, clean).apply()
        _permissionMode.value = clean
    }

    fun setPickerProvider(providerId: String) {
        val clean = providerId.trim()
        prefs.edit().putString(KEY_PICKER_PROVIDER, clean).apply()
        _pickerProvider.value = clean
    }

    fun setLastSessionId(sessionId: String) {
        prefs.edit().putString(KEY_LAST_SESSION_ID, sessionId.trim()).apply()
        _lastSessionId.value = sessionId.trim()
    }

    fun setHiddenModels(ids: Set<String>) {
        val copy = ids.toSet()
        prefs.edit().putStringSet(KEY_HIDDEN_MODELS, copy).apply()
        _hiddenModels.value = copy
    }

    fun setHiddenProviders(ids: Set<String>) {
        val copy = ids.toSet()
        prefs.edit().putStringSet(KEY_HIDDEN_PROVIDERS, copy).apply()
        _hiddenProviders.value = copy
    }

    fun variantFor(modelId: String): String? =
        if (modelId.isBlank()) null else prefs.getString(KEY_VARIANT_PREFIX + modelId, null)

    fun setVariant(modelId: String, variant: String?) {
        if (modelId.isBlank()) return
        prefs.edit().apply {
            if (variant.isNullOrBlank()) remove(KEY_VARIANT_PREFIX + modelId)
            else putString(KEY_VARIANT_PREFIX + modelId, variant.trim())
        }.apply()
    }

    fun sessionModel(sessionId: String): String? =
        if (sessionId.isBlank()) null else prefs.getString(KEY_SESSION_MODEL_PREFIX + sessionId, null)

    fun setSessionModel(sessionId: String, modelId: String) {
        if (sessionId.isBlank()) return
        prefs.edit().apply {
            if (modelId.isBlank()) remove(KEY_SESSION_MODEL_PREFIX + sessionId)
            else putString(KEY_SESSION_MODEL_PREFIX + sessionId, modelId.trim())
        }.apply()
    }

    fun sessionVariant(sessionId: String): String? =
        if (sessionId.isBlank()) null else prefs.getString(KEY_SESSION_VARIANT_PREFIX + sessionId, null)

    fun setSessionVariant(sessionId: String, variant: String?) {
        if (sessionId.isBlank()) return
        prefs.edit().apply {
            if (variant.isNullOrBlank()) remove(KEY_SESSION_VARIANT_PREFIX + sessionId)
            else putString(KEY_SESSION_VARIANT_PREFIX + sessionId, variant.trim())
        }.apply()
    }

    fun clearSessionPrefs(sessionId: String) {
        if (sessionId.isBlank()) return
        prefs.edit()
            .remove(KEY_SESSION_MODEL_PREFIX + sessionId)
            .remove(KEY_SESSION_VARIANT_PREFIX + sessionId)
            .apply()
    }

    // ---- Secrets stored strictly in AndroidKeyVault (encrypted at rest) ----

    fun loadBridgeToken(): String? = vault.load(VAULT_BRIDGE_TOKEN)?.reveal()
    fun saveBridgeToken(token: String): Boolean = vault.store(VAULT_BRIDGE_TOKEN, token.trim())
    fun hasBridgeToken(): Boolean = !vault.load(VAULT_BRIDGE_TOKEN)?.reveal().isNullOrBlank()

    fun loadDirectPassword(): String? = vault.load(VAULT_DIRECT_PASSWORD)?.reveal()
    fun saveDirectPassword(password: String): Boolean = vault.store(VAULT_DIRECT_PASSWORD, password)
    fun hasDirectPassword(): Boolean = !vault.load(VAULT_DIRECT_PASSWORD)?.reveal().isNullOrBlank()

    fun loadTermuxServerPassword(): String? = vault.load(VAULT_TERMUX_PASSWORD)?.reveal()
    fun saveTermuxServerPassword(password: String): Boolean = vault.store(VAULT_TERMUX_PASSWORD, password)

    fun termuxServerPort(): Int = prefs.getInt(KEY_TERMUX_PORT, 0)
    fun setTermuxServerPort(port: Int) {
        prefs.edit().putInt(KEY_TERMUX_PORT, port.coerceIn(0, 65535)).apply()
    }

    fun loadCustomProviderKey(providerId: String): String? =
        if (providerId.isBlank()) null else vault.load(VAULT_CUSTOM_KEY_PREFIX + providerId)?.reveal()

    fun saveCustomProviderKey(providerId: String, apiKey: String): Boolean =
        if (providerId.isBlank()) false else vault.store(VAULT_CUSTOM_KEY_PREFIX + providerId, apiKey)

    fun deleteCustomProviderKey(providerId: String) {
        if (providerId.isNotBlank()) vault.delete(VAULT_CUSTOM_KEY_PREFIX + providerId)
    }

    companion object {
        const val PREFS_FILE = "jarvis_agents_opencode_prefs"
        /** Empty by default so live WorkSpace discovery always supplies the authoritative port (1250/1252). */
        const val DEFAULT_BRIDGE_URL = ""
        const val LEGACY_DEFAULT_BRIDGE_URL = "http://127.0.0.1:4321"

        const val MODE_DEFAULT = "default"
        const val MODE_ASK = "ask"
        const val MODE_AUTO = "auto"

        private const val KEY_RUNTIME_MODE = "runtime_mode"
        private const val KEY_USER_PINNED_MODE = "user_pinned_runtime_mode"
        private const val KEY_BRIDGE_URL = "bridge_url"
        private const val KEY_DIRECT_URL = "direct_url"
        private const val KEY_WORKDIR = "working_dir"
        private const val KEY_MODEL = "default_model"
        private const val KEY_ROLE = "active_role"
        private const val KEY_PERMISSION_MODE = "permission_mode"
        private const val KEY_PICKER_PROVIDER = "picker_provider"
        private const val KEY_LAST_SESSION_ID = "last_session_id"
        private const val KEY_HIDDEN_MODELS = "hidden_models"
        private const val KEY_HIDDEN_PROVIDERS = "hidden_providers"
        private const val KEY_TERMUX_PORT = "termux_server_port"
        private const val KEY_VARIANT_PREFIX = "variant:"
        private const val KEY_SESSION_MODEL_PREFIX = "session_model:"
        private const val KEY_SESSION_VARIANT_PREFIX = "session_variant:"

        private const val VAULT_BRIDGE_TOKEN = "agents_oc_bridge_token"
        private const val VAULT_WORKSPACE_FRAMED_HEADER = "agents_oc_workspace_framed_header"
        private const val VAULT_WORKSPACE_EDGE_HEADER_NAME = "agents_oc_workspace_edge_header_name"
        private const val VAULT_WORKSPACE_EDGE_HEADER_VALUE = "agents_oc_workspace_edge_header_value"
        private const val VAULT_DIRECT_PASSWORD = "agents_oc_direct_password"
        private const val VAULT_TERMUX_PASSWORD = "agents_oc_termux_password"
        private const val VAULT_CUSTOM_KEY_PREFIX = "agents_oc_custom_key_"
    }
}
