package com.store.autopost.text

import java.util.Locale

data class WeightSize(val index: String?, val sizes: List<String>, val from: String?, val to: String) {
    fun render(i: Int): String {
        val head = "• مقاس ${index ?: i}" + if (sizes.isNotEmpty()) ": " + sizes.joinToString(" • ") else ""
        return if (!from.isNullOrBlank()) {
            "$head (من $from إلى $to كجم)"
        } else {
            "$head (حتى $to كجم)"
        }
    }
}

sealed interface Price {
    data class Single(val amount: String) : Price
    data class ShoeBag(val shoe: String, val bag: String) : Price
}

data class ParsedProduct(
    val newModel: Boolean = false,
    val promoAr: String? = null,
    val quality: String? = null,
    val productTypeAr: String? = null,
    val brandEn: String? = null,
    val fabricAr: String? = null,
    val extrasAr: List<String> = emptyList(),
    val boxItems: List<String> = emptyList(),
    val weightSizes: List<WeightSize> = emptyList(),
    val standardSizes: List<String> = emptyList(),
    val sizesOnImage: Boolean = false,
    val price: Price? = null,
    val unresolved: List<String> = emptyList(),
    val leftoverArabic: List<String> = emptyList(),
    val fabricUnresolved: List<String> = emptyList(),
) {
    val hasAnySizes: Boolean
        get() = weightSizes.isNotEmpty() || standardSizes.isNotEmpty() || sizesOnImage

    val formattedText: String get() = render()

    fun render(): String = buildList {
        when {
            newModel -> add("✨ موديل جديد")
            promoAr != null -> add("✨ $promoAr")
        }
        quality?.let { add("🏆 جودة عالية $it") }
        val extrasSuffix = if (extrasAr.isNotEmpty()) " (${extrasAr.joinToString(" • ")})" else ""
        listOfNotNull(productTypeAr, brandEn).joinToString(" ").takeIf { it.isNotBlank() }?.let {
            add("🛍️ $it$extrasSuffix")
        }
        fabricAr?.let { add("🧵 القماش: $it") }
        if (boxItems.isNotEmpty()) {
            add("💄 **محتويات البوكس:**")
            boxItems.forEach { add("• $it") }
        }
        weightSizes.forEachIndexed { i, w -> add(w.render(i + 1)) }
        if (standardSizes.isNotEmpty()) add("📏 المقاسات: ${standardSizes.joinToString(" • ")}")
        if (weightSizes.isEmpty() && standardSizes.isEmpty() && sizesOnImage) {
            add("📏 المقاسات موضحة على الصورة")
        }
        when (val p = price) {
            is Price.Single -> add("💎 السعر: ${p.amount} ﷼")
            is Price.ShoeBag -> add("💎 السعر: الشوز ${p.shoe} ﷼ • الشنطة ${p.bag} ﷼")
            null -> Unit
        }
    }.joinToString("\n")
}

object Formatter {
    fun parse(raw: String): ParsedProduct = ArabicProductFormatter().parse(raw)
    fun format(raw: String): String = ArabicProductFormatter().format(raw)
}

class ArabicProductFormatter(lex: Lexicon = Lexicon.default()) {
    private val brands = PhraseTable(lex.brands)
    private val types = PhraseTable(lex.productTypes)
    private val promos = PhraseTable(lex.promos)
    private val fabricTable = PhraseTable(lex.fabrics)
    private val newModel = PhraseTable(Lexicon.NEW_MODEL_PHRASES.associateWith { "x" })
    private val fabrics = lex.fabrics.mapKeys { Fold.fold(it.key) }
    private val fillers = lex.fillers.map { Fold.fold(it) }.toSet()

    fun format(raw: String): String = parse(raw).render()

    private class Line(val raw: String, val bullet: Boolean, var f: String, var claimed: Boolean = false)

