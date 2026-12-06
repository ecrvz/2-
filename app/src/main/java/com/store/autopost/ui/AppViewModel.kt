package com.store.autopost.ui

import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.store.autopost.ai.ChatTurn
import com.store.autopost.ai.LlmEngine
import com.store.autopost.ai.ModelId
import com.store.autopost.ai.Role
import com.store.autopost.ai.RoutingPolicy
import com.store.autopost.ai.VlmResult
import com.store.autopost.data.ActiveEngineKind
import com.store.autopost.data.AiProvider
import com.store.autopost.data.ApiKeyEntry
import com.store.autopost.data.LocalModelEntry
import com.store.autopost.data.RulesStore
import com.store.autopost.data.SettingsStore
import com.store.autopost.media.BitmapUtils
import com.store.autopost.media.KeyframeExtractor
import com.store.autopost.pipeline.*
import com.store.autopost.text.ArabicProductFormatter
import com.store.autopost.whatsapp.WaController
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

sealed interface Prompt {
    data class Watermark(val name: String, val d: CompletableDeferred<WatermarkDecision>) : Prompt
    data class Clarify(val question: String, val options: List<String>, val free: Boolean, val d: CompletableDeferred<String?>) : Prompt
    data class Review(val draft: ReviewDraft, val d: CompletableDeferred<ReviewDecision>) : Prompt
    data class AutoCountdown(val draft: ReviewDraft, val seconds: Int, val d: CompletableDeferred<ReviewDecision>) : Prompt
}

data class ChatMsg(
    val id: String = UUID.randomUUID().toString(),
    val role: Role,
    val text: String,
    val thumbs: List<Bitmap> = emptyList(),
    val createdAt: Long = System.currentTimeMillis(),
    /** العدد الكلي للملفات المرفقة (قد يكون أكبر من عدد الصور التي رآها النموذج). */
    val attached: Int = 0,
)

@Serializable
data class SavedChatMsg(
    val id: String,
    val isUser: Boolean,
    val text: String,
    val createdAt: Long = System.currentTimeMillis(),
)

@Serializable
data class ChatSessionRecord(
    val id: String,
    val title: String,
    val createdAt: Long,
    val messages: List<SavedChatMsg> = emptyList(),
)

@Serializable
data class PinnedMessageRecord(
    val id: String,
    val sessionId: String,
    val sessionTitle: String,
    val isUser: Boolean,
    val text: String,
    val pinnedAt: Long,
)

enum class ChatMode { GENERAL, PRODUCTS }

data class UiState(
    val trialMode: Boolean = true,
    val darkMode: Boolean = true,
    val model: ModelId = ModelId.GEMINI_FLASH,
    val busy: String? = null,
    val lastResult: String? = null,
    val prompt: Prompt? = null,
    val chat: List<ChatMsg> = emptyList(),
    val chatBusy: Boolean = false,
    val chatMode: ChatMode = ChatMode.GENERAL,
    val sessions: List<ChatSessionRecord> = emptyList(),
    val activeSessionId: String = "",
    val pinnedMessages: List<PinnedMessageRecord> = emptyList(),
)

class AppViewModel(app: Application) : AndroidViewModel(app), UserInteraction {
    val settings = SettingsStore(app)
    val rules = RulesStore(app)
    val history = EphemeralHistoryStore(settings.state.value.historyRetentionHours, app)
    val llm = LlmEngine(app) { settings.state.value }
    private val pipeline = PostPipeline(app, llm, rules, settings, this, history)

