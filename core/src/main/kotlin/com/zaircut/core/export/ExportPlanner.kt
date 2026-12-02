package com.zaircut.core.export

import kotlin.math.roundToLong

/** Export settings and pure calculations (bitrate suggestion, size estimate, ETA, storage check). */
enum class VideoCodec(val mime: String, val label: String) {
    H264("video/avc", "H.264"),
    H265("video/hevc", "H.265 (HEVC)"),
}

enum class ExportKind { VIDEO, AUDIO_ONLY, GIF, FRAME_PNG }

data class ExportSettings(
    val kind: ExportKind = ExportKind.VIDEO,
    val shortSide: Int = 1080,
    val fps: Int = 30,
    val codec: VideoCodec = VideoCodec.H264,
    /** null = automatic. */
    val videoBitrate: Int? = null,
    val audioBitrate: Int = 192_000,
    val stableMode: Boolean = false,
    val hdrToSdr: Boolean = true,
    val watermark: Boolean = false,
    val gifShortSide: Int = 360,
    val gifFps: Int = 12,
)

object ExportPlanner {

    val RESOLUTIONS = listOf(480, 720, 1080, 1440, 2160)
    val FRAME_RATES = listOf(24, 25, 30, 50, 60)

    /** Bits per pixel per frame heuristic: H.265 needs ~35% less than H.264 for similar quality. */
    fun recommendedBitrate(width: Int, height: Int, fps: Int, codec: VideoCodec): Int {
        val bpp = if (codec == VideoCodec.H265) 0.065 else 0.1
        val motionFactor = if (fps > 30) 0.75 else 1.0 // higher fps compresses better per frame
        val bitrate = width.toLong() * height * fps * bpp * motionFactor
        return bitrate.coerceIn(800_000.0, 120_000_000.0).toInt()
    }

    fun estimateSizeBytes(durationUs: Long, videoBitrate: Int, audioBitrate: Int, kind: ExportKind = ExportKind.VIDEO): Long {
        val seconds = durationUs / 1_000_000.0
        val bits = when (kind) {
            ExportKind.AUDIO_ONLY -> audioBitrate * seconds
            else -> (videoBitrate + audioBitrate) * seconds
        }
        val container = 1.02 // MP4 overhead
        return (bits / 8.0 * container).roundToLong()
    }

    /** Rough GIF size: palette-indexed frames compress ~ 3-6x vs. raw 8-bit. */
    fun estimateGifBytes(durationUs: Long, width: Int, height: Int, fps: Int): Long =
        (width.toLong() * height * fps * (durationUs / 1_000_000.0) / 4.0).roundToLong()

    /** Linear ETA from progress (0..100) and elapsed time; null until progress is meaningful. */
    fun etaMs(progressPercent: Int, elapsedMs: Long): Long? {
        if (progressPercent < 3 || elapsedMs < 1500) return null
        val total = elapsedMs * 100.0 / progressPercent
        return (total - elapsedMs).roundToLong().coerceAtLeast(0L)
    }

    /** Free space must cover the estimate plus a safety margin (temp files, moov atom). */
    fun hasEnoughSpace(freeBytes: Long, estimatedBytes: Long): Boolean =
        freeBytes > estimatedBytes * 12 / 10 + 50L * 1024 * 1024

    fun formatBytes(b: Long): String = when {
        b >= 1L shl 30 -> String.format("%.2f GB", b / (1L shl 30).toDouble())
        b >= 1L shl 20 -> String.format("%.1f MB", b / (1L shl 20).toDouble())
        b >= 1L shl 10 -> String.format("%.0f KB", b / (1L shl 10).toDouble())
        else -> "$b B"
    }

    fun formatDuration(us: Long): String {
        val totalSec = us / 1_000_000
        val m = totalSec / 60
        val s = totalSec % 60
        val cs = (us / 10_000) % 100
        return if (m >= 60) String.format("%d:%02d:%02d", m / 60, m % 60, s) else String.format("%02d:%02d.%02d", m, s, cs)
    }
}