    fun parse(raw: String): ParsedProduct {
        val preCleaned = raw
            .replace(TG_OR_WEB_LINK, " ")
            .replace(PRODUCT_CODE, " ")

        val lines = preCleaned.replace("\r", "").split("\n").map { Fold.clean(it) }.filter { it.isNotEmpty() }.map { s ->
            val m = BULLET.find(s)
            val body = m?.groupValues?.get(1) ?: s
            Line(body, m != null, Fold.fold(body))
        }
        var isNew = false
        var promo: String? = null
        val quality = mutableListOf<String>()
        var fabricRaw: String? = null
        val implicitFabrics = mutableListOf<String>()
        val extras = mutableListOf<String>()
        val weights = mutableListOf<WeightSize>()
        var sizes = emptyList<String>()
        var sizesOnImg = false
        var shoe: String? = null
        var bag: String? = null
        var single: String? = null

        val headerIdx = lines.indexOfFirst { !it.claimed && CONTENTS.containsMatchIn(it.f) }.takeIf { it >= 0 }
        val bulletCount = lines.count { !it.claimed && it.bullet && !WEIGHT.containsMatchIn(it.f) && !WEIGHT_UP_TO.containsMatchIn(it.f) }
        val items = mutableListOf<String>()
        if (headerIdx != null || (bulletCount >= 2 && lines.any { it.f.contains("بوكس") || it.f.contains("box") || it.f.contains("kutu") })) {
            lines.forEachIndexed { i, l ->
                if (l.claimed) return@forEachIndexed
                if (WEIGHT.containsMatchIn(l.f) || WEIGHT_UP_TO.containsMatchIn(l.f) || PRICE_KW.containsMatchIn(l.f) || PRICE_CUR.containsMatchIn(l.f)) return@forEachIndexed
                if ((headerIdx != null && i > headerIdx && !STAND.matches(l.f)) || l.bullet) {
                    l.raw.split(ITEM_SPLIT).map { it.trim() }.filter { it.isNotEmpty() }.forEach { items += it }
                    l.claimed = true
                }
            }
            if (headerIdx != null) {
                val h = lines[headerIdx]
                h.f = CONTENTS.replace(h.f, " ").trim()
                if (Fold.tokens(h.f).isEmpty()) h.claimed = true
            }
        }

        for (ln in lines) {
            if (ln.claimed) continue

            if (WITH_SHAWL.containsMatchIn(ln.f) && "مع شال" !in extras) extras += "مع شال"
            if (WITH_BELT.containsMatchIn(ln.f) && "مع حزام" !in extras) extras += "مع حزام"
            if (THREE_PCS.containsMatchIn(ln.f) && "3 قطع" !in extras) extras += "3 قطع"
            else if (TWO_PCS.containsMatchIn(ln.f) && "قطعتين" !in extras) extras += "قطعتين"

            if (SIZES_ON_IMAGE.containsMatchIn(ln.f)) {
                sizesOnImg = true
            }

            if (LENGTH_CM.containsMatchIn(ln.f) || WHOLESALE_LINE.containsMatchIn(ln.f) || NOTE_EXTRA_PRICE.containsMatchIn(ln.f)) {
                ln.claimed = true
                continue
            }

            val fm = FAB_KEY.find(ln.raw) ?: FAB_SUF.find(ln.raw)
            if (fm != null) { fabricRaw = fm.groupValues[1]; ln.claimed = true; continue }

            val w = WEIGHT.find(ln.f)
            if (w != null) {
                val ws = sizesFrom(w.groupValues[3], strict = false)
                ln.f = if (ws.isNotEmpty() || w.groups[1] != null) ln.f.cut(w.range)
                else ln.f.cut(w.groups[4]!!.range.first..w.range.last)
                weights += WeightSize(w.groups[2]?.value?.ifEmpty { null }, ws, w.groupValues[4], w.groupValues[5])
                if (ln.f.isEmpty()) { ln.claimed = true; continue }
            }

            val wu = WEIGHT_UP_TO.find(ln.f)
            if (wu != null) {
                val ws = sizesFrom(wu.groupValues[2], strict = false)
                weights += WeightSize(wu.groups[1]?.value?.ifEmpty { null }, ws, null, wu.groupValues[3])
                ln.claimed = true
                continue
            }

            var f = ln.f
            val ageMatches = AGE_SIZE_TOKEN.findAll(f).map { it.value }.toList()
            if (ageMatches.size >= 2) {
                if (sizes.isEmpty()) sizes = ageMatches
                f = AGE_SIZE_TOKEN.replace(f, " ").replace("yas", " ").trim()
                if (f.isEmpty()) { ln.claimed = true; continue }
            }

            val sk = SIZE_KEY.find(f)
            val t: List<String> = when {
                sk != null -> sizesFrom(sk.groupValues[1], strict = false)
                FREE.containsMatchIn(f) -> listOf("Free Size")
                f.split(SIZE_SPLIT).size >= 2 -> sizesFrom(f, strict = true)
                else -> emptyList()
            }
            if (t.isNotEmpty()) { if (sizes.isEmpty()) sizes = t; ln.claimed = true; continue }

            val sm = SHOE.find(f)
            if (sm != null) { if (shoe == null) shoe = sm.groupValues[1]; f = f.cutGroup(sm, 1) }
            val bm = BAG.find(f)
            if (bm != null) { if (bag == null) bag = bm.groupValues[1]; f = f.cutGroup(bm, 1) }
            if (sm == null && bm == null) {
                val pm = PRICE_KW.find(f) ?: PRICE_CUR.find(f)
                if (pm != null) { if (single == null) single = pm.groupValues[1]; f = f.cut(pm.range) }
            }
            f = f.trim()

            COPY.find(f)?.let { quality += "كوبي ${it.groupValues[1]}"; f = f.cut(it.range) }
            GRADE.find(f)?.let {
                val g = it.groupValues[1].uppercase(Locale.ROOT)
                val normGrade = if (g.startsWith("+")) g.trimStart('+') + "+".repeat(g.count { c -> c == '+' }) else g
                if (normGrade !in quality) quality += normGrade
                f = f.cut(it.range)
            }
            MASTER_QUALITY.find(ln.raw)?.let { mq ->
                val qVal = mq.groupValues[1]
                if (qVal !in quality) quality += qVal
                f = f.replace(Fold.fold(qVal), " ").trim()
            }

            val tk = Fold.tokens(f).toMutableList()
            if (newModel.extract(tk).isNotEmpty()) isNew = true
            promos.extract(tk).firstOrNull()?.let { promo = it.second }
            ln.f = tk.filter { it != PhraseTable.BLANK }.joinToString(" ")
            if (ln.f.isEmpty()) ln.claimed = true
        }

        if (single == null && !(shoe != null && bag != null)) {
            lines.firstOrNull { !it.claimed && STAND.matches(it.f) }?.let { single = it.f; it.claimed = true }
        }
        if (single == null && !(shoe != null && bag != null)) {
            for (ln in lines) {
                if (ln.claimed || ln.bullet) continue
                val m = TRAIL.find(ln.f) ?: continue
                single = m.groupValues[2]; ln.f = m.groupValues[1]; break
            }
        }

        val typeVals = mutableListOf<String>()
        var brand: String? = null
        val unresolved = mutableListOf<String>()
        val leftoverAr = mutableListOf<String>()
        for (ln in lines) {
            if (ln.claimed) continue
            val tk = Fold.tokens(ln.f).toMutableList()
            typeVals += types.extract(tk, all = true).map { it.second }
            val b = brands.extract(tk)
            if (b.isNotEmpty() && brand == null) brand = b[0].second
            if (fabricRaw == null) {
                fabricTable.extract(tk, all = true).forEach { (_, fabVal) ->
                    if (fabVal !in implicitFabrics) implicitFabrics += fabVal
                }
            }
            for (t in tk) {
                if (t == PhraseTable.BLANK || t in fillers) continue
                if (LATIN_WORD.matches(t) && !SIZE_TOKEN.matches(t)) unresolved += t
                else if (ARABIC_WORD.matches(t)) leftoverAr += t
            }
        }
        val ptype = when {
            "شوز" in typeVals && "شنطة" in typeVals -> "طقم شوز وشنطة"
            "بلوزة" in typeVals && "بنطلون" in typeVals -> "طقم بلوزة وبنطلون"
            typeVals.isNotEmpty() -> typeVals.first()
            else -> null
        }

        val cleanExtras = extras.filter { ex -> ptype?.contains(ex) != true }

        var fabric: String? = null
        val fabricUnresolved = mutableListOf<String>()
        if (fabricRaw != null) {
            val segs = FAB_SPLIT.split(fabricRaw).mapNotNull { seg ->
                val segTokens = Fold.tokens(Fold.fold(seg)).toMutableList()
                val phraseHits = fabricTable.extract(segTokens, all = true).map { it.second }
                if (phraseHits.isNotEmpty() && segTokens.all { it == PhraseTable.BLANK || it in fillers }) {
                    phraseHits.joinToString(" ")
                } else {
                    val ws = seg.trim().split(WS).filter { it.isNotEmpty() }.mapNotNull { word ->
                        val fw = Fold.fold(word)
                        if (fw in fillers) null
                        else {
                            val v = fabrics[fw]
                            if (v == null && word.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.LATIN }) fabricUnresolved += word
                            v ?: word
                        }
                    }
                    (ws.filter { it !in Lexicon.ADJECTIVES } + ws.filter { it in Lexicon.ADJECTIVES }).joinToString(" ").ifEmpty { null }
                }
            }
            fabric = segs.joinToString("، ").ifEmpty { null }
        } else if (implicitFabrics.isNotEmpty()) {
            val ordered = implicitFabrics.filter { it !in Lexicon.ADJECTIVES } + implicitFabrics.filter { it in Lexicon.ADJECTIVES }
            fabric = ordered.joinToString("، ").ifEmpty { null }
        }

