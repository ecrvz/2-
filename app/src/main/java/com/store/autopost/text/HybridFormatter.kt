package com.store.autopost.text

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class LlmFields(
    @SerialName("product_type_ar") val productTypeAr: String? = null,
    @SerialName("brand_en") val brandEn: String? = null,
    @SerialName("fabric_ar") val fabricAr: String? = null,
)

/** Implemented by the on-device LLM (Qwen by default). Only asked about what the rules could not resolve. */
fun interface FieldExtractor { suspend fun extract(cleanedText: String): LlmFields? }

/**
 * Hybrid = deterministic rules first, local LLM only for gaps, hard validators after the LLM so it can never
 * break the spec (brand must be English; no placeholders; price is never touched by the LLM).
 */
class HybridFormatter(private val lexicon: () -> Lexicon, private val extractor: FieldExtractor?) {

    data class Result(val parsed: ParsedProduct, val text: String, val questions: List<String>)

    suspend fun format(raw: String): Result {
        var p = ArabicProductFormatter(lexicon()).parse(raw)

        val gap = (p.productTypeAr == null && p.boxItems.isEmpty() && (p.unresolved.isNotEmpty() || p.leftoverArabic.isNotEmpty())) ||
            (p.brandEn == null && (p.unresolved.isNotEmpty() || p.leftoverArabic.isNotEmpty())) ||
            p.fabricUnresolved.isNotEmpty()

        if (gap && extractor != null) {
            runCatching { extractor?.extract(Fold.clean(raw)) }.getOrNull()?.let { f ->
                p = p.copy(
                    productTypeAr = p.productTypeAr ?: f.productTypeAr?.trim()?.takeIf { it.isNotEmpty() && ARABIC.containsMatchIn(it) },
                    brandEn = p.brandEn ?: enforceEnglishBrand(f.brandEn),
                    fabricAr = if (p.fabricUnresolved.isNotEmpty())
                        f.fabricAr?.trim()?.takeIf { it.isNotEmpty() && ARABIC.containsMatchIn(it) } ?: p.fabricAr
                    else p.fabricAr,
                    fabricUnresolved = emptyList(),
                )
            }
        }

        // Only Latin leftovers become questions; Arabic leftovers are usually ordinary descriptive words.
        val brandFolded = p.brandEn?.let { Fold.fold(it) }.orEmpty()
        val questions = p.unresolved.filter { t -> t !in brandFolded }.take(2)
        return Result(p, p.render(), questions)
    }

    companion object {
        private val ARABIC = Regex("[\\u0600-\\u06FF]")
        private val ENGLISH_BRAND = Regex("^[A-Za-z0-9&'.\\- ]{2,40}$")

        /** Spec rule: brand names are English ONLY. Anything with Arabic letters is rejected. */
        fun enforceEnglishBrand(b: String?): String? {
            val t = b?.trim() ?: return null
            if (!ENGLISH_BRAND.matches(t)) return null
            return t.split(" ").joinToString(" ") { w -> if (w == w.lowercase()) w.replaceFirstChar { it.uppercase() } else w }
        }
    }
}
