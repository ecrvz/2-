package com.store.autopost.media

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import java.io.File

object KeyframeExtractor {
    /**
     * Start / middle / end frames. The end frame is taken [endOffsetMs] before the last frame because TikTok's
     * watermark card sits at the very end. OPTION_CLOSEST (not CLOSEST_SYNC) so the frame really is near the
     * requested time even in long-GOP videos; it costs a decode but we only do three.
     */
    fun extract(video: File, maxSide: Int = 1280, endOffsetMs: Long = 500): List<Bitmap> {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(video.path)
            val durMs = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val times = listOf(0L, durMs / 2, (durMs - endOffsetMs).coerceAtLeast(0L)).distinct()
            times.mapNotNull { ms ->
                r.getFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST)?.let { BitmapUtils.scaleToMax(it, maxSide) }
            }
        } finally { r.release() }
    }

    /** Small first-frame thumbnail for the review modal. */
    fun thumb(video: File, side: Int = 240): Bitmap? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(video.path)
            r.getFrameAtTime(0)?.let { BitmapUtils.scaleToMax(it, side) }
        } catch (_: Exception) { null } finally { r.release() }
    }
}