        return ParsedProduct(
            newModel = isNew, promoAr = promo,
            quality = quality.joinToString(" ").ifEmpty { null },
            productTypeAr = ptype, brandEn = brand, fabricAr = fabric,
            extrasAr = cleanExtras, boxItems = items,
            weightSizes = weights, standardSizes = sizes, sizesOnImage = sizesOnImg,
            price = when {
                shoe != null && bag != null -> Price.ShoeBag(shoe, bag)
                else -> (single ?: shoe ?: bag)?.let { Price.Single(it) }
            },
            unresolved = unresolved.distinct(), leftoverArabic = leftoverAr.distinct(), fabricUnresolved = fabricUnresolved,
        )
    }

    private fun sizesFrom(s: String, strict: Boolean): List<String> {
        val normalized = s
            .replace("مديم", "M").replace("ميديم", "M")
            .replace("لارج", "L")
            .replace("٢ اكس", "2XL").replace("2 اكس", "2XL")
            .replace("اكس", "XL")
        val parts = normalized.split(SIZE_SPLIT).filter { it.isNotBlank() }
        val ok = parts.filter { SIZE_TOKEN.matches(it.lowercase(Locale.ROOT)) }
        return if (strict && ok.size != parts.size) emptyList() else ok.map { it.uppercase(Locale.ROOT) }
    }

    private fun String.cut(r: IntRange) = (substring(0, r.first) + " " + substring(r.last + 1)).trim()
    private fun String.cutGroup(m: MatchResult, g: Int) = cut(m.groups[g]!!.range)

    private companion object {
        const val NUM = """(\d+(?:[.,]\d+)?)"""
        const val NEND = """(?!\d|[.,]\d|\s*[-–/]\s*\d|\s+\d|\s*(?:لون|الوان|مل|ml|قطعه|قطع|حبه|كجم|كيلو|kg|سم|cm|سنه|سنوات|yas))"""

        val TG_OR_WEB_LINK = Regex("""https?://\S+|t\.me/\S+""", RegexOption.IGNORE_CASE)
        val PRODUCT_CODE = Regex("""(?:code|kod|كود)\s*[:："]?\s*[A-Za-z0-9*]+|\b[A-Za-z]\d{4,5}\b""", RegexOption.IGNORE_CASE)
        val BULLET = Regex("""^(?:[-–—•*+·▪●]|\d{1,2}[.)\-])\s+(.+)$""")
        val FAB_KEY = Regex("""^(?:kuma[sş]|küma[sş]|fabric|القماش|قماش|الخامة|الخامه|خامة|خامه)\s*[:：\-–]?\s*(.+)$""", RegexOption.IGNORE_CASE)
        val FAB_SUF = Regex("""^(.+?)\s+(?:kuma[sş]|küma[sş]|fabric)\s*$""", RegexOption.IGNORE_CASE)
        val FAB_SPLIT = Regex("""[,،+]""")
        val WS = Regex("""\s+""")
        val WEIGHT = Regex("""(?:(beden|size|مقاس|يلبس)?\s*(\d+)?\s*[:\-]?\s*)?([^()]*?)\s*\(?\s*(?:من\s*(?:وزن\s*)?)?(\d{2,3})\s*(?:ك|كجم|كيلو|kg)?\s*(?:-|–|/|الي|إلى|لـ|ل|حتي|حتى|لحد|to)\s*(\d{2,3})\s*(?:kg|kilo|k|كجم|كيلو|كليو\w*|كغم|كغ|ك)\)?""")
        val WEIGHT_UP_TO = Regex("""^(?:مقاس\s*)?(\d+)?\s*([^0-9]*?)\s*(?:لحد|حتي|حتى)\s*(?:وزن\s*)?(\d{2,3}(?:/\d{2,3})?)\s*(?:kg|kilo|k|كجم|كيلو|كليو\w*|كغ|ك)""")
        val AGE_SIZE_TOKEN = Regex("""\b\d{1,2}/\d{1,2}\b""")
        val SIZE_KEY = Regex("""^(?:bedenler|beden|sizes|size|tailles|taille|مقاسات|المقاسات|مقاس|المقاس)\s*[:：\-/]?\s*(.+)$""")
        val SIZE_SPLIT = Regex("""[\s,/|•·\-–—+🎀🪡💥💕]+""")
        val SIZE_TOKEN = Regex("""^(?:xxs|xs|s|m|l|xl|xxl|xxxl|[2-6]xl|std|free|os|\d{1,2})$""")
        val FREE = Regex("""(?:free size|one size|فري سايز|standart size)""")
        val SIZES_ON_IMAGE = Regex("""(?:fotograf uzerinde|resimde gosterilen|ages shown in the image|tailles sont ecrites|مكتوبه علي الصور|مكتوبة على الصور|الموجوده علي الصوره|الموجودة على الصورة)""")
        val WITH_SHAWL = Regex("""(?:\+\s*sal\b|مع شال)""")
        val WITH_BELT = Regex("""(?:kemer'?la|kemar'?la|kemerli|مع كمر|مع حزام)""")
        val THREE_PCS = Regex("""(?:\b3\s*lu\b|\b3lu\b|\b3\s*parca\b|\b3\s*pieces\b|ثلاث قطع|3 قطع)""")
        val TWO_PCS = Regex("""(?:\b2\s*lu\b|\b2lu\b|\b2\s*li\b|\bikili\b|قطعتين)""")
        val LENGTH_CM = Regex("""(?:طول\s+\S+|من الباط)\s*[:：]?\s*\d+\s*(?:سم|cm)""")
        val WHOLESALE_LINE = Regex("""(?:toptan|en gros|seri)\s*[:：.]*\s*\d+""")
        val NOTE_EXTRA_PRICE = Regex("""^(?:not|note|remarque|ملاحظه)\s*[:：]""")
        val SHOE = Regex("""(?:ayakkabi|shoes?|شوز|حذاء|جزمه)\s*[:=\-]?\s*$NUM$NEND""")
        val BAG = Regex("""(?:canta|bags?|شنطه|حقيبه)\s*[:=\-]?\s*$NUM$NEND""")
        val PRICE_KW = Regex("""(?:fiyat\w*|price|prix|perakende|perekende|السعر|سعر)\s*(?:[:=\-]|مفاجاه)*\s*[(\[{]*\s*$NUM$NEND""")
        val PRICE_CUR = Regex("""[({\[]*\s*$NUM\s*[)}\]]*\s*(?:tl|try|sar|₺|ر[يیى]ال|ر\.?\s?س|﷼|usd|[$]|eur|€)""")
        val STAND = Regex("""^$NUM$""")
        val TRAIL = Regex("""^(.*[^\d\s].*?)\s+(\d{2,5}(?:[.,]\d+)?)$""")
        val GRADE = Regex("""(?<![\p{L}\p{N}])(a\+{1,4}|\+{1,4}a|aaa\+?)(?![\p{L}\p{N}+])""")
        val COPY = Regex("""(?<![\p{L}\p{N}])(?:kobe|kopya|copy|kopi|كوبي)\s*(\d{1,2})(?!\d)""")
        val MASTER_QUALITY = Regex("""(master class|ماستر كوالتي|درجة أولى|درجه اولي|طبق الأصل|طبق الاصل|هاي كوالتي)""", RegexOption.IGNORE_CASE)
        val CONTENTS = Regex("""(?:icerik\w*|محتويات|contents|includes)""")
        val ITEM_SPLIT = Regex("""\s*\+\s*|[،,]""")
        val LATIN_WORD = Regex("""^[a-z][a-z&]{2,}$""")
        val ARABIC_WORD = Regex("""^[\u0600-\u06FF]{3,}$""")
    }
}
