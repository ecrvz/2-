package com.store.autopost

import com.store.autopost.ai.RoutingPolicy
import com.store.autopost.ai.VlmResult
import com.store.autopost.core.Category
import com.store.autopost.pipeline.AutoSendCountdownController
import com.store.autopost.pipeline.AutoSendState
import com.store.autopost.pipeline.EphemeralHistoryStore
import com.store.autopost.telegram.TelegramPublisher
import com.store.autopost.text.Formatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicyAndPublisherTest {
    private fun vlm(cat: String, woman: Boolean, egypt: Double = 0.0, conf: Double = 0.9) =
        VlmResult(category = cat, confidence = conf, adultWomanVisible = woman, egyptianCues = egypt)

    @Test fun womanVisible_forbidsMenKidsBags() {
        for (wrong in listOf("men", "kids", "bags_shoes")) {
            val d = RoutingPolicy.decide(vlm(wrong, woman = true), "")
            assertTrue("$wrong must be rerouted", d.category!!.isWomen)
            assertTrue(d.candidates.none { it in RoutingPolicy.FORBIDDEN_WITH_WOMEN })
        }
    }

    @Test fun noWoman_bagsStayBags() =
        assertEquals(Category.BAGS_SHOES, RoutingPolicy.decide(vlm("bags_shoes", woman = false), "").category)

    @Test fun egyptianVisualCues_beatTurkishLabel_andTextAloneCannotFlip() {
        assertEquals(Category.WOMEN_EG, RoutingPolicy.decide(vlm("women_egypt", true, egypt = 0.8), "").category)
        assertEquals(Category.WOMEN_TR, RoutingPolicy.decide(vlm("women_turkey", true, egypt = 0.1), "مقاس 1 (60-85 كجم)").category)
    }

    @Test fun lowConfidence_asksUser_unlessLearnedHintExists() {
        assertTrue(RoutingPolicy.decide(vlm("men", false, conf = 0.3), "").needsUser)
        val d = RoutingPolicy.decide(vlm("men", false, conf = 0.3), "", hint = Category.KIDS)
        assertEquals(Category.KIDS, d.category); assertTrue(!d.needsUser)
    }

    @Test fun learnedHint_cannotOverrideExclusionRule() {
        val d = RoutingPolicy.decide(vlm("women_turkey", true, conf = 0.4), "", hint = Category.MEN)
        assertTrue(d.category!!.isWomen)
    }

    @Test fun albumsAreBalanced_orderKept() {
        val g = TelegramPublisher.balanced((1..11).toList())
        assertEquals(listOf(6, 5), g.map { it.size }); assertEquals((1..11).toList(), g.flatten())
        assertEquals(listOf(10), TelegramPublisher.balanced((1..10).toList()).map { it.size })
    }

    @Test fun boldMarkdownBecomesTelegramHtml_andUserTextIsEscaped() =
        assertEquals("<b>محتويات</b> a &lt; b &amp; c", TelegramPublisher.toTelegramHtml("**محتويات** a < b & c"))

    @Test fun implicitFabric_andTwoDigitPrice_andEgyptianWeightRange_areParsedCorrectly() {
        val raw = """
            YENI MODEL
            جلابية ديور قطيفة شتوي مطرز
            كوبي 1
            مقاس 1 M L من 60 لـ 75 كيلو
            مقاس 2 XL 2XL من 75 ل 95 كجم
            السعر 95
        """.trimIndent()

        val result = Formatter.parse(raw)
        val expected = """
            ✨ موديل جديد
            🏆 جودة عالية كوبي 1
            🛍️ جلابية Dior
            🧵 القماش: قطيفة، شتوي، مطرز
            • مقاس 1: M • L (من 60 إلى 75 كجم)
            • مقاس 2: XL • 2XL (من 75 إلى 95 كجم)
            💎 السعر: 95 ﷼
        """.trimIndent()

        assertEquals(expected, result.formattedText)
    }

    @Test fun makeupBoxNumbers_doNotLeakIntoPrice_andItemsSplitProperly() {
        val raw = """
            بوكس مكياج هدى بيوتي ماستر كوالتي
            محتويات البوكس:
            • باليت 24 لون+روج مطفي
            • عطر 100 مل، مسكرا ضد الماء
            185
        """.trimIndent()

        val result = Formatter.parse(raw)
        assertTrue(result.formattedText.contains("💄 **محتويات البوكس:**"))
        assertTrue(result.formattedText.contains("• باليت 24 لون"))
        assertTrue(result.formattedText.contains("• روج مطفي"))
        assertTrue(result.formattedText.contains("• عطر 100 مل"))
        assertTrue(result.formattedText.contains("• مسكرا ضد الماء"))
        assertTrue(result.formattedText.endsWith("💎 السعر: 185 ﷼"))
    }

    @Test fun autoSendCountdown_cancelsBeforeSevenSeconds_andDoesNotPublish() {
        var published = false
        val controller = AutoSendCountdownController(
            defaultSeconds = 7,
            onPublishConfirmed = { published = true }
        )
        controller.startCountdown(formattedText = "🛍️ فستان Zara", category = Category.WOMEN_TR)
        controller.tick(3)
        controller.cancelAndOpenEditor()
        controller.tick(5)
        assertEquals(false, published)
        assertEquals(AutoSendState.CancelledForEdit, controller.state)
    }

    @Test fun ephemeralHistory_purgesEntriesOlderThanConfiguredHours() {
        val store = EphemeralHistoryStore(retentionHours = 24)
        val now = 1_700_000_000_000L
        val oldTime = now - (25 * 3600 * 1000L)
        val recentTime = now - (2 * 3600 * 1000L)

        store.addEntry("نص قديم", "🛍️ فستان Dior", Category.WOMEN_TR, oldTime)
        store.addEntry("نص حديث", "🛍️ عباية", Category.WOMEN_EG, recentTime)

        store.purgeExpired(currentTimeMillis = now)
        assertEquals(1, store.entries.size)
        assertEquals("🛍️ عباية", store.entries.first().formattedText)
    }
}