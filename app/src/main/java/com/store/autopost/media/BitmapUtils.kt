package com.store.autopost.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

object BitmapUtils {
    /** Tightly packed RGB (3 bytes/px), the format libmtmd's mtmd_bitmap_init expects. */
    fun rgbBytes(b: Bitmap): ByteArray {
        val px = IntArray(b.width * b.height)
        b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        val out = ByteArray(px.size * 3)
        var o = 0
        for (p in px) { out[o++] = (p shr 16).toByte(); out[o++] = (p shr 8).toByte(); out[o++] = p.toByte() }
        return out
    }

    /** Memory-safe decode: sub-samples while reading so a 12 MP photo never fully inflates. */
    fun decode(file: File, maxSide: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, o)
        if (o.outWidth <= 0) return null
        var s = 1
        while (max(o.outWidth, o.outHeight) / (s * 2) >= maxSide) s *= 2
        val b = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = s }) ?: return null
        return scaleToMax(b, maxSide)
    }

    fun scaleToMax(b: Bitmap, maxSide: Int): Bitmap {
        val m = max(b.width, b.height)
        if (m <= maxSide) return b
        val k = maxSide.toFloat() / m
        return Bitmap.createScaledBitmap(b, (b.width * k).roundToInt().coerceAtLeast(1), (b.height * k).roundToInt().coerceAtLeast(1), true)
    }

    /**
     * Packs up to 4 frames into one square sheet so the VLM encodes ONE image instead of four
     * (vision-encoder time on the SD870 CPU is the dominant cost). OCR still runs on full-res frames.
     */
    fun contactSheet(frames: List<Bitmap>, side: Int = 672): Bitmap {
        val sheet = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val c = Canvas(sheet); c.drawColor(Color.WHITE)
        val picks = evenlySpaced(frames, 4)
        val cols = if (picks.size == 1) 1 else 2
        val rows = (picks.size + cols - 1) / cols
        val cw = side / cols; val ch = side / rows
        picks.forEachIndexed { i, f ->
            val k = minOf(cw.toFloat() / f.width, ch.toFloat() / f.height)
            val w = (f.width * k).toInt(); val h = (f.height * k).toInt()
            val x = (i % cols) * cw + (cw - w) / 2; val y = (i / cols) * ch + (ch - h) / 2
            c.drawBitmap(f, null, Rect(x, y, x + w, y + h), null)
        }
        return sheet
    }

    fun <T> evenlySpaced(items: List<T>, n: Int): List<T> {
        if (items.size <= n) return items
        return List(n) { items[(it * (items.size - 1)) / (n - 1)] }
    }
}
