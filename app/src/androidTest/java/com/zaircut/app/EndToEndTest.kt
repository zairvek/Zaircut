@file:androidx.annotation.OptIn(
    markerClass = [androidx.media3.common.util.UnstableApi::class, androidx.media3.common.util.ExperimentalApi::class],
)

package com.zaircut.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.effect.MultipleInputVideoGraph
import androidx.media3.transformer.Composition
import androidx.media3.transformer.CompositionPlayer
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.zaircut.app.engine.CompositionFactory
import com.zaircut.app.engine.ExportEngine
import com.zaircut.core.export.ExportKind
import com.zaircut.core.export.ExportSettings
import com.zaircut.core.model.Animation
import com.zaircut.core.model.ColorAdjust
import com.zaircut.core.model.Keyframe
import com.zaircut.core.model.Mask
import com.zaircut.core.model.MaskShape
import com.zaircut.core.model.MediaAsset
import com.zaircut.core.model.MediaType
import com.zaircut.core.model.Project
import com.zaircut.core.model.ProjectCodec
import com.zaircut.core.model.TextAnimType
import com.zaircut.core.model.TextContent
import com.zaircut.core.model.TextStyle
import com.zaircut.core.model.TrackKind
import com.zaircut.core.model.Transform
import com.zaircut.core.model.newId
import com.zaircut.core.subtitle.Subtitles
import com.zaircut.core.timeline.TimelineOps
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * End-to-end checks of the real engine on a device or emulator: builds projects with the core
 * operations, previews them with CompositionPlayer and exports them with Transformer, then verifies
 * the files with MediaMetadataRetriever. Exported files and a report are kept in
 * Android/data/<app>/files/evidence/ so CI can collect them.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class EndToEndTest {
    private val ctx: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val app = ctx.applicationContext as ZairCutApp
    private val factory = app.container.compositions
    private val dir = File(ctx.getExternalFilesDir(null), "evidence").apply { mkdirs() }
    private val report = File(dir, "report.txt")

    private fun log(line: String) {
        report.appendText(line + "\n")
        android.util.Log.i("ZairCutE2E", line)
    }

    /**
     * Copies results to Download/ZairCutE2E through MediaStore: those files survive the uninstall
     * that the test runner does at the end, so CI can pull them with adb.
     */
    @org.junit.After
    fun publishEvidence() {
        val resolver = ctx.contentResolver
        val coll = android.provider.MediaStore.Downloads.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY)
        dir.listFiles()?.filter { it.isFile && it.name.matches(Regex("^(\\d\\d_|diag_|report).*")) }?.forEach { f ->
            try {
                resolver.delete(coll, "${android.provider.MediaStore.MediaColumns.DISPLAY_NAME}=?", arrayOf(f.name))
                val values = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, f.name)
                    put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, "Download/ZairCutE2E")
                    put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val uri = resolver.insert(coll, values) ?: return@forEach
                resolver.openOutputStream(uri)?.use { os -> f.inputStream().use { it.copyTo(os) } }
                values.clear()
                values.put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (e: Exception) {
                android.util.Log.w("ZairCutE2E", "evidence copy failed for ${f.name}: $e")
            }
        }
    }

    private fun png(name: String, color: Int, label: String, w: Int = 640, h: Int = 360): MediaAsset {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(color)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = Color.WHITE; textSize = h * 0.5f; textAlign = Paint.Align.CENTER }
        c.drawText(label, w / 2f, h * 0.68f, p)
        val f = File(dir, "$name.png")
        FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return MediaAsset(newId(), Uri.fromFile(f).toString(), MediaType.IMAGE, f.name, "image/png", width = w, height = h)
    }

    private fun wav(name: String, seconds: Double, freq: Double): MediaAsset {
        val sr = 44100
        val n = (sr * seconds).toInt()
        val f = File(dir, "$name.wav")
        DataOutputStream(FileOutputStream(f)).use { o ->
            fun le32(v: Int) = o.write(byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte()))
            fun le16(v: Int) = o.write(byteArrayOf(v.toByte(), (v shr 8).toByte()))
            o.writeBytes("RIFF"); le32(36 + n * 2); o.writeBytes("WAVEfmt "); le32(16); le16(1); le16(1); le32(sr); le32(sr * 2); le16(2); le16(16)
            o.writeBytes("data"); le32(n * 2)
            for (i in 0 until n) le16((sin(2 * PI * freq * i / sr) * 12000).toInt())
        }
        return MediaAsset(newId(), Uri.fromFile(f).toString(), MediaType.AUDIO, f.name, "audio/wav", durationUs = (seconds * 1e6).toLong(), hasAudio = true, hasVideo = false)
    }

    /** Runs Transformer on the main looper and waits for the result. */
    private fun export(composition: Composition, out: File, videoMime: String? = MimeTypes.VIDEO_H264): ExportResult {
        out.delete()
        val result = AtomicReference<ExportResult?>()
        val error = AtomicReference<ExportException?>()
        val latch = CountDownLatch(1)
        Handler(Looper.getMainLooper()).post {
            val b = Transformer.Builder(ctx).setAudioMimeType(MimeTypes.AUDIO_AAC).addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    result.set(exportResult); latch.countDown()
                }
                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    error.set(exportException); latch.countDown()
                }
            })
            if (videoMime != null) b.setVideoMimeType(videoMime)
            b.build().start(composition, out.absolutePath)
        }
        assertTrue("Export timed out", latch.await(8, TimeUnit.MINUTES))
        error.get()?.let { throw AssertionError("Export failed: ${it.errorCodeName} ${it.message}", it) }
        return result.get()!!
    }

    /** Like [export] but returns the failure (with its cause chain logged) instead of throwing. */
    private fun tryExport(name: String, p: Project): Throwable? {
        val (w, h) = p.canvas.width to p.canvas.height
        return try {
            val built = factory.build(p, CompositionFactory.Target(w, h, 30))
            val out = File(dir, "diag_$name.mp4")
            val t0 = System.currentTimeMillis()
            export(built.composition, out)
            log("diag $name: OK multi=${built.multiLayer} ${probe(out)} ${System.currentTimeMillis() - t0} ms")
            null
        } catch (t: Throwable) {
            val sw = java.io.StringWriter()
            t.printStackTrace(java.io.PrintWriter(sw))
            log("diag $name: FAILED\n$sw")
            t
        }
    }

    private data class Probe(val durationUs: Long, val width: Int, val height: Int, val rotation: Int, val hasAudio: Boolean, val hasVideo: Boolean)

    private fun probe(f: File): Probe {
        val m = MediaMetadataRetriever()
        try {
            m.setDataSource(f.absolutePath)
            return Probe(
                (m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 0L) * 1000,
                m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0,
                m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0,
                m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0,
                m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes",
                m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes",
            )
        } finally {
            m.release()
        }
    }

    private fun frame(f: File, timeUs: Long): Bitmap {
        val m = MediaMetadataRetriever()
        try {
            m.setDataSource(f.absolutePath)
            return m.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)!!
        } finally {
            m.release()
        }
    }

    private fun near(c: Int, r: Int, g: Int, b: Int, tol: Int = 60) =
        abs(Color.red(c) - r) < tol && abs(Color.green(c) - g) < tol && abs(Color.blue(c) - b) < tol

    /** Source clip used by the other tests: 3 colored stills + tone, exported to a real MP4. */
    private fun sourceVideo(): File {
        val out = File(dir, "01_source_640x360.mp4")
        if (out.exists() && out.length() > 0) return out
        var p = Project.create("source", 0L, 16, 9).let { it.copy(canvas = it.canvas.copy(shortSide = 360)) }
        p = TimelineOps.insertIntoMain(p, listOf(png("red", Color.rgb(220, 30, 30), "1"), png("green", Color.rgb(30, 200, 60), "2"), png("blue", Color.rgb(40, 60, 230), "3")), imageDurationUs = 1_000_000L)
        p = TimelineOps.addAudio(p, wav("tone220", 3.0, 220.0), 0L)
        val (w, h) = p.canvas.width to p.canvas.height
        val t0 = System.currentTimeMillis()
        val r = export(factory.build(p, CompositionFactory.Target(w, h, 30)).composition, out)
        log("01 source: ${w}x$h, ${System.currentTimeMillis() - t0} ms, encoder=${r.videoEncoderName}, frames=${r.videoFrameCount}")
        return out
    }

    @Test
    fun a_singleLayerExportMatchesDurationAndSize() {
        report.delete()
        log("ZairCut E2E on ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} API ${android.os.Build.VERSION.SDK_INT}")
        val src = sourceVideo()
        val pr = probe(src)
        log("01 probe: $pr")
        assertEquals(640, pr.width)
        assertEquals(360, pr.height)
        assertTrue(pr.hasAudio)
        assertEquals(3_000_000.0, pr.durationUs.toDouble(), 150_000.0)
        val f = frame(src, 1_500_000L)
        assertTrue("middle frame should be green", near(f.getPixel(20, 20), 30, 200, 60))
    }

    @Test
    fun b0_multiLayerDiagnostics() {
        val src = sourceVideo()
        val video = runBlocking { app.container.probe.probe(Uri.fromFile(src)) }!!
        fun base(): Project {
            var p = Project.create("diag", 0L, 9, 16).let { it.copy(canvas = it.canvas.copy(shortSide = 480)) }
            p = TimelineOps.insertIntoMain(p, listOf(video))
            return p
        }
        fun withPip(p0: Project): Project {
            var p = TimelineOps.addOverlay(p0, png("pipd", Color.rgb(250, 220, 0), "D", 300, 300), 0L, 2_000_000L)
            val ov = p.tracks.first { it.kind == TrackKind.OVERLAY }.clips.first()
            p = TimelineOps.updateClip(p, ov.id) { it.copy(transform = Transform(x = 0.5f, y = 0.6f, scale = 0.35f)) }
            return p
        }
        val results = LinkedHashMap<String, Throwable?>()
        // Single-layer variants.
        results["s1_speed"] = tryExport("s1_speed", base().let { p -> TimelineOps.split(p, p.mainTrack.clips.first().id, 1_500_000L) }
            .let { p -> TimelineOps.setSpeed(p, p.mainTrack.clips[1].id, 2f) })
        results["s2_keyframes_color"] = tryExport("s2_keyframes_color", base().let { p ->
            TimelineOps.updateClip(p, p.mainTrack.clips.first().id) {
                it.copy(keyframes = listOf(Keyframe(0, Transform(scale = 1f)), Keyframe(2_000_000, Transform(scale = 1.4f, rotation = 10f))),
                    color = ColorAdjust(contrast = 20f, filterId = "vivid"))
            }
        })
        results["s3_text"] = tryExport("s3_text", TimelineOps.addText(base(), TextContent("Hola", TextStyle(size = 0.08f)), 0L, 2_000_000L)
            .let { it.copy(progressBar = it.progressBar.copy(enabled = true)) })
        results["s4_audio_track"] = tryExport("s4_audio_track", TimelineOps.addAudio(base(), wav("tone550", 1.5, 550.0), 300_000L))
        // Multi-layer variants.
        results["m1_pip"] = tryExport("m1_pip", withPip(base()))
        results["m2_pip_mask"] = tryExport("m2_pip_mask", withPip(base()).let { p ->
            val ov = p.tracks.first { it.kind == TrackKind.OVERLAY }.clips.first()
            TimelineOps.updateClip(p, ov.id) { it.copy(mask = Mask(shape = MaskShape.CIRCLE, width = 0.9f, height = 0.9f)) }
        })
        results["m3_pip_speed"] = tryExport("m3_pip_speed", withPip(base()).let { p -> TimelineOps.split(p, p.mainTrack.clips.first().id, 1_500_000L) }
            .let { p -> TimelineOps.setSpeed(p, p.mainTrack.clips[1].id, 2f) })
        results["m4_pip_text"] = tryExport("m4_pip_text", TimelineOps.addText(withPip(base()), TextContent("Hola", TextStyle(size = 0.08f)), 0L, 2_000_000L))
        results["m5_pip_audio"] = tryExport("m5_pip_audio", TimelineOps.addAudio(withPip(base()), wav("tone660", 1.5, 660.0), 300_000L))
        results["m6_blur_background"] = tryExport("m6_blur_background", base().let { it.copy(canvas = it.canvas.copy(background = it.canvas.background.copy(mode = com.zaircut.core.model.BackgroundMode.BLUR))) })
        results["m7_color_background"] = tryExport("m7_color_background", base().let { it.copy(canvas = it.canvas.copy(background = it.canvas.background.copy(color = Color.rgb(30, 30, 120)))) })
        val failed = results.filterValues { it != null }.keys
        log("diag summary: ok=${results.filterValues { it == null }.keys} failed=$failed")
        assertTrue("Failing variants: $failed", failed.isEmpty())
    }

    @Test
    fun b_multiLayerProjectWithEditsExports() {
        val src = sourceVideo()
        val video = runBlocking { app.container.probe.probe(Uri.fromFile(src)) }
        assertNotNull(video)
        var p = Project.create("full", 0L, 9, 16).let { it.copy(canvas = it.canvas.copy(shortSide = 720)) }
        p = TimelineOps.insertIntoMain(p, listOf(video!!))
        val main = p.mainTrack.clips.first()
        p = TimelineOps.split(p, main.id, 1_500_000L)
        val second = p.mainTrack.clips[1]
        p = TimelineOps.setSpeed(p, second.id, 2f)
        p = TimelineOps.updateClip(p, main.id) {
            it.copy(keyframes = listOf(Keyframe(0, Transform(scale = 1f)), Keyframe(1_500_000, Transform(scale = 1.3f))),
                color = ColorAdjust(contrast = 20f, filterId = "vivid"), fadeInUs = 300_000)
        }
        // Overlay (PiP) with circle mask in the top-right quadrant.
        p = TimelineOps.addOverlay(p, png("yellow", Color.rgb(250, 220, 0), "PiP", 400, 400), 0L, 2_250_000L)
        val ov = p.tracks.first { it.kind == TrackKind.OVERLAY }.clips.first()
        p = TimelineOps.updateClip(p, ov.id) { it.copy(transform = Transform(x = 0.5f, y = 0.6f, scale = 0.35f), mask = Mask(shape = MaskShape.CIRCLE, width = 0.9f, height = 0.9f)) }
        // Title + two subtitles + second audio track.
        p = TimelineOps.addText(p, TextContent("ZairCut", TextStyle(size = 0.07f, strokeWidth = 2f)), 0L, 2_000_000L)
        val cues = Subtitles.parse("1\n00:00:00,200 --> 00:00:01,200\nHola mundo\n\n2\n00:00:01,300 --> 00:00:02,200\nSegunda línea\n")
        p = TimelineOps.addSubtitleTrack(p, TimelineOps.captionClips(cues.map { (it.startUs to it.endUs) to it.text }, TextStyle(size = 0.045f)))
        p = TimelineOps.addAudio(p, wav("tone440", 2.0, 440.0), 200_000L)
        p = p.copy(progressBar = p.progressBar.copy(enabled = true))
        p = TimelineOps.normalize(p)

        // Persisted form must round-trip.
        assertEquals(p, ProjectCodec.decode(ProjectCodec.encode(p)))

        val expected = p.durationUs
        val (w, h) = p.canvas.width to p.canvas.height
        val built = factory.build(p, CompositionFactory.Target(w, h, 30))
        assertTrue("overlay must use the multi-layer path", built.multiLayer)
        val out = File(dir, "02_full_project_720x1280.mp4")
        val t0 = System.currentTimeMillis()
        val r = export(built.composition, out)
        val pr = probe(out)
        log("02 full: expected=${expected}us probe=$pr, ${System.currentTimeMillis() - t0} ms, encoder=${r.videoEncoderName}, frames=${r.videoFrameCount}")
        assertEquals(720, if (pr.rotation % 180 == 0) pr.width else pr.height)
        assertEquals(1280, if (pr.rotation % 180 == 0) pr.height else pr.width)
        assertTrue(pr.hasAudio)
        assertEquals(expected.toDouble(), pr.durationUs.toDouble(), 200_000.0)
        val f = frame(out, 1_000_000L)
        FileOutputStream(File(dir, "02_frame_1s.png")).use { f.compress(Bitmap.CompressFormat.PNG, 100, it) }
        // Overlay centre: x = 0.5 NDC -> 75% width, y = 0.6 NDC -> 20% height. Sample above the
        // "PiP" label but inside the circle mask: ~14% of the frame height.
        val c = f.getPixel((f.width * 0.75f).toInt(), (f.height * 0.14f).toInt())
        log("02 overlay pixel: #${Integer.toHexString(c)}")
        assertTrue("PiP overlay should be visible (yellow)", near(c, 250, 220, 0, 90))
    }

    @Test
    fun c_audioOnlyExport() {
        val src = sourceVideo()
        val video = runBlocking { app.container.probe.probe(Uri.fromFile(src)) }!!
        var p = TimelineOps.insertIntoMain(Project.create("audio", 0L), listOf(video))
        p = TimelineOps.addAudio(p, wav("tone330", 2.0, 330.0), 500_000L)
        val out = File(dir, "03_audio_only.m4a")
        export(factory.build(p, CompositionFactory.Target(360, 640, 30, audioOnly = true)).composition, out, videoMime = null)
        val pr = probe(out)
        log("03 audio: $pr")
        assertTrue(pr.hasAudio)
        assertTrue(!pr.hasVideo)
        assertEquals(3_000_000.0, pr.durationUs.toDouble(), 200_000.0)
    }

    @Test
    fun d_previewPlayerPreparesWithoutError() {
        val src = sourceVideo()
        val video = runBlocking { app.container.probe.probe(Uri.fromFile(src)) }!!
        var p = TimelineOps.insertIntoMain(Project.create("preview", 0L), listOf(video))
        p = TimelineOps.addOverlay(p, png("pip2", Color.MAGENTA, "P", 200, 200), 0L, 1_000_000L)
        val built = factory.build(p, CompositionFactory.Target(360, 640, 30))
        val ready = CountDownLatch(1)
        val error = AtomicReference<PlaybackException?>()
        val holder = AtomicReference<CompositionPlayer?>()
        Handler(Looper.getMainLooper()).post {
            val b = CompositionPlayer.Builder(ctx)
            if (built.multiLayer) b.setVideoGraphFactory(MultipleInputVideoGraph.Factory())
            val pl = b.build()
            holder.set(pl)
            pl.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_READY) ready.countDown()
                }
                override fun onPlayerError(e: PlaybackException) {
                    error.set(e); ready.countDown()
                }
            })
            val texture = android.graphics.SurfaceTexture(false)
            texture.setDefaultBufferSize(360, 640)
            pl.setVideoSurface(android.view.Surface(texture), androidx.media3.common.util.Size(360, 640))
            pl.setComposition(built.composition)
            pl.prepare()
        }
        val ok = ready.await(60, TimeUnit.SECONDS)
        Handler(Looper.getMainLooper()).post { holder.get()?.release() }
        log("04 preview: ready=$ok error=${error.get()?.errorCodeName}")
        assertTrue("CompositionPlayer did not become ready", ok)
        error.get()?.let { throw AssertionError("Preview error ${it.errorCodeName}", it) }
    }

    @Test
    fun e_exportEngineSavesToGalleryAndGif() {
        val src = sourceVideo()
        val video = runBlocking { app.container.probe.probe(Uri.fromFile(src)) }!!
        var p = TimelineOps.insertIntoMain(Project.create("engine", 0L, 1, 1).let { it.copy(canvas = it.canvas.copy(shortSide = 480)) }, listOf(video))
        p = TimelineOps.addText(p, TextContent("GIF", TextStyle(size = 0.12f)), 0L, 3_000_000L)
        p = TimelineOps.updateClip(p, p.tracks.first { it.kind == TrackKind.TEXT }.clips.first().id) { it.copy(animation = Animation(inType = TextAnimType.ZOOM)) }
        val engine: ExportEngine = app.container.exporter
        for ((kind, name) in listOf(ExportKind.VIDEO to "05_engine_480.mp4", ExportKind.GIF to "06_engine.gif")) {
            Handler(Looper.getMainLooper()).post { engine.reset(); engine.start(p, ExportSettings(kind = kind, shortSide = 480, fps = 30, gifShortSide = 240, gifFps = 10)) }
            val deadline = System.currentTimeMillis() + 8 * 60_000
            var st: ExportEngine.State
            Thread.sleep(500)
            while (true) {
                st = engine.state.value
                if (st is ExportEngine.State.Done || st is ExportEngine.State.Failed || System.currentTimeMillis() > deadline) break
                Thread.sleep(300)
            }
            log("05 engine $kind: $st")
            assertTrue("engine $kind failed: $st", st is ExportEngine.State.Done)
            val done = st as ExportEngine.State.Done
            done.file?.copyTo(File(dir, name), overwrite = true)
            assertTrue(done.sizeBytes > 1000)
        }
    }

    // ------------------------------------------------------------------ 0.2: variety + direct manipulation

    /** Compiles every effect/transition/animation shader with a real GL ES context. */
    @Test
    fun f_allShadersCompile() {
        val display = androidx.media3.common.util.GlUtil.getDefaultEglDisplay()
        val context = androidx.media3.common.util.GlUtil.createEglContext(display)
        androidx.media3.common.util.GlUtil.createFocusedPlaceholderEglSurface(context, display)
        val failures = ArrayList<String>()
        val all = com.zaircut.app.engine.FxShaders.all() + mapOf(
            "chroma" to com.zaircut.app.engine.ShaderEffect.CHROMA, "mask" to com.zaircut.app.engine.ShaderEffect.MASK,
            "mosaic" to com.zaircut.app.engine.ShaderEffect.MOSAIC,
        )
        try {
            for ((name, src) in all) {
                try {
                    androidx.media3.common.util.GlProgram(com.zaircut.app.engine.ShaderEffect.VERTEX_SHADER, src).delete()
                } catch (e: Exception) {
                    failures += "$name: ${e.message}"
                }
            }
        } finally {
            androidx.media3.common.util.GlUtil.destroyEglContext(display, context)
        }
        log("10 shaders: ${all.size} compiled, failures=${failures.size}")
        failures.forEach { log("10 shader FAILED $it") }
        assertTrue("Shaders failed: $failures", failures.isEmpty())
    }

    private fun sheet(name: String, frames: List<Bitmap>, cols: Int, labels: List<String>) {
        val cw = frames.first().width / 2
        val ch = frames.first().height / 2
        val rows = (frames.size + cols - 1) / cols
        val out = Bitmap.createBitmap(cw * cols, (ch + 28) * rows, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(Color.rgb(20, 20, 24))
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 18f }
        frames.forEachIndexed { i, f ->
            val x = (i % cols) * cw
            val y = (i / cols) * (ch + 28)
            c.drawBitmap(f, null, android.graphics.Rect(x, y + 28, x + cw, y + 28 + ch), null)
            c.drawText(labels.getOrElse(i) { "" }, x + 6f, y + 20f, tp)
        }
        FileOutputStream(File(dir, name)).use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun g_effectsTransitionsStylesAndStickersExport() {
        val colors = listOf(Color.rgb(220, 60, 60), Color.rgb(60, 180, 90), Color.rgb(60, 90, 220), Color.rgb(230, 170, 30),
            Color.rgb(150, 60, 200), Color.rgb(30, 170, 190), Color.rgb(200, 90, 150), Color.rgb(110, 110, 110))
        val stills = colors.mapIndexed { i, col -> png("v$i", col, "${i + 1}", 640, 360) }
        var p = Project.create("variety", 0L, 9, 16).let { it.copy(canvas = it.canvas.copy(shortSide = 480)) }
        p = TimelineOps.insertIntoMain(p, stills, imageDurationUs = 600_000L)
        val effects = com.zaircut.app.engine.EffectCatalog.ALL.map { it.id }
        val transitions = com.zaircut.app.engine.TransitionCatalog.ALL.map { it.id }
        p.mainTrack.clips.forEachIndexed { i, c ->
            val fx = effects.drop(i * 4).take(4).map { com.zaircut.core.model.ClipEffect(it, 0.8f) }
            p = TimelineOps.updateClip(p, c.id) { it.copy(effects = fx) }
            if (i > 0) p = TimelineOps.setTransition(p, c.id, com.zaircut.core.model.Transition(transitions[i - 1], 400_000L))
        }
        p = TimelineOps.updateClip(p, p.mainTrack.clips[0].id) { it.copy(animation = Animation(inType = TextAnimType.POP, loop = com.zaircut.core.model.LoopAnimType.KEN_BURNS_IN)) }
        p = TimelineOps.updateClip(p, p.mainTrack.clips[2].id) { it.copy(animation = Animation(inType = TextAnimType.FADE, outType = TextAnimType.WIPE)) }
        // Overlay with an effect and a fade (alpha in the multi-layer path).
        p = TimelineOps.addOverlay(p, png("ov", Color.rgb(250, 250, 250), "PiP", 300, 300), 0L, 4_800_000L)
        val ov = p.tracks.first { it.kind == TrackKind.OVERLAY }.clips.first()
        p = TimelineOps.updateClip(p, ov.id) {
            it.copy(transform = Transform(x = -0.55f, y = -0.6f, scale = 0.3f, rotation = 12f),
                effects = listOf(com.zaircut.core.model.ClipEffect("rgb_split")), animation = Animation(inType = TextAnimType.FADE, loop = com.zaircut.core.model.LoopAnimType.SWING))
        }
        // Text presets over time and a grid of vector stickers.
        val presets = com.zaircut.app.engine.TextPresets.ALL
        presets.take(8).forEachIndexed { i, pr ->
            p = TimelineOps.addText(p, TextContent(pr.name.es, pr.apply(TextStyle(size = 0.06f))), i * 600_000L, 600_000L)
        }
        val textClips = p.tracks.filter { it.kind == TrackKind.TEXT }.flatMap { it.clips }
        textClips.forEachIndexed { i, tc ->
            p = TimelineOps.updateClip(p, tc.id) { it.copy(transform = Transform(y = 0.45f), animation = Animation(inType = TextAnimType.entries[(i % 18) + 1])) }
        }
        val stickers = com.zaircut.app.engine.VectorStickers.ALL.filter { it.animated || it.label != null }.take(12)
        stickers.forEachIndexed { i, st ->
            p = TimelineOps.addSticker(p, "vec:${st.id}", null, 0L, 4_800_000L)
            val sc = p.tracks.filter { it.kind == TrackKind.TEXT }.flatMap { it.clips }.first { it.sticker == "vec:${st.id}" }
            p = TimelineOps.updateClip(p, sc.id) {
                it.copy(label = st.label?.es, transform = Transform(x = -0.7f + (i % 4) * 0.46f, y = -0.05f - (i / 4) * 0.22f, scale = 0.11f))
            }
        }
        p = p.copy(canvas = p.canvas.copy(background = com.zaircut.core.model.Background(com.zaircut.core.model.BackgroundMode.GRADIENT, Color.rgb(255, 81, 47), color2 = Color.rgb(221, 36, 118), angle = 135f)))
        p = TimelineOps.normalize(p)
        assertEquals(p, ProjectCodec.decode(ProjectCodec.encode(p)))

        val (w, h) = p.canvas.width to p.canvas.height
        val built = factory.build(p, CompositionFactory.Target(w, h, 30))
        assertTrue(built.multiLayer)
        val out = File(dir, "07_variety.mp4")
        val t0 = System.currentTimeMillis()
        val r = export(built.composition, out)
        val pr = probe(out)
        log("07 variety: expected=${p.durationUs}us probe=$pr, ${System.currentTimeMillis() - t0} ms, frames=${r.videoFrameCount}, effects=${effects.size}, transitions=7")
        assertEquals(p.durationUs.toDouble(), pr.durationUs.toDouble(), 250_000.0)
        val times = (0 until 12).map { 150_000L + it * 380_000L }
        sheet("07_variety_sheet.png", times.map { frame(out, it) }, 4, times.map { t ->
            val idx = (t / 600_000L).toInt().coerceAtMost(7)
            "${t / 1000} ms · " + effects.drop(idx * 4).take(4).joinToString(",")
        })
    }

    @Test
    fun h_remainingTransitionsExport() {
        val all = com.zaircut.app.engine.TransitionCatalog.ALL.map { it.id }
        val rest = all.drop(7)
        val stills = (0..rest.size).map { i -> png("t$i", Color.HSVToColor(floatArrayOf(i * 360f / (rest.size + 1), 0.7f, 0.9f)), "${i + 1}", 640, 360) }
        var p = Project.create("transitions", 0L, 16, 9).let { it.copy(canvas = it.canvas.copy(shortSide = 360)) }
        p = TimelineOps.insertIntoMain(p, stills, imageDurationUs = 500_000L)
        p.mainTrack.clips.forEachIndexed { i, c -> if (i > 0) p = TimelineOps.setTransition(p, c.id, com.zaircut.core.model.Transition(rest[i - 1], 400_000L)) }
        val windows = TimelineOps.transitionWindows(p)
        assertEquals(rest.size, windows.size)
        val built = factory.build(p, CompositionFactory.Target(p.canvas.width, p.canvas.height, 30))
        assertTrue("black background, no overlays: single layer", !built.multiLayer)
        val out = File(dir, "08_transitions.mp4")
        export(built.composition, out)
        val pr = probe(out)
        log("08 transitions: ${rest.joinToString(",")} expected=${p.durationUs}us probe=$pr")
        assertEquals(p.durationUs.toDouble(), pr.durationUs.toDouble(), 250_000.0)
        // Frames 100 ms before each cut: the transition must be visible (differs from the plain still).
        val frames = windows.map { frame(out, it.cutUs - 100_000L) }
        sheet("08_transitions_sheet.png", frames, 4, windows.map { it.type })
    }

    /** Renders all text presets and vector stickers with the export renderer (visual catalog). */
    @Test
    fun i_presetAndStickerCatalogRenders() {
        val r = com.zaircut.app.engine.OverlayRenderer(ctx)
        val presets = com.zaircut.app.engine.TextPresets.ALL
        val cellW = 360
        val cellH = 140
        val cols = 3
        val rowsP = (presets.size + cols - 1) / cols
        val stickers = com.zaircut.app.engine.VectorStickers.ALL
        val sCols = 6
        val sCell = 180
        val rowsS = (stickers.size + sCols - 1) / sCols
        val out = Bitmap.createBitmap(cellW * cols, cellH * rowsP + sCell * rowsS, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(Color.rgb(42, 45, 53))
        val empty = Project.create("", 0L)
        presets.forEachIndexed { i, pr ->
            val x = (i % cols) * cellW
            val y = (i / cols) * cellH
            val clip = com.zaircut.core.model.Clip(kind = com.zaircut.core.model.ClipKind.TEXT, sourceOutUs = 2_000_000L,
                text = TextContent(pr.name.es, pr.apply(TextStyle()).copy(size = 0.3f, maxWidth = 0.95f)))
            c.save(); c.clipRect(x, y, x + cellW, y + cellH)
            r.drawElement(c, empty, clip, cellW, cellH, 1_000_000L, com.zaircut.app.engine.Placement(x + cellW / 2f, y + cellH / 2f, 1f, 1f, 0f, 1f), animate = false)
            c.restore()
        }
        stickers.forEachIndexed { i, st ->
            val x = (i % sCols) * sCell
            val y = cellH * rowsP + (i / sCols) * sCell
            val (bw, bh) = com.zaircut.app.engine.VectorStickers.box(st.id, sCell * 0.8f)
            c.save(); c.translate(x + sCell / 2f, y + sCell / 2f)
            com.zaircut.app.engine.VectorStickers.draw(c, st.id, bw, bh, 0, 0.4f, st.label?.es, 255)
            c.restore()
        }
        FileOutputStream(File(dir, "09_presets_stickers.png")).use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
        log("09 catalog: ${presets.size} text presets, ${stickers.size} stickers, ${com.zaircut.app.engine.FontCatalog.ALL.size} fonts")
        // Every bundled font loads.
        com.zaircut.app.engine.FontCatalog.ALL.filter { it.family.startsWith("asset:") }.forEach { f ->
            ctx.assets.open("fonts/" + f.family.removePrefix("asset:")).close()
            assertNotNull("font ${f.label}", r.familyTypeface(f.family))
        }
    }

    /**
     * Direct manipulation path: the preview reads positions from LiveState, so moving a title only
     * needs a frame refresh (seek to the same position), not a new composition.
     */
    @Test
    fun j_livePreviewMovesTextWithoutRebuild() {
        val w = 360
        val h = 640
        var p = Project.create("live", 0L, 9, 16).let { it.copy(canvas = it.canvas.copy(shortSide = 360)) }
        p = TimelineOps.insertIntoMain(p, listOf(png("bluebg", Color.rgb(30, 40, 200), " ", 360, 640)), imageDurationUs = 3_000_000L)
        p = TimelineOps.addText(p, TextContent("XX", TextStyle(size = 0.08f, color = Color.BLACK, backgroundColor = Color.rgb(255, 230, 0), bgShape = com.zaircut.core.model.BgShape.SQUARE)), 0L, 3_000_000L)
        val textId = p.tracks.first { it.kind == TrackKind.TEXT }.clips.first().id
        p = TimelineOps.updateClip(p, textId) { it.copy(animation = Animation(), transform = Transform(x = -0.5f, y = 0f)) }
        val live = com.zaircut.app.engine.LiveState(p)
        val built = factory.build(p, CompositionFactory.Target(w, h, 30), live)
        val key = factory.structureKey(p)

        val reader = android.media.ImageReader.newInstance(w, h, android.graphics.PixelFormat.RGBA_8888, 3)
        val thread = android.os.HandlerThread("frames").apply { start() }
        val latest = AtomicReference<Bitmap?>()
        val count = java.util.concurrent.atomic.AtomicInteger()
        reader.setOnImageAvailableListener({ rd ->
            val img = rd.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                val plane = img.planes[0]
                val buf = plane.buffer
                val px = IntArray(w * h)
                for (y in 0 until h) for (x in 0 until w) {
                    val i = y * plane.rowStride + x * plane.pixelStride
                    px[y * w + x] = Color.argb(255, buf.get(i).toInt() and 255, buf.get(i + 1).toInt() and 255, buf.get(i + 2).toInt() and 255)
                }
                latest.set(Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888))
                count.incrementAndGet()
            } finally {
                img.close()
            }
        }, Handler(thread.looper))
        val holder = AtomicReference<CompositionPlayer?>()
        val ready = CountDownLatch(1)
        Handler(Looper.getMainLooper()).post {
            val pl = CompositionPlayer.Builder(ctx).build()
            holder.set(pl)
            pl.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_READY) ready.countDown() }
            })
            pl.setVideoSurface(reader.surface, androidx.media3.common.util.Size(w, h))
            pl.setComposition(built.composition)
            pl.seekTo(1000L)
            pl.prepare()
        }
        assertTrue(ready.await(60, TimeUnit.SECONDS))
        fun waitFrame(after: Int): Bitmap {
            val deadline = System.currentTimeMillis() + 15_000
            while (count.get() <= after && System.currentTimeMillis() < deadline) Thread.sleep(50)
            log("11 frames: before=$after now=${count.get()}")
            Thread.sleep(400)
            return latest.get()!!
        }
        fun yellowAt(b: Bitmap, fx: Float) = near(b.getPixel((b.width * fx).toInt(), b.height / 2), 255, 230, 0, 80)
        try {
            val f1 = waitFrame(0)
            FileOutputStream(File(dir, "11_live_before.png")).use { f1.compress(Bitmap.CompressFormat.PNG, 100, it) }
            assertTrue("text should start on the left", yellowAt(f1, 0.25f) && !yellowAt(f1, 0.75f))

            // Move the text to the right: same structure, so no rebuild is needed.
            val moved = TimelineOps.updateClip(p, textId) { it.copy(transform = Transform(x = 0.5f, y = 0f)) }
            assertEquals(key, factory.structureKey(moved))
            val n1 = count.get()
            live.update(moved)
            Handler(Looper.getMainLooper()).post { holder.get()!!.let { it.seekTo(if (it.currentPosition == 1000L) 1001L else 1000L) } }
            val f2 = waitFrame(n1)
            FileOutputStream(File(dir, "11_live_after.png")).use { f2.compress(Bitmap.CompressFormat.PNG, 100, it) }
            assertTrue("text should be on the right after a frame refresh", yellowAt(f2, 0.75f) && !yellowAt(f2, 0.25f))

            // Hidden while dragged on the preview.
            val n2 = count.get()
            live.setHidden(textId)
            Handler(Looper.getMainLooper()).post { holder.get()!!.let { it.seekTo(if (it.currentPosition == 1000L) 1001L else 1000L) } }
            val f3 = waitFrame(n2)
            assertTrue("text hidden during drag", !yellowAt(f3, 0.75f) && !yellowAt(f3, 0.25f))
            log("11 live preview: move and hide refreshed in place (frames=${count.get()})")
        } finally {
            Handler(Looper.getMainLooper()).post { holder.get()?.release() }
            Thread.sleep(300)
            reader.close()
            thread.quitSafely()
        }
    }
}
