package com.store.autopost

import com.store.autopost.text.ArabicProductFormatter
import com.store.autopost.text.HybridFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class ArabicProductFormatterTest {
    private val fmt = ArabicProductFormatter()
    private fun check(raw: String, expected: String) = assertEquals(expected, fmt.format(raw))

    @Test fun newModel_quality_brandInEnglish_price() = check(
        "YENI MODEL\nA+++ kalite\nDior Çanta\nFiyat 250",
        "✨ موديل جديد\n🏆 جودة عالية A+++\n🛍️ شنطة Dior\n💎 السعر: 250 ﷼",
    )

    @Test fun kobeCopyGrade_goesToQualityLine_notProductLine_and_dualPrice() = check(
        "Kobe 1\nYSL Ayakkabı + Çanta set\nAyakkabı 300\nÇanta 250",
        "🏆 جودة عالية كوبي 1\n🛍️ طقم شوز وشنطة YSL\n💎 السعر: الشوز 300 ﷼ • الشنطة 250 ﷼",
    )

    @Test fun arabicBrandBecomesEnglish_standardSizes() = check(
        "فستان زارا\nمقاسات: 38 40 42\nالسعر 180",
        "🛍️ فستان Zara\n38 • 40 • 42\n💎 السعر: 180 ﷼",
    )

    @Test fun kaftan_fabricReordered_weightLinkedSizes() = check(
        "Kaftan\nKumaş: ithal krep\nBeden 1: M L (60-85 kg)\nBeden 2: XL 2XL (85-110 kg)\nFiyat 320",
        "🛍️ قفطان\n🧵 القماش: كريب مستورد\n• مقاس 1: M • L (من 60 إلى 85 كجم)\n• مقاس 2: XL • 2XL (من 85 إلى 110 كجم)\n💎 السعر: 320 ﷼",
    )

    @Test fun arabicInput_jalabiya_weightSizes() = check(
        "جلابية\nمقاس 1: M L (من 60 إلى 85 كجم)\nالسعر 450",
        "🛍️ جلابية\n• مقاس 1: M • L (من 60 إلى 85 كجم)\n💎 السعر: 450 ﷼",
    )

    @Test fun makeupBox_eachItemOnItsOwnLine_brandsInItemsDoNotLeakIntoLine3() = check(
        "Makeup Box\n- Maybelline Mascara\n- Nivea Lip Balm\n- Rimmel Eyeliner\nFiyat 150",
        "🛍️ بوكس مكياج\n💄 **محتويات البوكس:**\n• Maybelline Mascara\n• Nivea Lip Balm\n• Rimmel Eyeliner\n💎 السعر: 150 ﷼",
    )

    @Test fun missingData_isOmitted_neverPlaceholder() {
        check("Zara\nFiyat 99", "🛍️ Zara\n💎 السعر: 99 ﷼")
        assertFalse(fmt.format("Elbise").contains("غير متوفر"))
        check("Elbise\nFiyat 100", "🛍️ فستان\n💎 السعر: 100 ﷼")
    }

    @Test fun sizeWordsAreDeleted_andSeparatedByBullets() = check(
        "Zara Elbise\nSIZE: M-L-XL-2XL\nFiyat 120",
        "🛍️ فستان Zara\nM • L • XL • 2XL\n💎 السعر: 120 ﷼",
    )

    @Test fun promoGetsSparkle_butNewModelWins() {
        check("KAMPANYA\nElbise Mango\nFiyat 200", "✨ عرض خاص\n🛍️ فستان Mango\n💎 السعر: 200 ﷼")
        check("YENİ MODEL\nKAMPANYA\nElbise Mango\nFiyat 200", "✨ موديل جديد\n🛍️ فستان Mango\n💎 السعر: 200 ﷼")
    }

    @Test fun singleLineDualPrice() = check(
        "Shoes 300 / Bag 250",
        "🛍️ طقم شوز وشنطة\n💎 السعر: الشوز 300 ﷼ • الشنطة 250 ﷼",
    )

    @Test fun priceVariants_bareNumber_trailingNumber_currencySuffix_arabicDigits() {
        check("Polo\n199", "🛍️ Polo\n💎 السعر: 199 ﷼")
        check("Dior Çanta 250", "🛍️ شنطة Dior\n💎 السعر: 250 ﷼")
        check("Zara Elbise\nBedenler: 36 38 40\n450 TL\nKobe 1", "🏆 جودة عالية كوبي 1\n🛍️ فستان Zara\n36 • 38 • 40\n💎 السعر: 450 ﷼")
        check("ديور شنطة\nجودة A++\nالسعر ٣٥٠ ريال", "🏆 جودة عالية A++\n🛍️ شنطة Dior\n💎 السعر: 350 ﷼")
    }

    @Test fun priceDigitsAreNeverAltered() = check(
        "Zara Elbise\nBedenler: 38 40 42\nFiyat 1.250",
        "🛍️ فستان Zara\n38 • 40 • 42\n💎 السعر: 1.250 ﷼",
    )

    @Test fun fabricSegments_joinedWithArabicComma() = check(
        "Takım\nKumaş: nakışlı krep, polarlı kışlık\nFiyat 210",
        "🛍️ طقم\n🧵 القماش: كريب مطرز، مصوف شتوي\n💎 السعر: 210 ﷼",
    )

    @Test fun unknownWords_areReportedForLlmFallback_notInvented() {
        assertEquals("", fmt.format("hello world"))
        assertEquals(listOf("valentina"), fmt.parse("Valentina Elbise\nFiyat 90").unresolved)
        assertNull(fmt.parse("Valentina Elbise\nFiyat 90").brandEn)
    }

    @Test fun llmBrandValidator_rejectsArabic_andNormalisesCase() {
        assertNull(HybridFormatter.enforceEnglishBrand("فالنتينو"))
        assertEquals("Valentino", HybridFormatter.enforceEnglishBrand("valentino"))
        assertEquals("Miu Miu", HybridFormatter.enforceEnglishBrand("Miu Miu"))
    }
}