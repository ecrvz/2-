package com.store.autopost.pipeline

import android.content.Context
import com.store.autopost.core.Category
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

sealed class AutoSendState {
    object Idle : AutoSendState()
    data class CountingDown(
        val formattedText: String,
        val targetCategory: Category,
        val remainingSeconds: Int,
        val totalSeconds: Int
    ) : AutoSendState()
    object Published : AutoSendState()
    object CancelledForEdit : AutoSendState()
}

class AutoSendCountdownController(
    var defaultSeconds: Int = 7,
    var isCountdownEnabled: Boolean = true,
    private val onPublishConfirmed: (Pair<String, Category>) -> Unit
) {
    var state: AutoSendState = AutoSendState.Idle
        private set

    private var activePayload: Pair<String, Category>? = null

    fun startCountdown(formattedText: String, category: Category) {
        val payload = formattedText to category
        activePayload = payload

        if (!isCountdownEnabled || defaultSeconds <= 0) {
            state = AutoSendState.Published
            onPublishConfirmed(payload)
            return
        }

        state = AutoSendState.CountingDown(
            formattedText = formattedText,
            targetCategory = category,
            remainingSeconds = defaultSeconds,
            totalSeconds = defaultSeconds
        )
    }

    fun tick(secondsElapsed: Int = 1) {
        val current = state as? AutoSendState.CountingDown ?: return
        val nextRemaining = current.remainingSeconds - secondsElapsed
        if (nextRemaining <= 0) {
            confirmImmediateSend()
        } else {
            state = current.copy(remainingSeconds = nextRemaining)
        }
    }

    fun cancelAndOpenEditor() {
        if (state is AutoSendState.CountingDown) {
            state = AutoSendState.CancelledForEdit
        }
    }

    fun confirmImmediateSend() {
        val payload = activePayload ?: return
        state = AutoSendState.Published
        onPublishConfirmed(payload)
    }
}

@Serializable
data class EphemeralHistoryEntry(
    val id: Long,
    val rawText: String,
    val formattedText: String,
    val targetCategory: Category,
    val createdAtMillis: Long,
    val status: String = "تم النشر"
) {
    fun remainingHours(retentionHours: Int, nowMillis: Long = System.currentTimeMillis()): Int {
        val ageMillis = (nowMillis - createdAtMillis).coerceAtLeast(0L)
        val remainingMillis = (retentionHours * 3600_000L) - ageMillis
        return ((remainingMillis + 3599_999L) / 3600_000L).toInt().coerceAtLeast(0)
    }
}

class EphemeralHistoryStore(
    var retentionHours: Int = 24,
    context: Context? = null
) {
    private val file: File? = context?.let { File(it.filesDir, "ephemeral_history.json") }
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }
    private val _entries = mutableListOf<EphemeralHistoryEntry>()
    private val _state = MutableStateFlow<List<EphemeralHistoryEntry>>(emptyList())
    val state: StateFlow<List<EphemeralHistoryEntry>> = _state.asStateFlow()

    val entries: List<EphemeralHistoryEntry> get() = _entries.toList()

    init {
        if (file != null && file.exists()) {
            runCatching {
                _entries.addAll(json.decodeFromString<List<EphemeralHistoryEntry>>(file?.readText()))
            }
        }
        purgeExpired()
    }

    @Synchronized
    private fun syncDisk() {
        _state.value = _entries.toList()
        file?.let { f -> runCatching { f.writeText(json.encodeToString(_entries)) } }
    }

    @Synchronized
    fun updateRetentionHours(hours: Int) {
        retentionHours = hours.coerceIn(1, 720)
        purgeExpired()
    }

    @Synchronized
    fun addEntry(
        rawText: String,
        formattedText: String,
        category: Category,
        timestampMillis: Long = System.currentTimeMillis(),
        status: String = "تم النشر"
    ): EphemeralHistoryEntry {
        purgeExpired(timestampMillis)
        val entry = EphemeralHistoryEntry(
            id = timestampMillis + _entries.size,
            rawText = rawText,
            formattedText = formattedText,
            targetCategory = category,
            createdAtMillis = timestampMillis,
            status = status
        )
        _entries.add(0, entry)
        syncDisk()
        return entry
    }

    @Synchronized
    fun purgeExpired(currentTimeMillis: Long = System.currentTimeMillis()) {
        val maxAgeMillis = retentionHours * 3600_000L
        _entries.removeAll { (currentTimeMillis - it.createdAtMillis) >= maxAgeMillis }
        syncDisk()
    }

    @Synchronized
    fun isDuplicate(formattedText: String, currentTimeMillis: Long = System.currentTimeMillis()): Boolean {
        purgeExpired(currentTimeMillis)
        return _entries.any { it.formattedText == formattedText && it.status.startsWith("تم النشر") }
    }

    @Synchronized
    fun deleteEntry(id: Long) {
        _entries.removeAll { it.id == id }
        syncDisk()
    }

    @Synchronized
    fun clearAll() {
        _entries.clear()
        syncDisk()
    }
}
