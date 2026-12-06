package com.store.autopost.ai

import com.store.autopost.core.Category
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.math.abs

@Serializable
data class VlmResult(
    val category: String = "",
    val confidence: Double = 0.0,
    @SerialName("adult_woman_visible") val adultWomanVisible: Boolean = false,
    @SerialName("egyptian_cues") val egyptianCues: Double = 0.0,
    @SerialName("merchant_account_visible") val merchantAccountVisible: Boolean? = null,
    val watermarks: List<String> = emptyList(),
)

data class Decision(val category: Category?, val needsUser: Boolean, val candidates: List<Category>, val reason: String)

object RoutingPolicy {
    val FORBIDDEN_WITH_WOMEN = setOf(Category.MEN, Category.KIDS, Category.BAGS_SHOES)
    const val EGYPT_THRESHOLD = 0.5
    const val W_VISUAL = 0.7
    const val W_TEXT = 0.3
    const val MIN_CONFIDENCE = 0.55
    private const val BORDERLINE = 0.08

    private val WEIGHT_LINKED = Regex("""\d{2,3}\s*(?:ك|كجم|كيلو)?\s*(?:-|–|إلى|الى|لـ|ل|لحد|حتى|to)\s*\d{2,3}\s*(?:kg|k|كجم|كيلو|كليو|كغ)|لحد\s*\d{2,3}\s*(?:كيلو|كجم|k)""", RegexOption.IGNORE_CASE)
    private val EGYPT_WORDS = listOf("جلابية", "جلابيه", "قفطان مغربي", "قفطان مغربى", "ملحفة", "ملحفه", "شيميز", "من الباط", "هاند ميد", "غسيل ولبس")
    private val TURKISH_WORDS = listOf("yeni", "fiyat", "beden", "bedenler", "takım", "takim", "elbise", "elbesi", "kumaş", "kumas", "indirim", "iplik", "parça", "parca", "perakende", "toptan", "kemarla", "şal")
    private val NUMERIC_EU_SIZES = Regex("""\b(36|38|40|42|44|46|48|50)\b.*?\b(38|40|42|44|46|48|50)\b""")
    private val KIDS_SIGNALS = Regex("""(?:\bcocuk\w*|\bkids?\b|\benfant\b|\byas\b|\bages?\b|أطفال|اطفال|\b\d{1,2}/\d{1,2}\s*-\s*\d{1,2}/\d{1,2}\b)""", RegexOption.IGNORE_CASE)
    private val MAKEUP_WATCH_SIGNALS = Regex("""(?:makyaj|makeup|هدى بيوتي|بوكس مكياج|بوكس هدايا|\bsaat\b|\brolex\b|\bwatch\b|\bmontre\b)""", RegexOption.IGNORE_CASE)
    private val BAGS_SHOES_SIGNALS = Regex("""(?:\bcanta\b|\bayakkabi\b|شنطة|شنطه|حقيبة|شوز|حذاء)""", RegexOption.IGNORE_CASE)

    fun isStronglyTurkishText(raw: String): Boolean {
        val lower = raw.lowercase()
        val hasTrWord = TURKISH_WORDS.any { lower.contains(it) }
        val hasNumericSizes = NUMERIC_EU_SIZES.containsMatchIn(raw)
        val hasUsd = raw.contains("$")
        return hasTrWord || (hasNumericSizes && !WEIGHT_LINKED.containsMatchIn(raw)) || (hasUsd && !WEIGHT_LINKED.containsMatchIn(raw))
    }

    fun textEgyptScore(raw: String): Double {
        if (isStronglyTurkishText(raw) && !WEIGHT_LINKED.containsMatchIn(raw)) return 0.0
        return when {
            WEIGHT_LINKED.containsMatchIn(raw) -> 1.0
            EGYPT_WORDS.any { raw.contains(it, ignoreCase = true) } -> 0.9
            else -> 0.0
        }
    }

    fun decide(v: VlmResult, rawText: String, hint: Category? = null): Decision {
        val proposed = Category.fromKey(v.category)
        val trSignal = isStronglyTurkishText(rawText)
        val egScore = textEgyptScore(rawText)

        // إذا لم يكن نموذج الرؤية مفعلاً (v.confidence == 0)، نعتمد على القرائن النصية القاطعة دون إزعاج المستخدم
        if (v.confidence <= 0.01 && proposed == null) {
            if (hint != null) return Decision(hint, false, Category.entries, "learned hint")
            if (!v.adultWomanVisible) {
                if (KIDS_SIGNALS.containsMatchIn(rawText)) return Decision(Category.KIDS, false, Category.entries, "kids text signal")
                if (MAKEUP_WATCH_SIGNALS.containsMatchIn(rawText)) return Decision(Category.MAKEUP_GIFTS, false, Category.entries, "makeup/watch text signal")
                if (BAGS_SHOES_SIGNALS.containsMatchIn(rawText)) return Decision(Category.BAGS_SHOES, false, Category.entries, "bags/shoes text signal")
            }
            if (egScore >= 0.8) return Decision(Category.WOMEN_EG, false, listOf(Category.WOMEN_EG, Category.WOMEN_TR), "egyptian text & weight sizes")
            if (trSignal) return Decision(Category.WOMEN_TR, false, listOf(Category.WOMEN_TR, Category.WOMEN_EG), "turkish text & numeric sizes")
        }

        val vote = when (proposed) {
            Category.WOMEN_EG -> 1.0
            Category.WOMEN_TR -> 0.0
            else -> v.egyptianCues
        }
        val visual = (v.egyptianCues + vote) / 2.0
        val egypt = if (trSignal && v.egyptianCues < 0.6) {
            0.0 // المقاسات الرقمية والكلمات التركية تمنع التحويل الخاطئ إلى المصري
        } else {
            W_VISUAL * visual + W_TEXT * egScore
        }
        fun womenSplit() = if (egypt >= EGYPT_THRESHOLD) Category.WOMEN_EG else Category.WOMEN_TR

        val allowed = Category.entries.filter { !(v.adultWomanVisible && it in FORBIDDEN_WITH_WOMEN) }
        var cat: Category? = proposed
        var reason = "vlm"

        if (cat == null) {
            if (v.adultWomanVisible) { cat = womenSplit(); reason = "adult woman visible" }
        } else if (v.adultWomanVisible && cat in FORBIDDEN_WITH_WOMEN) {
            cat = womenSplit(); reason = "exclusion rule: adult woman visible -> women's channel"
        } else if (cat.isWomen) {
            cat = womenSplit()
        }

        if (hint != null && v.confidence < 0.8 && hint in allowed) {
            cat = hint; reason = "learned from your earlier answer"
        }

        val borderline = cat?.isWomen == true && hint == null && !trSignal && egScore < 0.8 && abs(egypt - EGYPT_THRESHOLD) < BORDERLINE
        val needs = cat == null || (v.confidence < MIN_CONFIDENCE && hint == null && !trSignal && egScore < 0.8) || borderline
        val candidates = if (cat?.isWomen == true) listOf(Category.WOMEN_TR, Category.WOMEN_EG) + allowed.filter { it == Category.MAKEUP_GIFTS } else allowed
        return Decision(cat, needs, candidates, reason)
    }
}
