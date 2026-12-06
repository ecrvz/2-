package com.store.autopost.pipeline

import android.content.Context
import android.graphics.Bitmap
import com.store.autopost.ai.ChatTurn
import com.store.autopost.ai.LlmEngine
import com.store.autopost.ai.LlmFieldExtractor
import com.store.autopost.ai.Role
import com.store.autopost.ai.RoutingPolicy
import com.store.autopost.ai.VisualClassifier
import com.store.autopost.ai.VlmResult
import com.store.autopost.ai.jsonObjectOf
import com.store.autopost.core.Category
import com.store.autopost.data.RuleKind
import com.store.autopost.data.RulesStore
import com.store.autopost.data.SettingsStore
import com.store.autopost.media.BitmapUtils
import com.store.autopost.media.KeyframeExtractor
import com.store.autopost.media.VideoMuter
import com.store.autopost.media.WatermarkScanner
import com.store.autopost.telegram.PublishException
import com.store.autopost.telegram.TelegramPublisher
import com.store.autopost.text.ArabicProductFormatter
import com.store.autopost.text.HybridFormatter
import com.store.autopost.text.ParsedProduct
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

class PostPipeline(
    private val ctx: Context,
    private val llm: LlmEngine,
    private val rules: RulesStore,
    private val settings: SettingsStore,
    private val ui: UserInteraction,
    private val history: EphemeralHistoryStore? = null,
) {
    private val scanner = WatermarkScanner()
    private val classifier = VisualClassifier(llm)
    private val formatter = HybridFormatter({ rules.lexicon() }, LlmFieldExtractor(llm) { rules.promptRules() })

    suspend fun run(post: IncomingPost, trial: Boolean): Outcome = withContext(Dispatchers.Default) {
        val work = File(ctx.cacheDir, "work/${System.currentTimeMillis()}").apply { mkdirs() }
        try { runInner(post, trial, work) }
        catch (e: CancellationException) { throw e }
        catch (e: PublishException) { Outcome.Failed(e.message ?: "فشل النشر") }
        catch (e: Throwable) { Outcome.Failed(e.message ?: e.toString()) }
        finally { ui.progress(null); work.deleteRecursively() }
    }

    private suspend fun runInner(post: IncomingPost, trial: Boolean, work: File): Outcome {
        val s = settings.state.value
        history?.updateRetentionHours(s.historyRetentionHours)

        if (s.botToken.isBlank()) return Outcome.Failed("أدخل توكن بوت تيليجرام في الإعدادات أولاً")
        if (post.files.isEmpty()) return Outcome.Failed("لا توجد وسائط في التحديد")

        // 1. كتم صوت الفيديوهات
        ui.progress("كتم صوت الفيديوهات…")
        val photos = post.files.filter { !it.isVideo() }
        val mutedBySource = linkedMapOf<File, File>()
        post.files.filter { it.isVideo() }.forEachIndexed { idx, src ->
            val dst = File(work, "muted_${idx}_${src.nameWithoutExtension}.mp4")
            VideoMuter.mute(src, dst)
            mutedBySource[src] = dst
        }
        val muted = mutedBySource.values.toList()

        // 2. فحص OCR محلي متتابع لكل الصور/الفيديوهات (مجاني ويحرر الذاكرة فوراً)
        ui.progress("فحص المعرّفات والأرقام في الوسائط…")
        val ocrHits = scanAllMediaSequentially(post.files, mutedBySource)
        val ocrMarks = ocrHits.map { it.display to it.key }
        checkWatermarks(ocrMarks)?.let { return it }

        // 3. تحليل بصري بالذكاء الاصطناعي لوسيط واحد ممثل فقط (صورة واحدة أو فيديو واحد)
        ui.progress("تحليل عيّنة واحدة بالذكاء الاصطناعي…")
        val sample = pickAnalysisSample(photos, muted)
        var aiNote: String? = null
        var vlm = VlmResult()
        when {
            sample.isEmpty() -> aiNote = "تعذّرت قراءة الصورة/الفيديو للتحليل"
            !llm.hasApiKey() -> aiNote = "لا يوجد مفتاح API مفعّل"
            !llm.canSeeImages() -> aiNote = "المحرك المحلي نصّي فقط (استخدمي Gemini أو Qwen لتحليل الصور)"
            else -> {
                val img = analysisImage(sample)
                try {
                    val r = classifier.analyse(img, post.rawText, rules.promptRules())
                    if (r != null) vlm = r else aiNote = "رد النموذج لم يكن JSON صالحاً"
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    aiNote = e.message ?: e.toString()
                } finally {
                    if (!img.isRecycled) img.recycle()
                    sample.forEach { if (!it.isRecycled) it.recycle() }
                }
            }
        }

        val vlmMarks = vlm.watermarks.map { it.trim() }.filter { it.isNotEmpty() }
            .map { it to WatermarkScanner.key(it) }.filter { it.second.length >= 3 && it.second !in NOISE }
        checkWatermarks(vlmMarks)?.let { return it }

        val seenMarks = (ocrMarks + vlmMarks).distinctBy { it.second }.map { it.first }
        val analysisNote = buildString {
            val total = photos.size + muted.size
            val what = if (photos.isNotEmpty()) "صورة واحدة" else "فيديو واحد"
            append("🔍 حُلّل $what بالذكاء الاصطناعي من أصل $total وسائط. ")
            when {
                seenMarks.isNotEmpty() -> append("ظهر حساب/معرّف: ${seenMarks.joinToString("، ")} (مصنع محفوظ).")
                vlm.merchantAccountVisible == true -> append("⚠️ تنبيه: رصد الذكاء الاصطناعي وجود حساب للتاجر في الصورة.")
                vlm.merchantAccountVisible == false -> append("✅ لم يظهر حساب للتاجر.")
                else -> append("لم يظهر حساب نصي واضح للتاجر.")
            }
            aiNote?.let { append("\n⚠️ ملاحظة التحليل: $it") }
        }

        // 4. تنسيق النص وترجمة الكلمات التركية غير المعروفة تلقائياً عبر الذكاء الاصطناعي
        ui.progress("تنسيق النص وترجمة المصطلحات التركية…")
        val fr = formatter.format(post.rawText)
        var parsed = fr.parsed
        val unknownWords = (fr.questions + parsed.unresolved + parsed.fabricUnresolved).distinct()
        if (unknownWords.isNotEmpty() && llm.hasApiKey()) {
            parsed = autoTranslateUnknownWords(unknownWords, post.rawText, parsed)
        }
        if (parsed.productTypeAr == null) {
            for (word in parsed.unresolved.take(2)) {
                parsed = askAboutWord(word, parsed)
            }
        }

        // 5. تحديد القناة
        val fingerprint = "${parsed.productTypeAr.orEmpty()}|${parsed.brandEn.orEmpty()}"
        val decision = RoutingPolicy.decide(vlm, post.rawText, rules.hintFor(fingerprint))
        var category = decision.category
        if (decision.needsUser) {
            val ans = ui.clarify(
                "لم أتمكن من تحديد القناة بثقة. اختر القناة المناسبة:" + (aiNote?.let { "\n(السبب: $it)" } ?: ""),
                decision.candidates.map { it.ar },
                false
            )
            category = Category.entries.firstOrNull { it.ar == ans } ?: return Outcome.Cancelled
            if (fingerprint != "|") rules.learnHint(fingerprint, category)
        }
        var finalCategory = category ?: return Outcome.Halted("تعذر تحديد القناة")

        // 6. التحقق من المقاسات
        if (!parsed.hasAnySizes && parsed.boxItems.isEmpty() && finalCategory != Category.MAKEUP_GIFTS) {
            ui.progress(null)
            val sizeChoice = ui.clarify(
                "⚠️ هذه الرسالة لا تحتوي على مقاسات. ماذا تفضلين قبل النشر؟",
                listOf(
                    "إضافة: 📏 المقاسات موضحة على الصورة",
                    "إضافة: Free Size",
                    "كتابة المقاسات يدوياً الآن",
                    "متابعة النشر بدون سطر مقاسات"
                ),
                false
            ) ?: return Outcome.Cancelled

            parsed = when (sizeChoice) {
                "إضافة: 📏 المقاسات موضحة على الصورة" -> parsed.copy(sizesOnImage = true)
                "إضافة: Free Size" -> parsed.copy(standardSizes = listOf("Free Size"))
                "كتابة المقاسات يدوياً الآن" -> {
                    val manual = ui.clarify("اكتبي المقاسات (مثال: 38 40 42 أو M L XL):", emptyList(), true)?.trim()
                    if (!manual.isNullOrEmpty()) {
                        val parts = manual.split(' ', ',', '،', '•', '-', '/').map { it.trim() }.filter { it.isNotEmpty() }
                        parsed.copy(standardSizes = if (parts.isNotEmpty()) parts else listOf(manual))
                    } else parsed
                }
                else -> parsed
            }
        }

        var finalText = parsed.render()

        // 7. وضع الفترة التجريبية أو العد التنازلي الذكي
        ui.progress(null)
        val thumbs = photos.mapNotNull { BitmapUtils.decode(it, 240) }.map { ReviewThumb(it, false) } +
            muted.map { ReviewThumb(KeyframeExtractor.thumb(it), true) }
        val isDup = history?.isDuplicate(finalText) == true
        val draft = ReviewDraft(finalCategory, thumbs, finalText, isDuplicate = isDup, note = analysisNote)

        if (trial) {
            when (val d = ui.review(draft)) {
                is ReviewDecision.Approve -> { finalCategory = d.category; finalText = d.text }
                ReviewDecision.Cancel -> {
                    history?.addEntry(post.rawText, finalText, finalCategory, status = "أُلغي في المراجعة")
                    return Outcome.Cancelled
                }
            }
        } else if (s.autoSendDelaySec > 0) {
            when (val d = ui.confirmAutoSend(draft, s.autoSendDelaySec)) {
                is ReviewDecision.Approve -> { finalCategory = d.category; finalText = d.text }
                ReviewDecision.Cancel -> {
                    history?.addEntry(post.rawText, finalText, finalCategory, status = "أُلغي أثناء العد التنازلي")
                    return Outcome.Cancelled
                }
            }
        }

        // 8. النشر في تيليجرام (يُقسم تلقائياً لألبومات من 10 عند تجاوز 10 وسائط)
        val chatId = s.channels[finalCategory]?.takeIf { it.isNotBlank() }
            ?: return Outcome.Failed("لم يُضبط معرّف قناة «${finalCategory.ar}» في الإعدادات")
        ui.progress("النشر على تيليجرام…")
        val msgIds = TelegramPublisher(s.botToken).publish(chatId, photos, muted, finalText)
        history?.addEntry(post.rawText, finalText, finalCategory, status = "تم النشر")
        return Outcome.Published(finalCategory, msgIds)
    }

    private suspend fun scanAllMediaSequentially(
        files: List<File>,
        mutedBySource: Map<File, File>,
    ): List<WatermarkScanner.Hit> {
        val found = LinkedHashMap<String, WatermarkScanner.Hit>()
        for (src in files) {
            val frames = if (src.isVideo()) {
                runCatching { KeyframeExtractor.extract(mutedBySource[src] ?: src, ANALYSIS_SIDE) }.getOrDefault(emptyList())
            } else {
                listOfNotNull(BitmapUtils.decode(src, ANALYSIS_SIDE))
            }
            try {
                scanner.scan(frames).forEach { hit -> found.putIfAbsent(hit.key, hit) }
            } finally {
                frames.forEach { if (!it.isRecycled) it.recycle() }
            }
        }
        return found.values.toList()
    }

    private suspend fun autoTranslateUnknownWords(words: List<String>, rawText: String, current: ParsedProduct): ParsedProduct {
        val sys = """
            أنت مترجم خبير في تجارة الملابس التركية والعالمية.
            حلل الكلمات المطلوبة في سياق رسالة المورّد، وحدد لكل كلمة:
            - kind: اختر واحداً فقط من: FABRIC (نوع قماش)، PRODUCT_TYPE (نوع منتج)، BRAND (ماركة عالمية)، EXTRA (وصف إضافي مثل قطعتين أو مبطن)، IGNORED (كلمة ترويجية أو غير مهمة).
            - meaning: الترجمة العربية الدقيقة (أو الاسم الإنجليزي إذا كانت BRAND).
            أعد الإجابة بصيغة JSON فقط بهذا الشكل:
            {"items":[{"word":"...","kind":"...","meaning":"..."}]}
        """.trimIndent()
        val userPrompt = "النص الكامل:\n$rawText\n\nالكلمات المطلوب ترجمتها:\n${words.joinToString(", ")}"

        val jsonStr = runCatching {
            llm.generate(settings.state.value.model, sys, listOf(ChatTurn(Role.USER, userPrompt)), maxTokens = 600, temperature = 0f, grammar = "json")
        }.getOrNull() ?: return current

        runCatching {
            val cleanJson = jsonObjectOf(jsonStr)
            val arr = JSONObject(cleanJson).optJSONArray("items") ?: return current
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val w = obj.optString("word").trim()
                val kindStr = obj.optString("kind").trim().uppercase()
                val meaning = obj.optString("meaning").trim()
                if (w.isEmpty()) continue
                when (kindStr) {
                    "BRAND" -> if (meaning.isNotEmpty()) rules.learn(RuleKind.BRAND, w, meaning, "ترجمة تلقائية عبر AI")
                    "PRODUCT_TYPE" -> if (meaning.isNotEmpty()) rules.learn(RuleKind.PRODUCT_TYPE, w, meaning, "ترجمة تلقائية عبر AI")
                    "FABRIC" -> if (meaning.isNotEmpty()) rules.learn(RuleKind.FABRIC, w, meaning, "ترجمة تلقائية عبر AI")
                    "EXTRA" -> if (meaning.isNotEmpty()) rules.learn(RuleKind.EXTRA, w, meaning, "ترجمة تلقائية عبر AI")
                    else -> rules.learn(RuleKind.IGNORED, w, "", "تجاهل تلقائي عبر AI")
                }
            }
        }

        val reparsed = ArabicProductFormatter(rules.lexicon()).parse(rawText)
        return reparsed.copy(
            productTypeAr = reparsed.productTypeAr ?: current.productTypeAr,
            brandEn = reparsed.brandEn ?: current.brandEn,
            fabricAr = reparsed.fabricAr ?: current.fabricAr,
        )
    }

    private suspend fun checkWatermarks(items: List<Pair<String, String>>): Outcome.Halted? {
        for ((display, key) in items.distinctBy { it.second }) {
            if (key.isBlank() || rules.isFactory(key)) continue
            when (ui.askWatermark(display)) {
                WatermarkDecision.SaveFactory -> rules.addFactory(display)
                WatermarkDecision.External -> return Outcome.Halted("حساب خارجي على الوسائط: $display")
            }
        }
        return null
    }

    private suspend fun askAboutWord(word: String, p: ParsedProduct): ParsedProduct {
        var out = p
        val options = listOf("نوع منتج", "نوع قماش", "اسم ماركة", "وصف إضافي", "تجاهل دائماً", "تجاهل هذه المرة")
        when (ui.clarify("ما هي الكلمة «$word» في رسالة المورّد؟", options, false)) {
            "اسم ماركة" -> {
                val en = HybridFormatter.enforceEnglishBrand(word.replaceFirstChar { it.uppercase() })
                    ?: ui.clarify("اكتبي اسم الماركة بالحروف الإنجليزية:", emptyList(), true)?.let { HybridFormatter.enforceEnglishBrand(it) }
                if (en != null) {
                    if (out.brandEn == null) out = out.copy(brandEn = en)
                    rules.learn(RuleKind.BRAND, word, en, "حُفظ من سؤال توضيحي")
                }
            }
            "نوع منتج" -> {
                ui.clarify("اكتبي نوع المنتج بالعربية للكلمة «$word»:", emptyList(), true)?.trim()?.takeIf { it.isNotEmpty() }?.let { t ->
                    if (out.productTypeAr == null) out = out.copy(productTypeAr = t)
                    rules.learn(RuleKind.PRODUCT_TYPE, word, t, "حُفظ من سؤال توضيحي")
                }
            }
            "نوع قماش" -> {
                ui.clarify("اكتبي اسم القماش بالعربية للكلمة «$word»:", emptyList(), true)?.trim()?.takeIf { it.isNotEmpty() }?.let { f ->
                    val merged = listOfNotNull(out.fabricAr, f).joinToString("، ")
                    out = out.copy(fabricAr = merged)
                    rules.learn(RuleKind.FABRIC, word, f, "حُفظ من سؤال توضيحي")
                }
            }
            "وصف إضافي" -> {
                ui.clarify("اكتبي الوصف بالعربية للكلمة «$word»:", emptyList(), true)?.trim()?.takeIf { it.isNotEmpty() }?.let { ex ->
                    out = out.copy(extrasAr = (out.extrasAr + ex).distinct())
                    rules.learn(RuleKind.EXTRA, word, ex, "حُفظ من سؤال توضيحي")
                }
            }
            "تجاهل دائماً" -> {
                rules.learn(RuleKind.IGNORED, word, "", "كلمة متجاهلة دائماً")
            }
        }
        return out
    }

    /** أول صورة قابلة للقراءة، وإلا لقطات (بداية/منتصف/نهاية) أول فيديو قابل للقراءة. */
    private fun pickAnalysisSample(photos: List<File>, videos: List<File>): List<Bitmap> {
        for (f in photos) BitmapUtils.decode(f, ANALYSIS_SIDE)?.let { return listOf(it) }
        for (v in videos) {
            val frames = runCatching { KeyframeExtractor.extract(v, ANALYSIS_SIDE) }.getOrDefault(emptyList())
            if (frames.isNotEmpty()) return frames
        }
        return emptyList()
    }

    private fun analysisImage(sample: List<Bitmap>): Bitmap =
        if (sample.size == 1) sample[0] else BitmapUtils.contactSheet(sample, 1024)

    private fun File.isVideo() = extension.lowercase() in setOf("mp4", "mov", "m4v", "3gp", "webm")

    private companion object {
        val NOISE = setOf("none", "nowatermark", "null", "empty", "unknown", "na", "nil")
        const val ANALYSIS_SIDE = 1280
    }
}
