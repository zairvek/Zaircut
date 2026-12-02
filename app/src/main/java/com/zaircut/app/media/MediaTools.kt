package com.zaircut.app.media

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.util.LruCache
import androidx.exifinterface.media.ExifInterface
import com.zaircut.core.model.MediaAsset
import com.zaircut.core.model.MediaType
import com.zaircut.core.model.newId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteOrder

/** Reads metadata of imported media without modifying it. */
class MediaProbe(private val context: Context) {

    suspend fun probe(uri: Uri, forcedType: MediaType? = null, origin: String? = null): MediaAsset? = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val mime = resolver.getType(uri) ?: guessMime(uri)
        val type = forcedType ?: when {
            mime?.startsWith("video") == true -> MediaType.VIDEO
            mime?.startsWith("image") == true -> MediaType.IMAGE
            mime?.startsWith("audio") == true -> MediaType.AUDIO
            else -> return@withContext null
        }
        var name = uri.lastPathSegment ?: "media"
        var size = 0L
        try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    name = c.getString(0) ?: name
                    size = c.getLong(1)
                }
            }
        } catch (_: Exception) {
        }
        when (type) {
            MediaType.IMAGE -> {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                val rotation = try {
                    resolver.openInputStream(uri)?.use { ExifInterface(it).rotationDegrees } ?: 0
                } catch (_: Exception) {
                    0
                }
                if (opts.outWidth <= 0) return@withContext null
                MediaAsset(newId(), uri.toString(), MediaType.IMAGE, name, mime, 0L, opts.outWidth, opts.outHeight, rotation,
                    hasAudio = false, sizeBytes = size, origin = origin)
            }
            else -> {
                val mmr = MediaMetadataRetriever()
                try {
                    mmr.setDataSource(context, uri)
                    val dur = (mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) * 1000L
                    val w = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                    val h = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                    val rot = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                    val hasAudio = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
                    val hasVideo = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes"
                    val transfer = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_COLOR_TRANSFER)?.toIntOrNull()
                    // ST2084 (PQ) = 6, HLG = 7 in MediaFormat.COLOR_TRANSFER_*.
                    val hdr = transfer == MediaFormat.COLOR_TRANSFER_ST2084 || transfer == MediaFormat.COLOR_TRANSFER_HLG
                    val fps = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)?.toFloatOrNull() ?: 0f
                    val realType = if (type == MediaType.VIDEO && !hasVideo) MediaType.AUDIO else type
                    if (dur <= 0L) return@withContext null
                    MediaAsset(newId(), uri.toString(), realType, name, mime, dur, w, h, rot, hasAudio = hasAudio || realType == MediaType.AUDIO,
                        hasVideo = hasVideo, sizeBytes = size, isHdr = hdr, frameRate = fps, origin = origin)
                } catch (e: Exception) {
                    null
                } finally {
                    mmr.release()
                }
            }
        }
    }

    private fun guessMime(uri: Uri): String? {
        val ext = uri.lastPathSegment?.substringAfterLast('.', "")?.lowercase() ?: return null
        return android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
    }

    /** True if the source is still readable (detects moved/deleted originals). */
    fun isAvailable(uri: String): Boolean = try {
        context.contentResolver.openFileDescriptor(Uri.parse(uri), "r")?.use { true } ?: false
    } catch (_: Exception) {
        false
    }

    /** Keeps read access to picked documents across restarts when the provider allows it. */
    fun persistPermission(uri: Uri) {
        try {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
            // Photo picker / some providers don't grant persistable access; the project then
            // copies the file (see ProjectRepository.copyIntoProject) or asks to relink later.
        }
    }
}

/** Thumbnails for timeline strips and project cards; memory LRU + disk cache. */
class Thumbnails(private val context: Context) {
    private val memory = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 16).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val dir = File(context.cacheDir, "thumbs").apply { mkdirs() }

    suspend fun frame(asset: MediaAsset, timeUs: Long, maxSide: Int = 160): Bitmap? = withContext(Dispatchers.IO) {
        val bucket = timeUs / 250_000L
        val key = "${asset.id}_${bucket}_$maxSide"
        memory.get(key)?.let { return@withContext it }
        val file = File(dir, "$key.jpg")
        if (file.exists()) {
            BitmapFactory.decodeFile(file.absolutePath)?.let { memory.put(key, it); return@withContext it }
        }
        val bmp = when (asset.type) {
            MediaType.IMAGE -> decodeImage(Uri.parse(asset.uri), maxSide)
            MediaType.VIDEO -> videoFrame(Uri.parse(asset.uri), timeUs, maxSide)
            MediaType.AUDIO -> null
        } ?: return@withContext null
        try {
            FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.JPEG, 80, it) }
        } catch (_: Exception) {
        }
        memory.put(key, bmp)
        bmp
    }

    private fun videoFrame(uri: Uri, timeUs: Long, maxSide: Int): Bitmap? {
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(context, uri)
            mmr.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, maxSide, maxSide)
        } catch (_: Exception) {
            null
        } finally {
            mmr.release()
        }
    }

    fun decodeImage(uri: Uri, maxSide: Int): Bitmap? = try {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        var sample = 1
        while (maxOf(opts.outWidth, opts.outHeight) / (sample * 2) >= maxSide) sample *= 2
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
    } catch (_: Exception) {
        null
    }

    fun cacheBytes(): Long = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    fun clear() {
        memory.evictAll()
        dir.listFiles()?.forEach { it.delete() }
    }
}

