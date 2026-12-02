@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package com.zaircut.app.engine

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.provider.MediaStore
import androidx.media3.common.MimeTypes
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.zaircut.core.export.ExportKind
import com.zaircut.core.export.ExportPlanner
import com.zaircut.core.export.ExportSettings
import com.zaircut.core.export.VideoCodec
import com.zaircut.core.gif.GifEncoder
import com.zaircut.core.model.Project
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Runs exports with Media3 Transformer (hardware encoders when available). The project is never
 * modified: on error or cancel only the temporary output is removed.
 */
class ExportEngine(private val context: Context, private val factory: CompositionFactory) {

    sealed class State {
        data object Idle : State()
        data class Running(val percent: Int, val etaMs: Long?, val stage: String) : State()
        data class Done(val uri: Uri, val file: File?, val mime: String, val sizeBytes: Long, val width: Int, val height: Int) : State()
        data class Failed(val message: String, val code: String?) : State()
        data object Cancelled : State()
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state

    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var transformer: Transformer? = null
    private var tempFile: File? = null
    private var startedAt = 0L
    private var cancelled = false

    private val exportDir: File get() = File(context.getExternalFilesDir(null) ?: context.filesDir, "exports").apply { mkdirs() }

    fun freeBytes(): Long = StatFs(exportDir.absolutePath).availableBytes

    fun estimate(p: Project, s: ExportSettings): Long {
        val (w, h) = p.canvas.sizeForShortSide(s.shortSide)
        val vb = s.videoBitrate ?: ExportPlanner.recommendedBitrate(w, h, s.fps, s.codec)
        return when (s.kind) {
            ExportKind.GIF -> p.canvas.sizeForShortSide(s.gifShortSide).let { (gw, gh) -> ExportPlanner.estimateGifBytes(p.durationUs, gw, gh, s.gifFps) }
            else -> ExportPlanner.estimateSizeBytes(p.durationUs, vb, s.audioBitrate, s.kind)
        }
    }

    /** Must be called on the main thread. */
    fun start(project: Project, settings: ExportSettings) {
        cancel()
        cancelled = false
        val est = estimate(project, settings)
        if (!ExportPlanner.hasEnoughSpace(freeBytes(), est * 2)) {
            _state.value = State.Failed("Espacio insuficiente: se necesitan ~${ExportPlanner.formatBytes(est * 2)}, libres ${ExportPlanner.formatBytes(freeBytes())}", "NO_SPACE")
            return
        }
        val s = if (settings.stableMode) settings.copy(codec = VideoCodec.H264, shortSide = minOf(settings.shortSide, 1080), fps = minOf(settings.fps, 30)) else settings
        when (s.kind) {
            ExportKind.VIDEO, ExportKind.AUDIO_ONLY -> runTransformer(project, s, finalStep = null)
            ExportKind.GIF -> runTransformer(project, s.copy(kind = ExportKind.VIDEO, shortSide = s.gifShortSide, fps = s.gifFps, videoBitrate = 4_000_000)) { file ->
                encodeGif(file, project, s)
            }
            ExportKind.FRAME_PNG -> _state.value = State.Failed("Usa 'Guardar fotograma' desde el resultado", null)
        }
    }

