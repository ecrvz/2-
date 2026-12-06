package com.store.autopost.media

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.store.autopost.text.Fold
import kotlinx.coroutines.tasks.await

/**
 * OCR leg of watermark detection. ML Kit Text Recognition v2 has NO Arabic model (Latin, Chinese, Devanagari,
 * Japanese, Korean only), which is fine here: @handles, URLs and phone numbers are Latin/digits. Arabic shop names
 * and logos are covered by the Qwen2.5-VL leg (VisualClassifier.watermarks).
 */
class WatermarkScanner {
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    data class Hit(val display: String, val key: String)

    suspend fun scan(frames: List<Bitmap>): List<Hit> {
        val found = LinkedHashMap<String, Hit>()
        for (f in frames) {
            val text = runCatching { recognizer.process(InputImage.fromBitmap(f, 0)).await().text }.getOrDefault("")
            for (h in extract(text)) found.putIfAbsent(h.key, h)
        }
        return found.values.toList()
    }

    fun close() = recognizer.close()

    companion object {
        private val HANDLE = Regex("""@[A-Za-z0-9._]{3,30}""")
        private val URL = Regex("""(?:https?://|www\.)\S{4,}|\b[a-z0-9-]{3,}\.(?:com|net|org|tr|shop|store)\b""", RegexOption.IGNORE_CASE)
        private val PHONE = Regex("""(?<!\d)(?:\+|00)?\d(?:[\s\-]?\d){8,13}(?!\d)""")

        fun extract(text: String): List<Hit> {
            val t = Fold.digits(text)
            val out = mutableListOf<Hit>()
            HANDLE.findAll(t).forEach { out += Hit(it.value, key(it.value)) }
            URL.findAll(t).forEach { out += Hit(it.value, key(it.value)) }
            PHONE.findAll(t).forEach { out += Hit(it.value.trim(), it.value.filter(Char::isDigit)) }
            return out
        }

        /** Whitelist key: folded, no @, no punctuation/spaces, so "@Factory_X", "factory x" and "FactoryX" are one entry. */
        fun key(name: String): String = Fold.fold(name).removePrefix("@").filter { it.isLetterOrDigit() }
    }
}