/** Extracts full-resolution frames (freeze frame, cover, palette transfer, auto color). */
object FrameGrabber {
    fun grab(context: Context, uri: Uri, timeUs: Long, maxSide: Int = 0): Bitmap? {
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(context, uri)
            if (maxSide > 0) mmr.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST, maxSide, maxSide)
            else mmr.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
        } catch (_: Exception) {
            null
        } finally {
            mmr.release()
        }
    }

    fun pixels(bmp: Bitmap, maxSide: Int = 96): IntArray {
        val k = maxSide.toFloat() / maxOf(bmp.width, bmp.height)
        val small = if (k < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * k).toInt().coerceAtLeast(1), (bmp.height * k).toInt().coerceAtLeast(1), true) else bmp
        val px = IntArray(small.width * small.height)
        small.getPixels(px, 0, small.width, 0, 0, small.width, small.height)
        if (small !== bmp) small.recycle()
        return px
    }

    fun savePng(bmp: Bitmap, file: File): File {
        file.parentFile?.mkdirs()
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return file
    }
}

/**
 * Decodes the audio of a media file to mono float PCM (downsampled) for waveforms, beat detection
 * and voice activity. Runs on a background thread with the platform decoders.
 */
object AudioDecoder {
    data class Pcm(val samples: FloatArray, val sampleRate: Int)

    fun decodeMono(context: Context, uri: Uri, startUs: Long = 0L, endUs: Long = Long.MAX_VALUE, targetRate: Int = 22050, maxSeconds: Int = 900): Pcm? {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(context, uri, null)
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: return null
            ex.selectTrack(track)
            if (startUs > 0) ex.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val format = ex.getTrackFormat(track)
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            val c = MediaCodec.createDecoderByType(mime)
            codec = c
            c.configure(format, null, null, 0)
            c.start()
            var srcRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val out = FloatArrayBuilder()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var acc = 0.0
            var step = srcRate.toDouble() / targetRate
            val limit = targetRate.toLong() * maxSeconds
            while (true) {
                if (!inputDone) {
                    val inIdx = c.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val buf = c.getInputBuffer(inIdx)!!
                        val n = ex.readSampleData(buf, 0)
                        if (n < 0 || ex.sampleTime > endUs) {
                            c.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            c.queueInputBuffer(inIdx, 0, n, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                val outIdx = c.dequeueOutputBuffer(info, 10_000)
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    srcRate = c.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = c.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    step = srcRate.toDouble() / targetRate
                } else if (outIdx >= 0) {
                    val ob = c.getOutputBuffer(outIdx)!!
                    if (info.size > 0 && info.presentationTimeUs >= startUs) {
                        ob.position(info.offset)
                        ob.limit(info.offset + info.size)
                        val sb = ob.order(ByteOrder.nativeOrder()).asShortBuffer()
                        val frames = sb.remaining() / channels.coerceAtLeast(1)
                        for (f in 0 until frames) {
                            acc += 1.0
                            if (acc >= step) {
                                acc -= step
                                var sum = 0f
                                for (ch in 0 until channels) sum += sb.get(f * channels + ch) / 32768f
                                out.add(sum / channels)
                            }
                        }
                    }
                    c.releaseOutputBuffer(outIdx, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0 || out.size >= limit) break
                }
            }
            return Pcm(out.toArray(), targetRate)
        } catch (e: Exception) {
            return null
        } finally {
            try { codec?.stop() } catch (_: Exception) {}
            codec?.release()
            ex.release()
        }
    }

    private class FloatArrayBuilder {
        private var data = FloatArray(1 shl 16)
        var size = 0
            private set

        fun add(v: Float) {
            if (size == data.size) data = data.copyOf(data.size * 2)
            data[size++] = v
        }

        fun toArray(): FloatArray = data.copyOf(size)
    }
}
