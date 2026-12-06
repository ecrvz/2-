package com.store.autopost.data

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.store.autopost.ai.ModelId
import com.store.autopost.core.Category
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

@Serializable
enum class AiProvider(val ar: String) {
    AUTO("تلقائي حسب المفتاح"),
    GEMINI("Google Gemini"),
    QWEN_ALIBABA("Alibaba Qwen (كوين)"),
    OPENROUTER("OpenRouter"),
}

@Serializable
data class ApiKeyEntry(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val provider: AiProvider = AiProvider.AUTO,
    val key: String,
) {
    fun resolvedProvider(): AiProvider {
        if (provider != AiProvider.AUTO) return provider
        val k = key.trim()
        return when {
            k.startsWith("AIza") -> AiProvider.GEMINI
            k.startsWith("sk-or-") -> AiProvider.OPENROUTER
            k.startsWith("sk-") -> AiProvider.QWEN_ALIBABA
            else -> AiProvider.GEMINI
        }
    }
}

@Serializable
data class LocalModelEntry(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val fileName: String,
    val modelPath: String,
)

@Serializable
enum class ActiveEngineKind { CLOUD_API, LOCAL_MODEL }

data class Settings(
    val group1: String = "المجموعة 1",
    val group2: String = "المجموعة 2",
    val botToken: String = "",
    val apiKeys: List<ApiKeyEntry> = emptyList(),
    val activeApiKeyId: String = "",
    val localModels: List<LocalModelEntry> = emptyList(),
    val activeLocalModelId: String = "",
    val activeEngineKind: ActiveEngineKind = ActiveEngineKind.CLOUD_API,
    val channels: Map<Category, String> = emptyMap(),
    val trialMode: Boolean = true,
    val model: ModelId = ModelId.GEMINI_FLASH,
    val autoSendDelaySec: Int = 7,
    val historyRetentionHours: Int = 24,
    val darkMode: Boolean = true,
) {
    val activeApiKey: ApiKeyEntry?
        get() = apiKeys.firstOrNull { it.id == activeApiKeyId } ?: apiKeys.firstOrNull()

    val activeLocalModel: LocalModelEntry?
        get() = localModels.firstOrNull { it.id == activeLocalModelId } ?: localModels.firstOrNull()

    val geminiApiKey: String
        get() = activeApiKey?.key.orEmpty()
}

class SettingsStore(ctx: Context) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val plain = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val secure = EncryptedSharedPreferences.create(
        ctx, "secure", MasterKey.Builder(ctx).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )
    private val _state = MutableStateFlow(load())
    val state: StateFlow<Settings> = _state.asStateFlow()

    private fun load(): Settings {
        val keysJson = secure.getString("api_keys_json", null)
        var loadedKeys = if (!keysJson.isNullOrBlank()) {
            runCatching { json.decodeFromString<List<ApiKeyEntry>>(keysJson) }.getOrDefault(emptyList())
        } else {
            emptyList()
        }

        if (loadedKeys.isEmpty()) {
            val legacyKey = secure.getString("gemini_key", "").orEmpty().trim()
            if (legacyKey.isNotEmpty()) {
                loadedKeys = listOf(ApiKeyEntry(id = "default_key", name = "مفتاح أساسي", provider = AiProvider.AUTO, key = legacyKey))
            }
        }

        val localsJson = plain.getString("local_models_json", null)
        val loadedLocals = if (!localsJson.isNullOrBlank()) {
            runCatching { json.decodeFromString<List<LocalModelEntry>>(localsJson) }.getOrDefault(emptyList())
        } else {
            emptyList()
        }

        val kind = runCatching {
            ActiveEngineKind.valueOf(plain.getString("active_engine_kind", ActiveEngineKind.CLOUD_API.name)!!)
        }.getOrDefault(ActiveEngineKind.CLOUD_API)

        val savedKeyId = plain.getString("active_api_key_id", "").orEmpty()
        val effectiveKeyId = if (loadedKeys.any { it.id == savedKeyId }) savedKeyId else loadedKeys.firstOrNull()?.id.orEmpty()

        val savedLocalId = plain.getString("active_local_model_id", "").orEmpty()
        val effectiveLocalId = if (loadedLocals.any { it.id == savedLocalId }) savedLocalId else loadedLocals.firstOrNull()?.id.orEmpty()

        return Settings(
            group1 = plain.getString("g1", null) ?: Settings().group1,
            group2 = plain.getString("g2", null) ?: Settings().group2,
            botToken = secure.getString("token", "").orEmpty(),
            apiKeys = loadedKeys,
            activeApiKeyId = effectiveKeyId,
            localModels = loadedLocals,
            activeLocalModelId = effectiveLocalId,
            activeEngineKind = kind,
            channels = Category.entries.associateWith { plain.getString("ch_${it.key}", "").orEmpty() },
            trialMode = plain.getBoolean("trial", true),
            model = ModelId.entries.firstOrNull { it.name == plain.getString("model", null) } ?: ModelId.GEMINI_FLASH,
            autoSendDelaySec = plain.getInt("auto_delay_sec", 7).coerceIn(0, 60),
            historyRetentionHours = plain.getInt("history_retention_h", 24).coerceIn(1, 720),
            darkMode = plain.getBoolean("dark_mode", true),
        )
    }

    fun update(f: (Settings) -> Settings) {
        val n = f(_state.value)
        plain.edit().apply {
            putString("g1", n.group1); putString("g2", n.group2)
            putBoolean("trial", n.trialMode); putString("model", n.model.name)
            putInt("auto_delay_sec", n.autoSendDelaySec.coerceIn(0, 60))
            putInt("history_retention_h", n.historyRetentionHours.coerceIn(1, 720))
            putBoolean("dark_mode", n.darkMode)
            putString("active_api_key_id", n.activeApiKeyId)
            putString("active_local_model_id", n.activeLocalModelId)
            putString("active_engine_kind", n.activeEngineKind.name)
            putString("local_models_json", json.encodeToString(n.localModels))
            n.channels.forEach { (c, id) -> putString("ch_${c.key}", id.trim()) }
        }.apply()
        secure.edit()
            .putString("token", n.botToken.trim())
            .putString("api_keys_json", json.encodeToString(n.apiKeys))
            .apply()
        _state.value = n
    }
}
