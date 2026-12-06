package com.store.autopost.pipeline

import android.graphics.Bitmap
import com.store.autopost.core.Category
import java.io.File

sealed interface WatermarkDecision {
    data object SaveFactory : WatermarkDecision
    data object External : WatermarkDecision
}

data class ReviewThumb(val bitmap: Bitmap?, val isVideo: Boolean)
data class ReviewDraft(
    val category: Category,
    val thumbs: List<ReviewThumb>,
    val text: String,
    val isDuplicate: Boolean = false,
    /** ملخص تحليل الذكاء الاصطناعي (هل ظهر حساب/شعار؟ هل فشل التحليل؟). */
    val note: String = "",
)

sealed interface ReviewDecision {
    data class Approve(val category: Category, val text: String) : ReviewDecision
    data object Cancel : ReviewDecision
}

interface UserInteraction {
    fun progress(msg: String?)
    suspend fun askWatermark(name: String): WatermarkDecision
    suspend fun clarify(question: String, options: List<String>, allowFreeText: Boolean): String?
    suspend fun review(draft: ReviewDraft): ReviewDecision
    suspend fun confirmAutoSend(draft: ReviewDraft, seconds: Int): ReviewDecision =
        ReviewDecision.Approve(draft.category, draft.text)
}

data class IncomingPost(val group: String?, val files: List<File>, val rawText: String)

sealed interface Outcome {
    data class Published(val category: Category, val messageIds: List<Long>) : Outcome
    data class Halted(val reason: String) : Outcome
    data object Cancelled : Outcome
    data class Failed(val message: String) : Outcome
}