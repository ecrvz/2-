package com.store.autopost.ai

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import com.store.autopost.data.ActiveEngineKind
import com.store.autopost.data.AiProvider
import com.store.autopost.data.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

enum class ModelId(val label: String, val apiModel: String) {
    GEMINI_FLASH("سريع (Flash / Plus)", "gemini-3.8-flash"),
    GEMINI_PRO("دقيق (Pro / Max)", "gemini-3.8-pro");

    companion object {
        val QWEN: ModelId get() = GEMINI_FLASH
        val GEMMA: ModelId get() = GEMINI_PRO
    }
}

enum class Role(val tag: String) { USER("user"), ASSISTANT("model") }
data class ChatTurn(val role: Role, val text: String, val images: List<Bitmap> = emptyList())

private const val GEMINI_MIN_OUTPUT = 2048
private const val GEMINI_MAX_OUTPUT = 8192

class LlmEngine(
    private val context: Context,
    private val settingsProvider: () -> Settings = { Settings() },
) {
    @Volatile var loaded: ModelId? = ModelId.GEMINI_FLASH; private set
    @Volatile var hasVision: Boolean = true; private set
    @Volatile private var activeConn: HttpURLConnection? = null
    @Volatile private var cancelled = false
    @Volatile private var loadedLocalPath: String? = null
    private val resolvedGeminiModels = ConcurrentHashMap<ModelId, String>()

    val modelsRoot: File
        get() = File(context.filesDir, "local_models").apply { mkdirs() }

    private fun currentSettings(): Settings = settingsProvider()

    fun hasApiKey(): Boolean {
        val s = currentSettings()
        return if (s.activeEngineKind == ActiveEngineKind.LOCAL_MODEL) {
            val p = s.activeLocalModel?.modelPath.orEmpty()
            p.isNotBlank() && File(p).exists()
        } else {
            s.activeApiKey?.key?.isNotBlank() == true
        }
    }

    /** النموذج المحلي (llama.cpp) يعمل نصياً فقط في هذا المشروع؛ الصور تُتجاهل في generateLocal. */
    fun canSeeImages(): Boolean = currentSettings().activeEngineKind != ActiveEngineKind.LOCAL_MODEL

    fun filesFor(@Suppress("UNUSED_PARAMETER") id: ModelId): Boolean? =
        if (hasApiKey()) true else null

    fun statusSummary(id: ModelId): String {
        val s = currentSettings()
        return if (s.activeEngineKind == ActiveEngineKind.LOCAL_MODEL) {
            val lm = s.activeLocalModel
            if (lm != null && File(lm.modelPath).exists()) {
                "📱 وضع محلي: ${lm.name}"
            } else {
                "❌ لم يتم تحديد ملف ذكاء اصطناعي محلي في الإعدادات"
            }
        } else {
            val entry = s.activeApiKey
            if (entry != null && entry.key.isNotBlank()) {
                val prov = entry.resolvedProvider()
                val modelLabel = when (prov) {
                    AiProvider.QWEN_ALIBABA -> if (id == ModelId.GEMINI_PRO) "Qwen-Max / VL" else "Qwen-Plus / VL"
                    AiProvider.OPENROUTER -> "OpenRouter (Qwen / Gemini)"
                    else -> resolvedGeminiModels[id] ?: id.apiModel
                }
                "☁️ ${entry.name} (${prov.ar} • $modelLabel)"
            } else {
                "❌ أضيفي مفتاح API في تبويب الإعدادات"
            }
        }
    }

    suspend fun ensureLoaded(id: ModelId) {
        if (!hasApiKey()) {
            error("أضيفي مفتاح API أو اختاري ملفاً محلياً في تبويب الإعدادات أولاً.")
        }
        loaded = id
        hasVision = true
    }

    suspend fun testConnection(model: ModelId = ModelId.GEMINI_FLASH): Result<String> = runCatching {
        val reply = generate(
            model = model,
            system = "أجب بكلمة واحدة فقط: جاهز",
            turns = listOf(ChatTurn(Role.USER, "اختبار الاتصال")),
            maxTokens = 30,
            temperature = 0f,
        )
        reply
    }

    suspend fun generate(
        model: ModelId,
        system: String?,
        turns: List<ChatTurn>,
        maxTokens: Int = 1024,
        temperature: Float = 0.2f,
        grammar: String = "",
        onToken: (String) -> Unit = {},
    ): String = withContext(Dispatchers.IO) {
        cancelled = false
        val s = currentSettings()

        if (s.activeEngineKind == ActiveEngineKind.LOCAL_MODEL) {
            val local = s.activeLocalModel ?: error("لم يتم اختيار أي نموذج محلي في الإعدادات.")
            val file = File(local.modelPath)
            if (!file.exists()) error("ملف النموذج المحلي غير موجود: ${local.fileName}")
            return@withContext generateLocal(file.absolutePath, system, turns, maxTokens, temperature, grammar, onToken)
        }

        val entry = s.activeApiKey ?: error("لا يوجد مفتاح API مفعّل. أضيفي مفتاحاً من تبويب الإعدادات.")
        val key = entry.key.trim()
        if (key.isBlank()) error("المفتاح المحدد فارغ.")

        val reply = when (entry.resolvedProvider()) {
            AiProvider.QWEN_ALIBABA -> generateAlibabaQwen(key, model, system, turns, maxTokens, temperature, grammar.isNotBlank())
            AiProvider.OPENROUTER -> generateOpenRouter(key, model, system, turns, maxTokens, temperature, grammar.isNotBlank())
            else -> generateGemini(key, model, system, turns, maxTokens, temperature, grammar.isNotBlank())
        }

        if (reply.isNotEmpty()) {
            onToken(reply)
        }
        reply
    }

    private fun generateAlibabaQwen(
        key: String,
        model: ModelId,
        system: String?,
        turns: List<ChatTurn>,
        maxTokens: Int,
        temperature: Float,
        forceJson: Boolean,
    ): String {
        val hasImages = turns.any { it.images.isNotEmpty() }
        val modelName = when {
            hasImages && model == ModelId.GEMINI_PRO -> "qwen-vl-max"
            hasImages -> "qwen-vl-plus"
            model == ModelId.GEMINI_PRO -> "qwen-max"
            else -> "qwen-plus"
        }
        val payload = buildOpenAiCompatibleJson(modelName, system, turns, maxTokens, temperature, forceJson)
        val endpoints = listOf(
            "https://dashscope-intl.aliyuncs.com/compatible-mode/v1/chat/completions",
            "https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions"
        )

        var lastErr = "تعذر الاتصال بخادم Alibaba Qwen."
        for (ep in endpoints) {
            val (code, body) = postJson(ep, payload, mapOf("Authorization" to "Bearer $key"))
            if (code in 200..299) {
                return extractOpenAiReply(body)
            }
            val msg = runCatching {
                JSONObject(body).optJSONObject("error")?.optString("message").orEmpty()
            }.getOrDefault("")
            lastErr = when {
                code == 401 -> "مفتاح Qwen غير مقبول (401): تأكدي من نسخه كاملاً بدون مسافات من لوحة Alibaba Cloud Model Studio (منطقة سنغافورة الدولية)."
                msg.isNotBlank() -> "خطأ من Qwen ($code): $msg"
                else -> "فشل الاتصال بـ Qwen ($code)"
            }
            if (code != 401 && !msg.contains("InvalidApiKey", ignoreCase = true)) {
                break
            }
        }
        error(lastErr)
    }

    private fun generateOpenRouter(
        key: String,
        model: ModelId,
        system: String?,
        turns: List<ChatTurn>,
        maxTokens: Int,
        temperature: Float,
        forceJson: Boolean,
    ): String {
        val hasImages = turns.any { it.images.isNotEmpty() }
        val modelName = when {
            hasImages -> "qwen/qwen-2.5-vl-72b-instruct"
            model == ModelId.GEMINI_PRO -> "qwen/qwen-max"
            else -> "qwen/qwen-plus"
        }
        val payload = buildOpenAiCompatibleJson(modelName, system, turns, maxTokens, temperature, forceJson)
        val headers = mapOf(
            "Authorization" to "Bearer $key",
            "HTTP-Referer" to "https://storeautopost.app",
            "X-Title" to "StoreAutoPost"
        )
        val (code, body) = postJson("https://openrouter.ai/api/v1/chat/completions", payload, headers)
        if (code in 200..299) {
            return extractOpenAiReply(body)
        }
        val msg = runCatching { JSONObject(body).optJSONObject("error")?.optString("message").orEmpty() }.getOrDefault("")
        error(if (msg.isNotBlank()) "خطأ من OpenRouter ($code): $msg" else "فشل الاتصال بـ OpenRouter ($code)")
    }

    private fun generateGemini(
        key: String,
        model: ModelId,
        system: String?,
        turns: List<ChatTurn>,
        maxTokens: Int,
        temperature: Float,
        forceJson: Boolean,
    ): String {
        val primary = resolvedGeminiModels[model] ?: model.apiModel
        val candidates = LinkedHashSet<String>().apply {
            add(primary)
            discoverGeminiModels(key, wantPro = (model == ModelId.GEMINI_PRO)).forEach { add(it) }
        }.take(3)

        var lastError = "تعذر الاتصال بخدمة Gemini."
        for (candidate in candidates) {
            if (cancelled) error("تم إيقاف الطلب.")
            val url = "https://generativelanguage.googleapis.com/v1beta/models/$candidate:generateContent?key=$key"

            // نماذج Gemini الحديثة "تفكّر" قبل الرد، وتُحسب رموز التفكير ضمن maxOutputTokens؛
            // لذلك السقف الصغير (220 / 1024) كان يستهلكه التفكير فيرجع الرد فارغاً. نرفع السقف (لا يُحاسَب إلا على ما يُولَّد فعلاً).
            var budget = maxOf(maxTokens, GEMINI_MIN_OUTPUT)
            var attempt = 0
            while (true) {
                val payload = buildGeminiJson(system, turns, budget, temperature, forceJson)
                val (code, body) = postJson(url, payload, emptyMap())
                if (code in 200..299) {
                    val parsed = parseGeminiReply(body)
                    if (parsed.text.isNotBlank()) {
                        resolvedGeminiModels[model] = candidate
                        return parsed.text
                    }
                    if (parsed.finishReason == "MAX_TOKENS" && attempt == 0 && budget < GEMINI_MAX_OUTPUT) {
                        attempt++
                        budget = (budget * 4).coerceAtMost(GEMINI_MAX_OUTPUT)
                        continue
                    }
                    // رد 200 لكن بلا نص: نُظهر السبب الحقيقي بدل أن نُظهر رداً مزيفاً للمستخدم
                    resolvedGeminiModels[model] = candidate
                    error(parsed.emptyReason(candidate))
                }
                val apiErr = runCatching {
                    JSONObject(body).optJSONObject("error")?.optString("message").orEmpty()
                }.getOrDefault("")
                if (code == 400 && apiErr.contains("API_KEY", ignoreCase = true)) {
                    error("مفتاح Gemini غير صالح، تأكدي من نسخه كاملاً أو اختاري مزود Qwen إذا كان المفتاح يبدأ بـ sk-")
                }
                if (code == 429 && apiErr.contains("limit: 0", ignoreCase = true)) {
                    lastError = "نموذج ($candidate) غير مجاني في حسابكِ (limit: 0)، جاري التحويل لـ Flash..."
                    break
                }
                lastError = if (apiErr.isNotBlank()) "خطأ من Gemini ($candidate): ${apiErr.take(180)}" else "خطأ من Gemini ($code)"
                break
            }
        }
        error(lastError)
    }

    private fun discoverGeminiModels(key: String, wantPro: Boolean): List<String> = runCatching {
        val conn = (URL("https://generativelanguage.googleapis.com/v1beta/models?key=$key").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 15_000
        }
        val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        conn.disconnect()
        val arr = JSONObject(body).optJSONArray("models") ?: return emptyList()
        val excluded = listOf("embedding", "imagen", "veo", "tts", "aqa", "robotics", "thinking", "computer-use")
        val list = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val m = arr.getJSONObject(i)
            if (!m.optJSONArray("supportedGenerationMethods")?.toString().orEmpty().contains("generateContent")) continue
            val name = m.optString("name").removePrefix("models/")
            val lower = name.lowercase()
            if (lower.startsWith("gemini-") && excluded.none { lower.contains(it) }) list.add(name)
        }
        // lite أضعف بكثير؛ نضعه في آخر القائمة بدل أن يفوز بالترتيب الأبجدي
        fun List<String>.liteLast() = filterNot { it.contains("lite", true) } + filter { it.contains("lite", true) }
        val sorted = list.sortedDescending()
        val pro = sorted.filter { it.contains("pro", true) }.liteLast()
        val flash = sorted.filter { it.contains("flash", true) }.liteLast()
        if (wantPro) pro + flash else flash + sorted.filterNot { it.contains("flash", true) }.liteLast()
    }.getOrDefault(emptyList())

    private fun generateLocal(
        modelPath: String,
        system: String?,
        turns: List<ChatTurn>,
        maxTokens: Int,
        temperature: Float,
        grammar: String,
        onToken: (String) -> Unit,
    ): String {
        if (loadedLocalPath != modelPath) {
            val threads = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(2, 6)
            val ok = NativeLlama.nativeLoad(modelPath.toByteArray(Charsets.UTF_8), ByteArray(0), 2048, threads)
            if (!ok) error("تعذر تحميل الملف المحلي. تأكدي أنه بصيغة GGUF سليمة.")
            loadedLocalPath = modelPath
        }
        val prompt = buildString {
            if (!system.isNullOrBlank()) {
                append("<|im_start|>system\n").append(system.trim()).append("<|im_end|>\n")
            }
            for (t in turns) {
                val roleName = if (t.role == Role.USER) "user" else "assistant"
                append("<|im_start|>").append(roleName).append("\n").append(t.text).append("<|im_end|>\n")
            }
            append("<|im_start|>assistant\n")
        }
        val outBytes = NativeLlama.nativeGenerate(
            prompt.toByteArray(Charsets.UTF_8),
            emptyArray(),
            IntArray(0),
            IntArray(0),
            maxTokens.coerceIn(64, 1024),
            temperature,
            grammar.toByteArray(Charsets.UTF_8),
            object : NativeLlama.TokenSink {
                override fun onToken(bytes: ByteArray) {
                    val piece = String(bytes, Charsets.UTF_8)
                    if (piece.isNotEmpty()) onToken(piece)
                }
            }
        )
        return String(outBytes, Charsets.UTF_8).trim()
    }

    private fun postJson(endpoint: String, payload: JSONObject, extraHeaders: Map<String, String>): Pair<Int, String> {
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 25_000
            readTimeout = 90_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            extraHeaders.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        activeConn = conn
        return try {
            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            code to body
        } catch (_: SocketTimeoutException) {
            408 to """{"error":{"message":"انتهت مهلة الاتصال بالخادم، حاولي مجدداً."}}"""
        } finally {
            activeConn = null
            runCatching { conn.disconnect() }
        }
    }

    private fun buildOpenAiCompatibleJson(
        modelName: String,
        system: String?,
        turns: List<ChatTurn>,
        maxTokens: Int,
        temperature: Float,
        forceJson: Boolean,
    ): JSONObject {
        val messages = JSONArray()
        if (!system.isNullOrBlank()) {
            messages.put(JSONObject().put("role", "system").put("content", system))
        }
        for (turn in turns) {
            val role = if (turn.role == Role.USER) "user" else "assistant"
            val text = turn.text.ifBlank { if (turn.images.isNotEmpty()) "حلل هذه الصورة بدقة" else "" }
            if (turn.images.isEmpty()) {
                if (text.isNotEmpty()) messages.put(JSONObject().put("role", role).put("content", text))
            } else {
                val contentArr = JSONArray()
                for (bmp in turn.images) {
                    val dataUrl = "data:image/jpeg;base64,${bitmapToBase64Jpeg(bmp)}"
                    contentArr.put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", dataUrl)))
                }
                if (text.isNotEmpty()) {
                    contentArr.put(JSONObject().put("type", "text").put("text", text))
                }
                messages.put(JSONObject().put("role", role).put("content", contentArr))
            }
        }
        return JSONObject().apply {
            put("model", modelName)
            put("messages", messages)
            put("temperature", temperature.toDouble())
            put("max_tokens", maxTokens.coerceIn(64, 4096))
            if (forceJson) {
                put("response_format", JSONObject().put("type", "json_object"))
            }
        }
    }

    private fun buildGeminiJson(
        system: String?,
        turns: List<ChatTurn>,
        maxTokens: Int,
        temperature: Float,
        forceJson: Boolean,
    ): JSONObject {
        val root = JSONObject()
        if (!system.isNullOrBlank()) {
            root.put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
        }
        val contents = JSONArray()
        for (turn in turns) {
            val parts = JSONArray()
            for (bmp in turn.images) {
                parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", bitmapToBase64Jpeg(bmp))))
            }
            val cleanText = turn.text.ifBlank { if (turn.images.isNotEmpty()) "حلل هذه الصورة" else "" }
            if (cleanText.isNotEmpty()) parts.put(JSONObject().put("text", cleanText))
            if (parts.length() > 0) {
                contents.put(JSONObject().put("role", if (turn.role == Role.USER) "user" else "model").put("parts", parts))
            }
        }
        root.put("contents", contents)
        root.put("generationConfig", JSONObject().apply {
            put("temperature", temperature.toDouble())
            put("maxOutputTokens", maxTokens.coerceIn(64, 8192))
            if (forceJson) put("responseMimeType", "application/json")
        })
        return root
    }

    private fun extractOpenAiReply(rawJson: String): String {
        val choices = JSONObject(rawJson).optJSONArray("choices")
        if (choices == null || choices.length() == 0) error("أرجع الخادم رداً بدون choices.")
        val first = choices.getJSONObject(0)
        val text = first.optJSONObject("message")?.optString("content", "").orEmpty().trim()
        if (text.isBlank()) error("أرجع النموذج رداً فارغاً (finish_reason=${first.optString("finish_reason", "؟")}).")
        return text
    }

    private data class GeminiParsed(val text: String, val finishReason: String, val blockReason: String) {
        fun emptyReason(model: String): String = when {
            blockReason.isNotBlank() -> "حجب Gemini الطلب ($blockReason). جرّبي صياغة أخرى أو صورة أخرى."
            finishReason == "MAX_TOKENS" -> "انتهى حد الرموز قبل أن يكتب Gemini ($model) أي رد. جرّبي نموذج Pro أو أعيدي المحاولة."
            finishReason == "SAFETY" || finishReason == "PROHIBITED_CONTENT" -> "حجب Gemini الرد لأسباب أمان ($finishReason)."
            finishReason.isNotBlank() -> "أرجع Gemini ($model) رداً فارغاً (finishReason=$finishReason)."
            else -> "أرجع Gemini ($model) رداً فارغاً بدون سبب."
        }
    }

    private fun parseGeminiReply(rawJson: String): GeminiParsed {
        val root = JSONObject(rawJson)
        val block = root.optJSONObject("promptFeedback")?.optString("blockReason").orEmpty()
        val candidates = root.optJSONArray("candidates")
        if (candidates == null || candidates.length() == 0) return GeminiParsed("", "", block)
        val cand = candidates.getJSONObject(0)
        val finish = cand.optString("finishReason", "")
        val parts = cand.optJSONObject("content")?.optJSONArray("parts")
        val text = buildString {
            if (parts != null) for (i in 0 until parts.length()) {
                val p = parts.getJSONObject(i)
                if (!p.optBoolean("thought", false)) append(p.optString("text", ""))
            }
        }.trim()
        return GeminiParsed(text, finish, block)
    }

    private fun bitmapToBase64Jpeg(bmp: Bitmap): String {
        val baos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 85, baos)
        return Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
    }

    fun reloadCurrent() {
        loaded = null
        loadedLocalPath = null
        resolvedGeminiModels.clear()
        runCatching { NativeLlama.nativeUnload() }
    }

    fun cancel() {
        cancelled = true
        runCatching { activeConn?.disconnect() }
        runCatching { NativeLlama.nativeCancel() }
    }
}
