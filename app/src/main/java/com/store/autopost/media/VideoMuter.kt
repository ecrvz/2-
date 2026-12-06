package com.store.autopost.media

import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

/**
 * Removes the audio track WITHOUT re-encoding: the compressed video samples are copied 1:1 into a new MP4.
 * Speed is I/O-bound (a 30 MB clip takes well under a second). FFmpegKit is not used: it was retired in 2025
 * and its binaries were pulled from Maven Central.
 */
object VideoMuter {
    fun mute(src: File, dst: File) {
        val ex = MediaExtractor()
        ex.setDataSource(src.path)
        var vTrack = -1
        var vFormat: MediaFormat? = null
        for (i in 0 until ex.trackCount) {
            val f = ex.getTrackFormat(i)
            if (f.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true) { vTrack = i; vFormat = f; break }
        }
        require(vTrack >= 0 && vFormat != null) { "no video track in ${src.name}" }
        ex.selectTrack(vTrack)

        val rotation = MediaMetadataRetriever().run {
            try {
                setDataSource(src.path)
                extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            } finally { release() }
        }

        dst.parentFile?.mkdirs(); dst.delete()
        val mux = MediaMuxer(dst.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val outTrack = mux.addTrack(vFormat)
        mux.setOrientationHint(rotation)
        mux.start()

        val cap = if (vFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) vFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 0
        val buf = ByteBuffer.allocate(maxOf(cap, 2 shl 20))
        val info = android.media.MediaCodec.BufferInfo()
        try {
            while (true) {
                buf.clear()
                val size = ex.readSampleData(buf, 0)
                if (size < 0) break
                info.set(0, size, ex.sampleTime, ex.sampleFlags)   // SAMPLE_FLAG_SYNC == BUFFER_FLAG_KEY_FRAME
                mux.writeSampleData(outTrack, buf, info)
                ex.advance()
            }
            mux.stop()
        } finally {
            runCatching { mux.release() }; ex.release()
        }
        check(!hasAudio(dst)) { "audio track survived muting: ${dst.name}" }
    }

    fun hasAudio(f: File): Boolean {
        val ex = MediaExtractor()
        return try {
            ex.setDataSource(f.path)
            (0 until ex.trackCount).any { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
        } finally { ex.release() }
    }
}
