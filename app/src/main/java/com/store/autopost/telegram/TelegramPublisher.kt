package com.store.autopost.telegram

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.store.autopost.media.BitmapUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.asRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.ceil

class PublishException(msg: String) : Exception(msg)

/**
 * Module G sequence: [all photos, then all muted videos] as ONE album (sendMediaGroup, no caption),
 * immediately followed by the Arabic text as a separate sendMessage.
 * Bot API facts honoured here: albums take 2-10 items (bigger sets are split into balanced albums, order kept);
 * photos and videos may be mixed in one album; bot uploads are capped at 50 MB per file and photos at 10 MB.
 */
class TelegramPublisher(private val token: String, private val http: OkHttpClient = defaultClient()) {

    private class Item(val file: File, val video: Boolean)

    /** Returns the ids of the messages that were created. */
    suspend fun publish(chatId: String, photos: List<File>, videos: List<File>, text: String): List<Long> =
        withContext(Dispatchers.IO) {
            val items = photos.map { Item(it, false) } + videos.map { Item(it, true) }   // photos first, then videos
            if (items.isEmpty()) throw PublishException("لا توجد وسائط للنشر")
            items.filter { it.video }.firstOrNull { it.file.length() > MAX_BOT_UPLOAD }?.let {
                throw PublishException("الفيديو ${it.file.name} أكبر من 50MB (حد Bot API)")
            }
            val ids = mutableListOf<Long>()
            for (group in balanced(items)) ids += if (group.size == 1) sendSingle(chatId, group[0]) else sendGroup(chatId, group)
            ids += sendText(chatId, text)
            ids
        }

    private fun sendGroup(chatId: String, group: List<Item>): List<Long> {
        val media = JSONArray()
        val body = MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("chat_id", chatId)
        group.forEachIndexed { i, it ->
            val f = if (it.video) it.file else preparePhoto(it.file)
            media.put(JSONObject().put("type", if (it.video) "video" else "photo").put("media", "attach://f$i").apply {
                if (it.video) put("supports_streaming", true)
            })
            body.addFormDataPart("f$i", f.name, f.asRequestBody((if (it.video) "video/mp4" else "image/jpeg").toMediaType()))
        }
        body.addFormDataPart("media", media.toString())
        val res = call("sendMediaGroup", body.build())
        val arr = res.getJSONArray("result")
        return List(arr.length()) { arr.getJSONObject(it).getLong("message_id") }
    }

    private fun sendSingle(chatId: String, it: Item): List<Long> {
        val f = if (it.video) it.file else preparePhoto(it.file)
        val body = MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("chat_id", chatId)
            .addFormDataPart(if (it.video) "video" else "photo", f.name, f.asRequestBody((if (it.video) "video/mp4" else "image/jpeg").toMediaType()))
        if (it.video) body.addFormDataPart("supports_streaming", "true")
        return listOf(call(if (it.video) "sendVideo" else "sendPhoto", body.build()).getJSONObject("result").getLong("message_id"))
    }

    private fun sendText(chatId: String, text: String): Long {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("chat_id", chatId)
            .addFormDataPart("text", toTelegramHtml(text))
            .addFormDataPart("parse_mode", "HTML")
            .addFormDataPart("link_preview_options", """{"is_disabled":true}""")
            .build()
        return call("sendMessage", body).getJSONObject("result").getLong("message_id")
    }

    /** Retries on 429 (honours retry_after) and 5xx; any other API error is surfaced with Telegram's own description. */
    private fun call(method: String, body: okhttp3.RequestBody): JSONObject {
        var attempt = 0
        while (true) {
            val req = okhttp3.Request.Builder().url("https://api.telegram.org/bot$token/$method").post(body).build()
            http.newCall(req).execute().use { r ->
                val j = runCatching { JSONObject(r.body?.string().orEmpty()) }.getOrDefault(JSONObject())
                if (j.optBoolean("ok")) return j
                val code = j.optInt("error_code", r.code)
                if ((code == 429 || code >= 500) && attempt < 3) {
                    attempt++
                    val wait = j.optJSONObject("parameters")?.optLong("retry_after", 2) ?: 2
                    Thread.sleep(wait * 1000)
                } else throw PublishException("Telegram $method: ${j.optString("description", "HTTP ${r.code}")}")
            }
        }
    }

    /** Re-encodes only when Telegram would reject the photo (>10 MB or width+height > 10000). */
    private fun preparePhoto(f: File): File {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        if (f.length() <= MAX_PHOTO && o.outWidth + o.outHeight <= 9_900) return f
        val bmp = BitmapUtils.decode(f, 4096) ?: throw PublishException("تعذر قراءة الصورة ${f.name}")
        val out = File(f.parentFile, "tg_${f.nameWithoutExtension}.jpg")
        out.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        return out
    }

    companion object {
        private const val MAX_BOT_UPLOAD = 49_500_000L
        private const val MAX_PHOTO = 9_500_000L

        fun defaultClient() = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS).writeTimeout(5, TimeUnit.MINUTES).readTimeout(2, TimeUnit.MINUTES).build()

        /** 11 items -> 6 + 5 (not 10 + 1) so every album stays an album. Order is preserved. */
        fun <T> balanced(items: List<T>): List<List<T>> {
            if (items.size <= 10) return listOf(items)
            val groups = ceil(items.size / 10.0).toInt()
            return items.chunked(ceil(items.size / groups.toDouble()).toInt())
        }

        /** The spec writes **bold**; Telegram HTML needs <b>. Everything else is escaped. */
        fun toTelegramHtml(s: String): String =
            Regex("""\*\*(.+?)\*\*""").replace(s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")) { "<b>${it.groupValues[1]}</b>" }
    }
}
