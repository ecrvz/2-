package com.store.autopost.text

import java.text.Normalizer

data class ParseResult(
    val formattedText: String,
    val productType: String?,
    val brand: String?,
    val unresolvedTokens: List<String>
)

object Formatter {

    private val INVIS = Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2066-\\u2069\\uFEFF\\u0640]")
    private val TOK = Regex("[^\\p{L}\\p{N}&]+")
    private val BULLET = Regex("^(?:[-–—•*+·▪●]|\\d{1,2}[.)\\-])\\s+(.+)$")
    private val FAB_KEY = Regex("^(?:kuma[sş]|fabric|القماش|قماش)\\s*[:：\\-–]?\\s*(.+)$", RegexOption.IGNORE_CASE)
    private val FAB_SUF = Regex("^(.+?)\\s+(?:kuma[sş]|fabric)\\s*$", RegexOption.IGNORE_CASE)

    // يدعم الفواصل المصرية والعربية: من 60 ل 85، لـ، إلى، الي، حتى، -، /
    private val WEIGHT = Regex(
        "(?:(beden|size|مقاس)\\s*(\\d+)?\\s*[:\\-]?\\s*)?([^()]*?)\\s*\\(?\\s*(?:من\\s*)?(\\d{2,3})\\s*(?:-|–|/|الي|إلى|لـ|ل|حتي|حتى|to)\\s*(\\d{2,3})\\s*(?:kg|kilo|كجم|كيلو|كغم|كغ)\\)?",
        RegexOption.IGNORE_CASE
    )

    private val SIZE_KEY = Regex("^(?:bedenler|beden|sizes|size|مقاسات|المقاسات|مقاس|المقاس)\\s*[:：\\-]?\\s*(.+)$", RegexOption.IGNORE_CASE)
    private val SIZE_SPLIT = Regex("[\\s,/|•·\\-–—+]+")
    private val SIZE_TOKEN = Regex("^(?:xxs|xs|s|m|l|xl|xxl|xxxl|[2-6]xl|std|free|os|3[4-9]|4[0-8]|5[0-6])$", RegexOption.IGNORE_CASE)
    private val FREE = Regex("^(?:free size|one size|فري سايز|standart size)$", RegexOption.IGNORE_CASE)

    private const val NUM = "(\\d{2,5}(?:[.,]\\d+)?)"
    private const val NEND = "(?!\\d|[.,]\\d|\\s*[-–/]\\s*\\d|\\s*(?:لون|الوان|ألوان|مل|ml|قطعه|قطعة|حبه|حبة|كجم|كيلو|kg))"

    private val SHOE = Regex("(?:ayakkabi|shoes?|شوز|حذاء|جزمه|جزمة)\\s*[:=\\-]?\\s*$NUM$NEND", RegexOption.IGNORE_CASE)
    private val BAG = Regex("(?:canta|bags?|شنطه|شنطة|حقيبه|حقيبة)\\s*[:=\\-]?\\s*$NUM$NEND", RegexOption.IGNORE_CASE)
    private val PRICE_KW = Regex("(?:fiyat\\w*|price|prix|السعر|سعر)\\s*[:=\\-]?\\s*$NUM$NEND", RegexOption.IGNORE_CASE)
    private val PRICE_CUR = Regex("$NUM\\s*(?:tl|try|sar|₺|ر[يیى]ال|ر\\.?\\s?س|usd|\\$|eur|€)", RegexOption.IGNORE_CASE)
    private val STAND = Regex("^$NUM$")

    private val GRADE = Regex("(?<![^\\W_])(a\\+{1,4}|aaa\\+?)(?![^\\W_+])", RegexOption.IGNORE_CASE)
    private val COPY = Regex("(?<![^\\W_])(?:kobe|kopya|copy|kopi|كوبي)\\s*(\\d{1,2})(?!\\d)", RegexOption.IGNORE_CASE)
    private val MASTER_QUALITY = Regex("(ماستر كوالتي|ماستر|درجه اولي|درجة أولى|طبق الاصل|طبق الأصل|هاي كوالتي)", RegexOption.IGNORE_CASE)
    private val CONTENTS = Regex("(?:icerik\\w*|محتويات|contents|includes)", RegexOption.IGNORE_CASE)

    private val BRANDS = mapOf(
        "dior" to "Dior", "ديور" to "Dior",
        "ysl" to "YSL", "yves saint laurent" to "YSL", "ايف سان لوران" to "YSL",
        "gucci" to "Gucci", "guchi" to "Gucci", "غوتشي" to "Gucci", "جوتشي" to "Gucci", "قوتشي" to "Gucci",
        "miu miu" to "Miu Miu", "miumiu" to "Miu Miu", "ميو ميو" to "Miu Miu",
        "zara" to "Zara", "زارا" to "Zara",
        "polo" to "Polo", "بولو" to "Polo",
        "adidas" to "Adidas", "اديداس" to "Adidas",
        "chanel" to "Chanel", "شانيل" to "Chanel",
        "louis vuitton" to "Louis Vuitton", "lv" to "Louis Vuitton", "لويس فيتون" to "Louis Vuitton",
        "prada" to "Prada", "برادا" to "Prada",
        "versace" to "Versace", "فيرساتشي" to "Versace",
        "balenciaga" to "Balenciaga", "بالينسياجا" to "Balenciaga",
        "nike" to "Nike", "نايك" to "Nike", "نايكي" to "Nike",
        "puma" to "Puma", "بوما" to "Puma",
        "fendi" to "Fendi", "فندي" to "Fendi",
        "burberry" to "Burberry", "بربري" to "Burberry",
        "mango" to "Mango", "مانجو" to "Mango",
        "h&m" to "H&M", "hm" to "H&M", "اتش اند ام" to "H&M",
        "lacoste" to "Lacoste", "لاكوست" to "Lacoste",
        "michael kors" to "Michael Kors", "مايكل كورس" to "Michael Kors",
        "huda beauty" to "Huda Beauty", "هدي بيوتي" to "Huda Beauty",
        "mac" to "MAC", "ماك" to "MAC",
        "hermes" to "Hermes", "هيرمس" to "Hermes", "هرمز" to "Hermes",
        "calvin klein" to "Calvin Klein", "كالفن كلاين" to "Calvin Klein"
    )

    private val TYPES = linkedMapOf(
        "بوكس مكياج" to listOf("makeup box", "makyaj box", "makyaj kutusu", "بوكس مكياج"),
        "بوكس هدايا" to listOf("gift box", "hediye kutusu", "بوكس هدايا"),
        "شنطة" to listOf("canta", "bag", "bags", "handbag", "شنطه", "حقيبه", "شنط"),
        "شوز" to listOf("ayakkabi", "shoe", "shoes", "شوز", "حذاء", "جزمه", "sneaker", "sneakers", "spor ayakkabi"),
        "فستان" to listOf("elbise", "dress", "فستان", "abiye"),
        "جلابية" to listOf("cilabiya", "jalabiya", "jellabiya", "جلابيه"),
        "عباية" to listOf("abaya", "عبايه"),
        "قفطان" to listOf("kaftan", "caftan", "قفطان", "كفتان"),
        "طقم" to listOf("takim", "set", "طقم"),
        "تونيك" to listOf("tunik", "tunic", "تونيك"),
        "بنطلون" to listOf("pantolon", "pants", "بنطلون"),
        "قميص" to listOf("gomlek", "shirt", "قميص"),
        "بلوزة" to listOf("bluz", "blouse", "بلوزه"),
        "جيبة" to listOf("etek", "skirt", "جيبه"),
        "جاكيت" to listOf("ceket", "mont", "jacket", "جاكيت"),
        "بلوفر" to listOf("kazak", "sweater", "بلوفر"),
        "بيجامة" to listOf("pijama", "بيجامه", "بجامه"),
        "ترنج" to listOf("esofman", "tracksuit", "ترنج"),
        "بوكس" to listOf("box", "kutu", "بوكس"),
        "عطر" to listOf("parfum", "perfume", "عطر")
    )

    private val FABRIC = linkedMapOf(
        "كريب" to listOf("krep", "crepe", "كريب"),
        "ساتان" to listOf("saten", "satin", "ساتان", "ستان"),
        "شيفون" to listOf("sifon", "chiffon", "شيفون"),
        "كتان" to listOf("keten", "linen", "كتان"),
        "قطن" to listOf("pamuk", "cotton", "قطن"),
        "فيسكوز" to listOf("viskon", "viscose", "فيسكوز"),
        "قطيفة" to listOf("kadife", "velvet", "قطيفه"),
        "حرير" to listOf("ipek", "silk", "حرير"),
        "دانتيل" to listOf("dantel", "lace", "دانتيل"),
        "جلد" to listOf("deri", "leather", "جلد"),
        "بوليستر" to listOf("polyester", "بوليستر"),
        "ليكرا" to listOf("likra", "lycra", "ليكرا"),
        "مصوف" to listOf("polar", "polarli", "مصوف"),
        "تطريز" to listOf("nakis", "تطريز"),
        "مطرز" to listOf("nakisli", "embroidered", "مطرز"),
        "شتوي" to listOf("kislik", "winter", "شتوي"),
        "صيفي" to listOf("yazlik", "summer", "صيفي"),
        "مستورد" to listOf("ithal", "imported", "مستورد"),
        "عالي الجودة" to listOf("kaliteli", "عالي الجوده")
    )

    private val ADJ = setOf("مستورد", "شتوي", "صيفي", "عالي الجودة", "مطرز", "تطريز")

    private val PROMO = mapOf(
        "kampanya" to "عرض خاص", "عرض خاص" to "عرض خاص", "عرض مميز" to "عرض مميز",
        "indirim" to "خصم", "خصم" to "خصم", "firsat" to "فرصة",
        "sale" to "تخفيضات", "تخفيضات" to "تخفيضات", "اوكازيون" to "أوكازيون",
        "وصل حديثا" to "وصل حديثاً", "كولكشن جديد" to "كولكشن جديد"
    )

    private val FILLER = setOf(
        "fiyat", "fiyati", "fiyatlari", "price", "prix", "ithal", "kalite", "quality",
        "model", "yeni", "tl", "try", "sar", "adet", "pcs", "stok", "urun", "urunu",
        "beden", "bedenler", "size", "sizes", "siparis", "kargo", "toptan", "kumas", "fabric"
    )

    private fun digits(s: String): String = buildString(s.length) {
        for (c in s) {
            when (c) {
                in '\u0660'..'\u0669' -> append(('0'.code + (c.code - 0x0660)).toChar())
                in '\u06F0'..'\u06F9' -> append(('0'.code + (c.code - 0x06F0)).toChar())
                else -> append(c)
            }
        }
    }

    private fun clean(s: String): String =
        INVIS.replace(digits(Normalizer.normalize(s, Normalizer.Form.NFKC)), "").trim()

    fun fold(s: String): String {
        val d = Normalizer.normalize(clean(s), Normalizer.Form.NFD)
        val noMarks = buildString(d.length) {
            for (c in d) {
                if (Character.getType(c) != Character.NON_SPACING_MARK.toInt()) append(c)
            }
        }
        return noMarks
            .replace('ı', 'i')
            .replace('ß', 's')
            .lowercase()
            .replace(Regex("[أإآ]"), "ا")
            .replace('ى', 'ي')
            .replace('ة', 'ه')
    }

    private fun tokens(s: String): MutableList<String> =
        TOK.split(s.replace('_', ' ')).filter { it.isNotEmpty() }.toMutableList()

    private data class LineState(
        val raw: String,
        val bullet: Boolean,
        var f: String,
        var claimed: Boolean = false
    )

    private fun sizesFrom(s: String, strict: Boolean): List<String> {
        val parts = SIZE_SPLIT.split(s).filter { it.isNotEmpty() }
        val ok = parts.filter { SIZE_TOKEN.matches(it) }
        if (strict && ok.size != parts.size) return emptyList()
        return ok.map { it.uppercase() }
    }

    fun parse(raw: String, learnedBrands: Map<String, String> = emptyMap()): ParseResult {
        val allBrands = BRANDS + learnedBrands.mapKeys { fold(it.key) }
        val lines = mutableListOf<LineState>()

        for (line in raw.replace("\r", "").split("\n")) {
            val s = clean(line)
            if (s.isEmpty()) continue
            val m = BULLET.find(s)
            val body = m?.groupValues?.get(1) ?: s
            lines.add(LineState(raw = body, bullet = m != null, f = fold(body)))
        }

        var isNewModel = false
        var promo: String? = null
        val quality = mutableListOf<String>()
        var explicitFab: String? = null
        val implicitFabrics = mutableListOf<String>()
        val weights = mutableListOf<Quadruple<String?, List<String>, String, String>>()
        var sizes = listOf<String>()
        var shoePrice: String? = null
        var bagPrice: String? = null
        var singlePrice: String? = null

        // 1. استخراج محتويات البوكس أولاً لحماية أرقام الألوان والمل من الاختلاط بالسعر
        val hdrIdx = lines.indexOfFirst { !it.claimed && CONTENTS.containsMatchIn(it.f) }.takeIf { it >= 0 }
        val bulletLinesCount = lines.count { !it.claimed && it.bullet && !WEIGHT.containsMatchIn(it.f) }
        val boxItems = mutableListOf<String>()

        if (hdrIdx != null || bulletLinesCount >= 2) {
            for ((i, ln) in lines.withIndex()) {
                if (ln.claimed) continue
                if (WEIGHT.containsMatchIn(ln.f) || PRICE_KW.containsMatchIn(ln.f)) continue
                if ((hdrIdx != null && i > hdrIdx && !STAND.matches(ln.f)) || ln.bullet) {
                    ln.raw.split(Regex("\\s*\\+\\s*|[،,]")).map { it.trim() }.filter { it.isNotEmpty() }
                        .forEach { boxItems.add(it) }
                    ln.claimed = true
                }
            }
            if (hdrIdx != null) {
                lines[hdrIdx].f = CONTENTS.replace(lines[hdrIdx].f, " ").trim()
                if (tokens(lines[hdrIdx].f).isEmpty()) lines[hdrIdx].claimed = true
            }
        }

        // 2. المرور الأساسي على الأسطر
        for (ln in lines) {
            if (ln.claimed) continue
            val mFab = FAB_KEY.find(ln.raw) ?: FAB_SUF.find(ln.raw)
            if (mFab != null) {
                explicitFab = mFab.groupValues[1]
                ln.claimed = true
                continue
            }

            val w = WEIGHT.find(ln.f)
            if (w != null) {
                val szToks = sizesFrom(w.groupValues[3], strict = false)
                ln.f = (ln.f.substring(0, w.range.first) + " " + ln.f.substring(w.range.last + 1)).trim()
                weights.add(Quadruple(w.groupValues[2].ifEmpty { null }, szToks, w.groupValues[4], w.groupValues[5]))
                if (ln.f.isEmpty()) {
                    ln.claimed = true
                    continue
                }
            }

            var f = ln.f
            val mSizeKey = SIZE_KEY.find(f)
            val detectedSizes = when {
                mSizeKey != null -> sizesFrom(mSizeKey.groupValues[1], strict = false)
                FREE.matches(f) -> listOf("Free Size")
                SIZE_SPLIT.split(f).size >= 2 -> sizesFrom(f, strict = true)
                else -> emptyList()
            }
            if (detectedSizes.isNotEmpty()) {
                if (sizes.isEmpty()) sizes = detectedSizes
                ln.claimed = true
                continue
            }

            SHOE.find(f)?.let {
                if (shoePrice == null) shoePrice = it.groupValues[1]
                f = f.removeRange(it.range)
            }
            BAG.find(f)?.let {
                if (bagPrice == null) bagPrice = it.groupValues[1]
                f = f.removeRange(it.range)
            }
            if (shoePrice == null && bagPrice == null) {
                val pm = PRICE_KW.find(f) ?: PRICE_CUR.find(f)
                if (pm != null) {
                    if (singlePrice == null) singlePrice = pm.groupValues[1]
                    f = f.removeRange(pm.range)
                }
            }

            f = f.trim()
            COPY.find(f)?.let {
                quality.add("كوبي ${it.groupValues[1]}")
                f = f.removeRange(it.range)
            }
            GRADE.find(f)?.let {
                quality.add(it.groupValues[1].uppercase())
                f = f.removeRange(it.range)
            }
            MASTER_QUALITY.find(ln.raw)?.let {
                if (!quality.contains(it.groupValues[1])) quality.add(it.groupValues[1])
                f = f.replace(fold(it.groupValues[1]), " ")
            }

            if (f.contains("yeni model") || f.contains("new model") || f.contains("موديل جديد")) {
                isNewModel = true
                f = f.replace("yeni model", " ").replace("new model", " ").replace("موديل جديد", " ")
            }
            for ((k, v) in PROMO) {
                if (f.contains(k)) {
                    if (promo == null) promo = v
                    f = f.replace(k, " ")
                }
            }

            // التقاط القماش الضمني حتى لو لم تكتب كلمة "القماش:"
            for ((canonicalFab, aliases) in FABRIC) {
                for (al in aliases) {
                    val foldedAlias = fold(al)
                    if (Regex("(?<![\\p{L}\\p{N}])${Regex.escape(foldedAlias)}(?![\\p{L}\\p{N}])").containsMatchIn(f)) {
                        if (!implicitFabrics.contains(canonicalFab)) implicitFabrics.add(canonicalFab)
                        f = f.replaceFirst(foldedAlias, " ")
                    }
                }
            }

            ln.f = tokens(f).joinToString(" ")
            if (ln.f.isEmpty()) ln.claimed = true
        }

        // 3. التقاط السعر المنفرد أو المكتوب في نهاية السطر (يدعم من رقمين مثل 85 أو 95)
        if (singlePrice == null && !(shoePrice != null && bagPrice != null)) {
            for (ln in lines) {
                if (!ln.claimed && STAND.matches(ln.f)) {
                    singlePrice = ln.f
                    ln.claimed = true
                    break
                }
            }
        }
        if (singlePrice == null && !(shoePrice != null && bagPrice != null)) {
            val endNumRegex = Regex("^(.*[^\\d\\s].*?)\\s+(\\d{2,5}(?:[.,]\\d+)?)$")
            for (ln in lines) {
                if (ln.claimed || ln.bullet) continue
                val m = endNumRegex.find(ln.f)
                if (m != null) {
                    singlePrice = m.groupValues[2]
                    ln.f = m.groupValues[1]
                    break
                }
            }
        }

        // 4. استخراج نوع المنتج والماركة بالإنجليزية حصراً
        val foundTypes = mutableListOf<String>()
        var detectedBrand: String? = null
        val unresolved = mutableListOf<String>()

        for (ln in lines) {
            if (ln.claimed) continue
            var text = ln.f
            for ((engBrand, alias) in allBrands.entries.sortedByDescending { it.key.length }) {
                if (Regex("(?<![\\p{L}\\p{N}])${Regex.escape(engBrand)}(?![\\p{L}\\p{N}])").containsMatchIn(text)) {
                    if (detectedBrand == null) detectedBrand = alias
                    text = text.replaceFirst(engBrand, " ")
                }
            }
            for ((canonicalType, aliases) in TYPES) {
                for (al in aliases.sortedByDescending { it.length }) {
                    val fAl = fold(al)
                    if (Regex("(?<![\\p{L}\\p{N}])${Regex.escape(fAl)}(?![\\p{L}\\p{N}])").containsMatchIn(text)) {
                        if (!foundTypes.contains(canonicalType)) foundTypes.add(canonicalType)
                        text = text.replaceFirst(fAl, " ")
                    }
                }
            }
            for (tk in tokens(text)) {
                if (tk.matches(Regex("[a-z][a-z&]{2,}")) && tk !in FILLER) {
                    unresolved.add(tk)
                }
            }
        }

        val finalProductType = when {
            "شوز" in foundTypes && "شنطة" in foundTypes -> "طقم شوز وشنطة"
            "بلوزة" in foundTypes && "بنطلون" in foundTypes -> "طقم بلوزة وبنطلون"
            foundTypes.isNotEmpty() -> foundTypes.first()
            else -> null
        }

        // 5. بناء سطر القماش النهائي (الأساسي أولاً ثم الصفات مثل شتوي/مطرز/مستورد)
        val finalFabricLine = if (explicitFab != null) {
            explicitFab.split(Regex("[,،+]")).mapNotNull { seg ->
                val ws = seg.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.map { tkn ->
                    val foldedTkn = fold(tkn)
                    FABRIC.entries.firstOrNull { foldedTkn in it.value.map(::fold) }?.key ?: tkn
                }
                val ordered = ws.filter { it !in ADJ } + ws.filter { it in ADJ }
                ordered.joinToString(" ").ifEmpty { null }
            }.joinToString("، ")
        } else if (implicitFabrics.isNotEmpty()) {
            val ordered = implicitFabrics.filter { it !in ADJ } + implicitFabrics.filter { it in ADJ }
            ordered.joinToString("، ")
        } else null

        // 6. تجميع المخرجات حسب القالب الصارم
        val out = mutableListOf<String>()
        if (isNewModel) out.add("✨ موديل جديد")
        else if (promo != null) out.add("✨ $promo")

        if (quality.isNotEmpty()) out.add("🏆 جودة عالية ${quality.joinToString(" ")}")

        val l3 = listOfNotNull(finalProductType, detectedBrand).joinToString(" ")
        if (l3.isNotEmpty()) out.add("🛍️ $l3")

        if (!finalFabricLine.isNullOrEmpty()) out.add("🧵 القماش: $finalFabricLine")

        if (boxItems.isNotEmpty()) {
            out.add("💄 **محتويات البوكس:**")
            boxItems.forEach { out.add("• $it") }
        }

        for ((idx, w) in weights.withIndex()) {
            val n = w.first ?: (idx + 1).toString()
            val szPart = if (w.second.isNotEmpty()) ": ${w.second.joinToString(" • ")}" else ""
            out.add("• مقاس $n$szPart (من ${w.third} إلى ${w.fourth} كجم)")
        }

        if (sizes.isNotEmpty()) out.add(sizes.joinToString(" • "))

        if (shoePrice != null && bagPrice != null) {
            out.add("💎 السعر: الشوز $shoePrice ﷼ • الشنطة $bagPrice ﷼")
        } else {
            val p = singlePrice ?: shoePrice ?: bagPrice
            if (p != null) out.add("💎 السعر: $p ﷼")
        }

        return ParseResult(
            formattedText = out.joinToString("\n"),
            productType = finalProductType,
            brand = detectedBrand,
            unresolvedTokens = unresolved
        )
    }

    data class Quadruple<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
}