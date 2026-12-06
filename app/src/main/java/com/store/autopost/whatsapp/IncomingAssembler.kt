package com.store.autopost.whatsapp

import android.util.Base64
import java.io.File
import java.io.FileOutputStream

/** Re-assembles media streamed out of the page as base64 chunks (blob: URLs cannot be read from native code). */
class IncomingAssembler(val dir: File) {
    private class Out(val file: File, val os: FileOutputStream)
    private val open = HashMap<String, Out>()
    private val done = ArrayList<File>()
    init { dir.mkdirs() }

    fun begin(id: String, mime: String, ext: String) {
        val e = ext.ifBlank { when { mime.contains("jpeg") -> "jpg"; mime.contains("png") -> "png"; mime.contains("webp") -> "webp"; mime.startsWith("video") -> "mp4"; else -> "bin" } }
        val f = File(dir, "%02d_%s.%s".format(done.size + open.size, id, e))
        open[id] = Out(f, FileOutputStream(f))
    }
    fun chunk(id: String, b64: String) { open[id]?.os?.write(Base64.decode(b64, Base64.DEFAULT)) }
    fun end(id: String) { open.remove(id)?.let { it.os.close(); done += it.file } }
    fun files(): List<File> = done.toList()
    fun abort() { open.values.forEach { runCatching { it.os.close() } }; dir.deleteRecursively() }
}
