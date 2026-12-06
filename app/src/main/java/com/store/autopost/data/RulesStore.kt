package com.store.autopost.data

import android.content.Context
import com.store.autopost.core.Category
import com.store.autopost.media.WatermarkScanner
import com.store.autopost.text.Lexicon
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

@Serializable enum class RuleKind(val ar: String) {
    BRAND("ماركة"),
    PRODUCT_TYPE("نوع منتج"),
    FABRIC("قماش"),
    EXTRA("وصف إضافي"),
    IGNORED("كلمة متجاهلة دائماً"),
    FACTORY("مصنع (قائمة بيضاء)"),
    ROUTING_HINT("تفضيل توجيه")
}

@Serializable data class LearnedRule(
    val id: String, val kind: RuleKind, val key: String, val value: String = "",
    val createdAt: Long, val note: String = "",
)

@Serializable data class BaseRule(val id: String, val title: String, val body: String, val inPrompt: Boolean)

@Serializable data class RulesState(val base: List<BaseRule>, val learned: List<LearnedRule> = emptyList())

class RulesStore(ctx: Context) {
    private val file = File(ctx.filesDir, "rules.json")
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }
    private val _state = MutableStateFlow(read())
    val state: StateFlow<RulesState> = _state.asStateFlow()

    private fun read(): RulesState = runCatching { json.decodeFromString<RulesState>(file.readText()) }.getOrElse { RulesState(SEED) }

    @Synchronized private fun write(n: RulesState) { file.writeText(json.encodeToString(n)); _state.value = n }
    @Synchronized private fun mutate(f: (RulesState) -> RulesState) = write(f(_state.value))

    fun learn(kind: RuleKind, key: String, value: String = "", note: String = "") = mutate { s ->
        val cleanKey = key.trim()
        if (cleanKey.isEmpty()) return@mutate s
        val filtered = s.learned.filterNot { it.kind == kind && it.key.equals(cleanKey, true) }
        s.copy(learned = filtered + LearnedRule(UUID.randomUUID().toString(), kind, cleanKey, value.trim(), System.currentTimeMillis(), note))
    }

    fun addFactory(name: String) = learn(RuleKind.FACTORY, name, note = "حُفظ من تنبيه العلامة المائية")
    fun learnHint(fingerprint: String, c: Category) = learn(RuleKind.ROUTING_HINT, fingerprint, c.key, "اختيار المستخدم")
    fun updateLearned(r: LearnedRule) = mutate { s -> s.copy(learned = s.learned.map { if (it.id == r.id) r else it }) }
    fun deleteLearned(id: String) = mutate { s -> s.copy(learned = s.learned.filterNot { it.id == id }) }
    fun updateBase(r: BaseRule) = mutate { s -> s.copy(base = s.base.map { if (it.id == r.id) r else it }) }

    fun isFactory(key: String) = _state.value.learned.any { it.kind == RuleKind.FACTORY && WatermarkScanner.key(it.key) == key }
    fun hintFor(fingerprint: String): Category? =
        _state.value.learned.lastOrNull { it.kind == RuleKind.ROUTING_HINT && it.key == fingerprint }?.let { Category.fromKey(it.value) }

    fun lexicon(): Lexicon {
        val d = Lexicon.default()
        fun of(k: RuleKind) = _state.value.learned.filter { it.kind == k && it.value.isNotBlank() }.associate { it.key.lowercase() to it.value }
        val ignoredWords = _state.value.learned.filter { it.kind == RuleKind.IGNORED }.map { it.key.lowercase() }.toSet()
        return d.copy(
            brands = d.brands + of(RuleKind.BRAND),
            productTypes = d.productTypes + of(RuleKind.PRODUCT_TYPE),
            fabrics = d.fabrics + of(RuleKind.FABRIC),
            fillers = d.fillers + ignoredWords,
        )
    }

    fun promptRules(): String = _state.value.base.filter { it.inPrompt && it.body.isNotBlank() }
        .joinToString("\n", prefix = "Store rules from the owner (follow strictly):\n") { "- ${it.body}" }
        .takeIf { _state.value.base.any { b -> b.inPrompt && b.body.isNotBlank() } }.orEmpty()

    /** تعليمات الدردشة العامة: خفيفة وسريعة جداً (خاصة للنموذج المحلي) بدون حقن متطلبات المتجر */
    fun generalChatPrompt(): String =
        "أنت مساعد ذكي ودود. أجب دائماً عن سؤال المستخدمة مباشرة وباللغة العربية وبأسلوب واضح ومختصر."

    /** تعليمات قسم المنتجات (أو عند بدء الرسالة بكلمة «منتج»): تُرسل فيها كافة متطلبات المتجر والقواعد المتعلمة */
    fun productChatPrompt(): String = buildString {
        appendLine("أنت المساعد الذكي المتخصص لمتجر ملابس وإكسسوارات. طبّق متطلبات المتجر التالية بدقة عند تنسيق المنتجات أو تحليلها وتحديد قناتها:")
        _state.value.base.forEach { r ->
            appendLine("• ${r.title}: ${r.body}")
        }
        val learnedItems = _state.value.learned.filter { it.kind != RuleKind.FACTORY && it.value.isNotBlank() }
        if (learnedItems.isNotEmpty()) {
            appendLine("\nالقواعد والمصطلحات المتعلمة في المتجر:")
            learnedItems.takeLast(30).forEach { l ->
                appendLine("- ${l.kind.ar}: ${l.key} = ${l.value}")
            }
        }
        appendLine("\nنسّق المنتج بالصيغة المعتمدة وحدد القناة المناسبة من القنوات الست (نسائي صنع في تركيا، نسائي صنع في مصر، أطفال، رجالي، شنط وأحذية، مكياج وهدايا).")
    }

    fun chatSystemPrompt(): String = productChatPrompt()

    companion object {
        val SEED = listOf(
            BaseRule("exclusion", "قاعدة الاستبعاد الحرجة",
                "إذا ظهرت أنثى بالغة في أي صورة أو فيديو فيُمنع التوجيه إلى رجالي أو أطفال أو شنط وأحذية؛ يُوجَّه إلى قناة نسائي المناسبة.", true),
            BaseRule("eg_vs_tr", "نسائي مصر مقابل تركيا",
                "التركي النسائي يأتي بمقاسات رقمية (36-50) أو كلمات تركية (Yeni, Fiyat, Takım, Elbise, İplik). أما المصري فهو فئة واحدة فقط (نسائي صنع في مصر) ويتميز بمقاسات الأوزان (من 60 لـ 85 كيلو / لحد 110 كيلو) أو الجلابيات والقفاطين والملحفة والشيميز.", true),
            BaseRule("format", "صيغة النص العربي المعتمدة",
                "السطر 1: ✨ موديل جديد أو العرض • السطر 2: 🏆 جودة عالية + الدرجة • السطر 3: 🛍️ نوع المنتج بالعربية + الماركة بالإنجليزية فقط • 🧵 القماش • 💄 محتويات البوكس • المقاسات مفصولة بـ • • 💎 السعر: الرقم ﷼. السعر لا يُعدَّل أبداً، والحقول غير الموجودة تُحذف تماماً.", true),
            BaseRule("watermark", "العلامات المائية والحسابات",
                "أي @حساب أو شعار أو رقم هاتف على الوسائط يُقارن بقائمة المصانع؛ غير المعروف يوقف النشر ويسأل المستخدم.", false),
            BaseRule("publish", "ترتيب النشر",
                "كل الصور أولاً ثم كل الفيديوهات (مكتومة الصوت) في ألبوم واحد بدون تعليق، ثم النص كرسالة منفصلة مباشرة تحته.", false),
        )
    }
}