    private val sessionsFile = File(app.filesDir, "chat_sessions.json")
    private val pinnedFile = File(app.filesDir, "pinned_messages.json")
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }

    private val _ui = MutableStateFlow(loadInitialUiState())
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    val wa = WaController(
        app,
        onTransfer = { files, text, chat -> onTransfer(files, text, chat) },
        onProgress = { m -> _ui.update { it.copy(busy = m) } },
        onError = { e -> _ui.update { it.copy(lastResult = "⚠️ $e", busy = null) } },
    )

    private var job: Job? = null

    private fun loadInitialUiState(): UiState {
        val loadedSessions = runCatching {
            if (sessionsFile.exists()) json.decodeFromString<List<ChatSessionRecord>>(sessionsFile.readText()) else emptyList()
        }.getOrDefault(emptyList()).ifEmpty {
            listOf(ChatSessionRecord(UUID.randomUUID().toString(), "دردشة 1", System.currentTimeMillis()))
        }
        val loadedPinned = runCatching {
            if (pinnedFile.exists()) json.decodeFromString<List<PinnedMessageRecord>>(pinnedFile.readText()) else emptyList()
        }.getOrDefault(emptyList())
        val first = loadedSessions.first()
        val msgs = first.messages.map { ChatMsg(it.id, if (it.isUser) Role.USER else Role.ASSISTANT, it.text, emptyList(), it.createdAt) }
        return UiState(
            trialMode = settings.state.value.trialMode,
            darkMode = settings.state.value.darkMode,
            model = settings.state.value.model,
            chat = msgs,
            sessions = loadedSessions,
            activeSessionId = first.id,
            pinnedMessages = loadedPinned,
        )
    }

    @Synchronized
    private fun persistSessionsAndPinned(sessions: List<ChatSessionRecord>, pinned: List<PinnedMessageRecord>) {
        runCatching { sessionsFile.writeText(json.encodeToString(sessions)) }
        runCatching { pinnedFile.writeText(json.encodeToString(pinned)) }
    }

    private fun syncCurrentChatToSession(chatList: List<ChatMsg>) {
        val curId = _ui.value.activeSessionId
        val savedMsgs = chatList.map { SavedChatMsg(it.id, it.role == Role.USER, it.text, it.createdAt) }
        val updatedSessions = _ui.value.sessions.map { s ->
            if (s.id == curId) s.copy(messages = savedMsgs) else s
        }
        _ui.update { it.copy(chat = chatList, sessions = updatedSessions) }
        persistSessionsAndPinned(updatedSessions, _ui.value.pinnedMessages)
    }

    fun createNewSession(customTitle: String = "") {
        if (_ui.value.chatBusy) return
        val nextNum = _ui.value.sessions.size + 1
        val title = customTitle.trim().ifEmpty { "دردشة $nextNum" }
        val newSession = ChatSessionRecord(UUID.randomUUID().toString(), title, System.currentTimeMillis(), emptyList())
        val updated = listOf(newSession) + _ui.value.sessions
        _ui.update { it.copy(sessions = updated, activeSessionId = newSession.id, chat = emptyList()) }
        persistSessionsAndPinned(updated, _ui.value.pinnedMessages)
    }

    fun selectSession(sessionId: String) {
        if (_ui.value.chatBusy) return
        val target = _ui.value.sessions.firstOrNull { it.id == sessionId } ?: return
        val msgs = target.messages.map { ChatMsg(it.id, if (it.isUser) Role.USER else Role.ASSISTANT, it.text, emptyList(), it.createdAt) }
        _ui.update { it.copy(activeSessionId = target.id, chat = msgs) }
    }

    fun renameSession(sessionId: String, newTitle: String) {
        val clean = newTitle.trim().ifEmpty { return }
        val updatedSessions = _ui.value.sessions.map { if (it.id == sessionId) it.copy(title = clean) else it }
        val updatedPinned = _ui.value.pinnedMessages.map { if (it.sessionId == sessionId) it.copy(sessionTitle = clean) else it }
        _ui.update { it.copy(sessions = updatedSessions, pinnedMessages = updatedPinned) }
        persistSessionsAndPinned(updatedSessions, updatedPinned)
    }

    fun deleteSession(sessionId: String) {
        if (_ui.value.chatBusy) return
        val remaining = _ui.value.sessions.filterNot { it.id == sessionId }.ifEmpty {
            listOf(ChatSessionRecord(UUID.randomUUID().toString(), "دردشة 1", System.currentTimeMillis()))
        }
        val nextActive = if (_ui.value.activeSessionId == sessionId) remaining.first() else remaining.first { it.id == _ui.value.activeSessionId }
        val msgs = nextActive.messages.map { ChatMsg(it.id, if (it.isUser) Role.USER else Role.ASSISTANT, it.text, emptyList(), it.createdAt) }
        _ui.update { it.copy(sessions = remaining, activeSessionId = nextActive.id, chat = msgs) }
        persistSessionsAndPinned(remaining, _ui.value.pinnedMessages)
    }

    fun togglePinMessage(msg: ChatMsg, customGroupTitle: String? = null) {
        val existing = _ui.value.pinnedMessages.firstOrNull { it.id == msg.id }
        val updatedPinned = if (existing != null) {
            _ui.value.pinnedMessages.filterNot { it.id == msg.id }
        } else {
            val activeSession = _ui.value.sessions.firstOrNull { it.id == _ui.value.activeSessionId }
            val groupTitle = customGroupTitle?.trim()?.takeIf { it.isNotEmpty() } ?: activeSession?.title ?: "عام"
            val rec = PinnedMessageRecord(
                id = msg.id,
                sessionId = activeSession?.id ?: "general",
                sessionTitle = groupTitle,
                isUser = msg.role == Role.USER,
                text = msg.text,
                pinnedAt = System.currentTimeMillis(),
            )
            listOf(rec) + _ui.value.pinnedMessages
        }
        _ui.update { it.copy(pinnedMessages = updatedPinned) }
        persistSessionsAndPinned(_ui.value.sessions, updatedPinned)
    }

    fun deletePinnedMessage(pinId: String) {
        val updated = _ui.value.pinnedMessages.filterNot { it.id == pinId }
        _ui.update { it.copy(pinnedMessages = updated) }
        persistSessionsAndPinned(_ui.value.sessions, updated)
    }

    fun deletePinnedGroup(groupTitle: String) {
        val updated = _ui.value.pinnedMessages.filterNot { it.sessionTitle == groupTitle }
        _ui.update { it.copy(pinnedMessages = updated) }
        persistSessionsAndPinned(_ui.value.sessions, updated)
    }

    /* ==================== إدارة مفاتيح API والنماذج المحلية ==================== */
    fun addApiKey(name: String, provider: AiProvider, key: String) {
        val cleanKey = key.trim()
        if (cleanKey.isEmpty()) return
        val cleanName = name.trim().ifEmpty { "مفتاح ${settings.state.value.apiKeys.size + 1}" }
        val entry = ApiKeyEntry(name = cleanName, provider = provider, key = cleanKey)
        settings.update { s ->
            s.copy(
                apiKeys = s.apiKeys + entry,
                activeApiKeyId = entry.id,
                activeEngineKind = ActiveEngineKind.CLOUD_API,
            )
        }
        llm.reloadCurrent()
    }

    fun selectApiKey(id: String) {
        settings.update { s ->
            s.copy(activeApiKeyId = id, activeEngineKind = ActiveEngineKind.CLOUD_API)
        }
        llm.reloadCurrent()
    }

    fun deleteApiKey(id: String) {
        settings.update { s ->
            val rem = s.apiKeys.filterNot { it.id == id }
            val nextId = if (s.activeApiKeyId == id) rem.firstOrNull()?.id.orEmpty() else s.activeApiKeyId
            s.copy(apiKeys = rem, activeApiKeyId = nextId)
        }
        llm.reloadCurrent()
    }

    fun importLocalModel(customName: String, uri: Uri, onComplete: (Result<String>) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val res = runCatching {
                val app = getApplication<Application>()
                var origName = "model_${System.currentTimeMillis()}.gguf"
                app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) origName = c.getString(0) ?: origName
                }
                if (!origName.endsWith(".gguf", ignoreCase = true) && !origName.endsWith(".bin", ignoreCase = true)) {
                    origName = "$origName.gguf"
                }
                val id = UUID.randomUUID().toString()
                val dst = File(llm.modelsRoot, "${id}_$origName")
                app.contentResolver.openInputStream(uri)?.use { inp ->
                    dst.outputStream().use { out -> inp.copyTo(out) }
                } ?: error("تعذر قراءة الملف المختار")

                val label = customName.trim().ifEmpty { origName.removeSuffix(".gguf").removeSuffix(".GGUF") }
                val entry = LocalModelEntry(id = id, name = label, fileName = origName, modelPath = dst.absolutePath)
                settings.update { s ->
                    s.copy(
                        localModels = s.localModels + entry,
                        activeLocalModelId = entry.id,
                        activeEngineKind = ActiveEngineKind.LOCAL_MODEL,
                    )
                }
                llm.reloadCurrent()
                label
            }
            withContext(Dispatchers.Main) { onComplete(res) }
        }
    }

    fun selectLocalModel(id: String) {
        settings.update { s ->
            s.copy(activeLocalModelId = id, activeEngineKind = ActiveEngineKind.LOCAL_MODEL)
        }
        llm.reloadCurrent()
    }

    fun deleteLocalModel(id: String) {
        val target = settings.state.value.localModels.firstOrNull { it.id == id }
        if (target != null) {
            runCatching { File(target.modelPath).delete() }
        }
        settings.update { s ->
            val rem = s.localModels.filterNot { it.id == id }
            val nextId = if (s.activeLocalModelId == id) rem.firstOrNull()?.id.orEmpty() else s.activeLocalModelId
            val nextKind = if (rem.isEmpty() && s.activeEngineKind == ActiveEngineKind.LOCAL_MODEL) {
                ActiveEngineKind.CLOUD_API
            } else s.activeEngineKind
            s.copy(localModels = rem, activeLocalModelId = nextId, activeEngineKind = nextKind)
        }
        llm.reloadCurrent()
    }

    fun setTrial(on: Boolean) {
        settings.update { it.copy(trialMode = on) }
        _ui.update { it.copy(trialMode = on) }
    }

    fun setDarkMode(on: Boolean) {
        settings.update { it.copy(darkMode = on) }
        _ui.update { it.copy(darkMode = on) }
    }

    fun setModel(id: ModelId) {
        settings.update { it.copy(model = id) }
        _ui.update { it.copy(model = id) }
    }

    fun setChatMode(mode: ChatMode) {
        _ui.update { it.copy(chatMode = mode) }
    }

    private fun onTransfer(files: List<File>, waText: String, chat: String?) {
        if (job?.isActive == true) {
            files.firstOrNull()?.parentFile?.deleteRecursively()
            _ui.update { it.copy(lastResult = "⏳ توجد عملية قيد التنفيذ، انتظر انتهاءها") }
            return
        }
        job = viewModelScope.launch {
            val text = waText.trim().ifEmpty { readClipboard() }
            val outcome = pipeline.run(IncomingPost(chat, files, text), _ui.value.trialMode)
            files.firstOrNull()?.parentFile?.deleteRecursively()
            _ui.update {
                it.copy(
                    busy = null,
                    lastResult = when (outcome) {
                        is Outcome.Published -> "✅ نُشر في «${outcome.category.ar}»"
                        is Outcome.Halted -> "⛔ توقف: ${outcome.reason}"
                        Outcome.Cancelled -> "تم الإلغاء"
                        is Outcome.Failed -> "⚠️ ${outcome.message}"
                    }
                )
            }
        }
    }

    private fun readClipboard(): String {
        val cm = getApplication<Application>().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        return cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(getApplication())?.toString().orEmpty()
    }

    override fun progress(msg: String?) = _ui.update { it.copy(busy = msg) }

    private suspend fun <T> ask(make: (CompletableDeferred<T>) -> Prompt): T {
        val d = CompletableDeferred<T>()
        _ui.update { it.copy(prompt = make(d)) }
        return try { d.await() } finally { _ui.update { it.copy(prompt = null) } }
    }

    override suspend fun askWatermark(name: String) = ask<WatermarkDecision> { Prompt.Watermark(name, it) }
    override suspend fun clarify(question: String, options: List<String>, allowFreeText: Boolean) =
        ask<String?> { Prompt.Clarify(question, options, allowFreeText, it) }
    override suspend fun review(draft: ReviewDraft) = ask<ReviewDecision> { Prompt.Review(draft, it) }
    override suspend fun confirmAutoSend(draft: ReviewDraft, seconds: Int) =
        ask<ReviewDecision> { Prompt.AutoCountdown(draft, seconds, it) }

    fun sendChat(text: String, uris: List<Uri>) {
        if (_ui.value.chatBusy || (text.isBlank() && uris.isEmpty())) return
        viewModelScope.launch(Dispatchers.Default) {
            _ui.update { it.copy(chatBusy = true) }
            try {
                // نفكّ أول مرفق فقط (صورة واحدة أو فيديو واحد) ليراه النموذج؛ بقية الملفات لا تُحمَّل في الذاكرة إطلاقاً.
                val canSee = llm.canSeeImages()
                val images = if (canSee) {
                    uris.firstOrNull()?.let { runCatching { loadForChat(it) }.getOrDefault(emptyList()) }.orEmpty().take(MAX_AI_FRAMES)
                } else emptyList()

                val userMsg = ChatMsg(
                    role = Role.USER, text = text,
                    thumbs = images.map { BitmapUtils.scaleToMax(it, 160) }, attached = uris.size,
                )
                val placeholder = ChatMsg(role = Role.ASSISTANT, text = "")
                syncCurrentChatToSession(_ui.value.chat + userMsg + placeholder)

                val trimmedText = text.trim()
                val startsWithProductKeyword = trimmedText.startsWith("منتج")
                val effectiveText = if (startsWithProductKeyword) {
                    trimmedText.removePrefix("منتج").trimStart(':', '：', '-', ' ')
                } else {
                    trimmedText
                }
                val useProductMode = (_ui.value.chatMode == ChatMode.PRODUCTS) || startsWithProductKeyword

                val systemPrompt = if (!useProductMode) {
                    rules.generalChatPrompt()
                } else {
                    val parsed = ArabicProductFormatter(rules.lexicon()).parse(effectiveText)
                    val formattedDraft = parsed.render()
                    val routeGuess = RoutingPolicy.decide(VlmResult(), effectiveText, null).category?.ar ?: "تُحدد حسب الصورة/النص"
                    buildString {
                        append(rules.productChatPrompt())
                        if (formattedDraft.isNotBlank()) {
                            append("\n\n[نتيجة محرك التنسيق الآلي لهذه الرسالة حسب متطلبات المتجر]:\n")
                            append(formattedDraft)
                            append("\n[القناة المقترحة]: $routeGuess")
                            if (!parsed.hasAnySizes && parsed.boxItems.isEmpty()) {
                                append("\n[تنبيه]: لا توجد مقاسات في النص؛ نبّهي المستخدمة واسأليها عنها.")
                            }
                            append("\nاعتمدي هذا التنسيق الرسمي في ردكِ.")
                        }
                    }
                }

                // السجل: بدون رسائل الخطأ والرسائل الفارغة، مع حد أقصى، وبدون تكرار نفس الدور (Gemini يرفض ذلك أحياناً).
                val history = _ui.value.chat.dropLast(2)
                    .filter { it.text.isNotBlank() && !it.text.startsWith("⚠️") && it.text != "تمت المعالجة." }
                    .takeLast(MAX_HISTORY_TURNS)
                    .dropWhile { it.role != Role.USER }
                    .map { ChatTurn(it.role, it.text) }
                val note = when {
                    uris.isEmpty() -> ""
                    !canSee -> "[أرفقت المستخدمة ${uris.size} ملف، لكن المحرك المحلي الحالي لا يستطيع رؤية الصور]\n"
                    uris.size > 1 -> "[أرفقت المستخدمة ${uris.size} ملفاً؛ عُرض عليك الأول فقط للتحليل، وبقية الملفات ستُنشر كما هي]\n"
                    else -> ""
                }
                val turns = mergeSameRole(history + ChatTurn(Role.USER, note + effectiveText, images))

                val reply = llm.generate(_ui.value.model, systemPrompt, turns, maxTokens = 2048, temperature = 0.3f) { tok ->
                    _ui.update { s ->
                        val last = s.chat.lastOrNull() ?: return@update s
                        s.copy(chat = s.chat.dropLast(1) + last.copy(text = last.text + tok))
                    }
                }
                // generate يرمي الآن استثناءً واضحاً عند الرد الفارغ، فلا نُظهر ردوداً مزيفة مثل «تمت المعالجة».
                val last = _ui.value.chat.lastOrNull()
                if (last != null) syncCurrentChatToSession(_ui.value.chat.dropLast(1) + last.copy(text = reply))
            } catch (e: Throwable) {
                val err = ChatMsg(role = Role.ASSISTANT, text = "⚠️ ${e.message ?: e.toString()}")
                syncCurrentChatToSession(_ui.value.chat.dropLast(1) + err)
            } finally {
                _ui.update { it.copy(chatBusy = false) }
            }
        }
    }

    private fun mergeSameRole(turns: List<ChatTurn>): List<ChatTurn> {
        val out = ArrayList<ChatTurn>()
        for (t in turns) {
            val prev = out.lastOrNull()
            if (prev != null && prev.role == t.role) {
                out[out.lastIndex] = prev.copy(text = prev.text + "\n" + t.text, images = prev.images + t.images)
            } else out += t
        }
        return out
    }

    fun stopChat() = llm.cancel()

    fun clearChat() {
        if (_ui.value.chatBusy) return
        syncCurrentChatToSession(emptyList())
    }

    private fun loadForChat(uri: Uri): List<Bitmap> {
        val app = getApplication<Application>()
        val mime = app.contentResolver.getType(uri).orEmpty()
        val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: if (mime.startsWith("video")) "mp4" else "jpg"
        val tmp = File(app.cacheDir, "chat_${System.nanoTime()}.$ext")
        app.contentResolver.openInputStream(uri)?.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
        return try {
            if (mime.startsWith("video")) KeyframeExtractor.extract(tmp, maxSide = 1024)
            else listOfNotNull(BitmapUtils.decode(tmp, 1024))
        } finally {
            tmp.delete()
        }
    }
}

/** أقصى عدد إطارات يراها النموذج في الدردشة: صورة واحدة، أو لقطات فيديو واحد (بداية/منتصف/نهاية). */
private const val MAX_AI_FRAMES = 3
private const val MAX_HISTORY_TURNS = 12