    private fun runTransformer(project: Project, s: ExportSettings, finalStep: (suspend (File) -> Unit)?) {
        val (w, h) = project.canvas.sizeForShortSide(s.shortSide)
        val audioOnly = s.kind == ExportKind.AUDIO_ONLY
        val built = factory.build(project, CompositionFactory.Target(w, h, s.fps, hdrToSdr = s.hdrToSdr, watermark = s.watermark, audioOnly = audioOnly))
        val ext = if (audioOnly) "m4a" else "mp4"
        val out = File(exportDir, "export_${System.currentTimeMillis()}.$ext")
        tempFile = out
        val bitrate = s.videoBitrate ?: ExportPlanner.recommendedBitrate(w, h, s.fps, s.codec)
        val encoderFactory = DefaultEncoderFactory.Builder(context)
            .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(bitrate).build())
            .setEnableFallback(true)
            .build()
        val builder = Transformer.Builder(context)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .setEncoderFactory(encoderFactory)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    handler.removeCallbacksAndMessages(null)
                    transformer = null
                    if (cancelled) return
                    scope.launch {
                        try {
                            if (finalStep != null) {
                                _state.value = State.Running(90, null, "gif")
                                finalStep(out)
                            } else {
                                publish(out, if (audioOnly) MimeTypes.AUDIO_MP4 else MimeTypes.VIDEO_MP4, w, h)
                            }
                        } catch (e: Exception) {
                            _state.value = State.Failed(e.message ?: "Error al guardar", "SAVE_ERROR")
                        }
                    }
                }

                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    handler.removeCallbacksAndMessages(null)
                    transformer = null
                    out.delete()
                    if (!cancelled) _state.value = State.Failed(exportException.message ?: "Error de exportación", exportException.errorCodeName)
                }
            })
        if (!audioOnly) builder.setVideoMimeType(s.codec.mime)
        val t = builder.build()
        transformer = t
        startedAt = System.currentTimeMillis()
        _state.value = State.Running(0, null, if (audioOnly) "audio" else "video")
        t.start(built.composition, out.absolutePath)
        pollProgress()
    }

    private fun pollProgress() {
        handler.postDelayed(object : Runnable {
            override fun run() {
                val t = transformer ?: return
                val holder = ProgressHolder()
                val st = t.getProgress(holder)
                if (st == Transformer.PROGRESS_STATE_AVAILABLE) {
                    val pct = holder.progress.coerceIn(0, 100)
                    val cur = _state.value
                    val stage = (cur as? State.Running)?.stage ?: "video"
                    _state.value = State.Running(if (stage == "gif") pct * 9 / 10 else pct, ExportPlanner.etaMs(pct, System.currentTimeMillis() - startedAt), stage)
                }
                handler.postDelayed(this, 300)
            }
        }, 300)
    }

    fun cancel() {
        cancelled = true
        handler.removeCallbacksAndMessages(null)
        transformer?.cancel()
        transformer = null
        tempFile?.delete()
        tempFile = null
        if (_state.value is State.Running) _state.value = State.Cancelled
    }

    fun reset() {
        if (_state.value !is State.Running) _state.value = State.Idle
    }

    private suspend fun publish(file: File, mime: String, w: Int, h: Int) {
        val uri = withContext(Dispatchers.IO) { saveToGallery(file, mime) }
        _state.value = State.Done(uri, file, mime, file.length(), w, h)
    }

    /** Copies the result to the shared gallery (Movies/Music/Pictures/ZairCut). */
    fun saveToGallery(file: File, mime: String): Uri {
        val resolver = context.contentResolver
        val name = "ZairCut_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + "." + file.extension
        val (collection, dir) = when {
            mime.startsWith("video") -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) to Environment.DIRECTORY_MOVIES
            mime.startsWith("audio") -> MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) to Environment.DIRECTORY_MUSIC
            else -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) to Environment.DIRECTORY_PICTURES
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$dir/ZairCut")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: error("No se pudo crear el archivo en la galería")
        try {
            resolver.openOutputStream(uri)?.use { os -> file.inputStream().use { it.copyTo(os) } } ?: error("No se pudo escribir")
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        return uri
    }

    /** Copies an exported file into a user-chosen document (folder chosen with the system picker). */
    fun copyTo(file: File, target: Uri) {
        context.contentResolver.openOutputStream(target)?.use { os -> file.inputStream().use { it.copyTo(os) } }
    }

    private suspend fun encodeGif(video: File, project: Project, s: ExportSettings) {
        try {
            val gif = File(exportDir, video.nameWithoutExtension + ".gif")
            withContext(Dispatchers.Default) {
                val mmr = MediaMetadataRetriever()
                try {
                    mmr.setDataSource(video.absolutePath)
                    val durUs = (mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) * 1000
                    val (gw, gh) = project.canvas.sizeForShortSide(s.gifShortSide)
                    val stepUs = 1_000_000L / s.gifFps
                    BufferedOutputStream(FileOutputStream(gif)).use { os ->
                        val enc = GifEncoder(os, gw, gh, (100 / s.gifFps).coerceAtLeast(2))
                        var t = 0L
                        val px = IntArray(gw * gh)
                        while (t < durUs) {
                            val frame = mmr.getScaledFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST, gw, gh)
                            if (frame != null) {
                                val scaled = if (frame.width == gw && frame.height == gh) frame else Bitmap.createScaledBitmap(frame, gw, gh, true)
                                scaled.getPixels(px, 0, gw, 0, 0, gw, gh)
                                enc.addFrame(px)
                                if (scaled !== frame) scaled.recycle()
                                frame.recycle()
                            }
                            t += stepUs
                            _state.value = State.Running(90 + (10 * t / durUs.coerceAtLeast(1)).toInt().coerceAtMost(9), null, "gif")
                        }
                        enc.finish()
                    }
                } finally {
                    mmr.release()
                }
            }
            video.delete()
            val (gw, gh) = project.canvas.sizeForShortSide(s.gifShortSide)
            publish(gif, "image/gif", gw, gh)
        } catch (e: Exception) {
            _state.value = State.Failed(e.message ?: "GIF", "GIF_ERROR")
        }
    }

    /** Saves the frame at [timeUs] of an exported video as PNG in the gallery. */
    suspend fun saveFrame(video: File, timeUs: Long): Uri = withContext(Dispatchers.IO) {
        val mmr = MediaMetadataRetriever()
        val png = File(exportDir, "frame_${System.currentTimeMillis()}.png")
        try {
            mmr.setDataSource(video.absolutePath)
            val bmp = mmr.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST) ?: error("Sin fotograma")
            FileOutputStream(png).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bmp.recycle()
        } finally {
            mmr.release()
        }
        saveToGallery(png, "image/png").also { png.delete() }
    }

    fun clearExports() {
        exportDir.listFiles()?.forEach { it.delete() }
    }
}
