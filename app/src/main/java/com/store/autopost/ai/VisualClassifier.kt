package com.store.autopost.ai

import android.graphics.Bitmap
import com.store.autopost.text.FieldExtractor
import com.store.autopost.text.LlmFields
import kotlinx.serialization.json.Json

/** GBNF grammars: the model physically cannot emit anything but the schema, which matters a lot for a 3B model. */
object Grammars {
    val CLASSIFY = """
root ::= "{" ws "\"category\":" ws category "," ws "\"confidence\":" ws num "," ws "\"adult_woman_visible\":" ws bool "," ws "\"egyptian_cues\":" ws num "," ws "\"merchant_account_visible\":" ws bool "," ws "\"watermarks\":" ws "[" ws (str (ws "," ws str)*)? ws "]" ws "}"
category ::= "\"women_turkey\"" | "\"women_egypt\"" | "\"kids\"" | "\"men\"" | "\"bags_shoes\"" | "\"makeup_gifts\""
num ::= "0" ("." [0-9]+)? | "1" ("." "0"+)?
bool ::= "true" | "false"
str ::= "\"" [^"\\\n]* "\""
ws ::= [ \t\n]*
""".trimIndent()

    val EXTRACT = """
root ::= "{" ws "\"product_type_ar\":" ws nstr "," ws "\"brand_en\":" ws nstr "," ws "\"fabric_ar\":" ws nstr ws "}"
nstr ::= "null" | str
str ::= "\"" [^"\\\n]* "\""
ws ::= [ \t\n]*
""".trimIndent()
}

private val json = Json { ignoreUnknownKeys = true; isLenient = true }

/** Vision classifier: runs on ONE sample (single photo or up to 3 frames of one video) per post. */
class VisualClassifier(private val llm: LlmEngine) {
    suspend fun analyse(sheet: Bitmap, rawText: String, userRules: String): VlmResult? {
        val prompt = """
Classify this product post for an Arabic clothing/accessories store. The attached image is ONE sample taken from a post that may contain many more photos you cannot see (either a single photo, or up to 3 frames of one video). Judge from this sample only.
Answer with JSON only.

category (choose exactly one):
- women_turkey: Turkish models, casual wear, dresses, modern sets.
- women_egypt: wide/loose cuts (jalabiya, abaya, kaftan), Egyptian models. Decide from garment cut and model style, NOT from Arabic text (Turkish items can also have Arabic text).
- kids
- men
- bags_shoes
- makeup_gifts
adult_woman_visible: true if an adult woman appears ANYWHERE in ANY frame, even if the product is something else.
egyptian_cues: 0..1, how strongly the garments/models look Egyptian rather than Turkish.
confidence: 0..1.
merchant_account_visible: true ONLY when a seller/trader account or contact identifier is visibly printed on the media (such as @username, store URL, phone number, or shop account name). false when no trader account is visible. Do NOT count clothing-brand logos on the garment itself as a seller account.
watermarks: exact social handles (@name), store URLs, phone numbers, or seller/shop names burned into the image (empty list if none). Never invent text.
$userRules
Supplier text (hint only): ${rawText.take(300)}
""".trimIndent()
        val out = llm.generate(
            ModelId.QWEN, system = "You are a precise visual classifier.",
            turns = listOf(ChatTurn(Role.USER, prompt, listOf(sheet))),
            maxTokens = 600, temperature = 0f, grammar = Grammars.CLASSIFY,
        )
        return runCatching { json.decodeFromString<VlmResult>(jsonObjectOf(out)) }.getOrNull()
    }
}

/** بعض النماذج تُحيط JSON بـ ```json أو بجملة تمهيدية؛ نأخذ ما بين أول { وآخر }. */
internal fun jsonObjectOf(raw: String): String {
    val a = raw.indexOf('{'); val b = raw.lastIndexOf('}')
    return if (a >= 0 && b > a) raw.substring(a, b + 1) else raw
}

/** Text-only call to extract missing product fields. */
class LlmFieldExtractor(private val llm: LlmEngine, private val userRules: () -> String) : FieldExtractor {
    override suspend fun extract(cleanedText: String): LlmFields? {
        val prompt = """
Extract fields from this supplier message (Turkish / Arabic / English mix).
- product_type_ar: the product type in Arabic (e.g. شنطة، فستان، طقم، قفطان) or null.
- brand_en: the brand written in ENGLISH letters only (transliterate Arabic brand names), or null if there is no brand.
- fabric_ar: the fabric/material in Arabic, or null.
Never output prices or sizes. Use null when unsure. Do not invent anything.
${userRules()}
Message:
<<<
${cleanedText.take(600)}
>>>
""".trimIndent()
        val out = llm.generate(
            ModelId.QWEN, system = "You extract structured fields. Output JSON only.",
            turns = listOf(ChatTurn(Role.USER, prompt)), maxTokens = 250, temperature = 0f, grammar = Grammars.EXTRACT,
        )
        return runCatching { json.decodeFromString<LlmFields>(jsonObjectOf(out)) }.getOrNull()
    }
}
