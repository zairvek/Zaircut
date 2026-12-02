package com.zaircut.core

import com.zaircut.core.anim.Keyframes
import com.zaircut.core.audio.BeatDetector
import com.zaircut.core.audio.GainEnvelope
import com.zaircut.core.audio.VoiceActivity
import com.zaircut.core.audio.Waveform
import com.zaircut.core.color.ColorPipeline
import com.zaircut.core.color.CubeLut
import com.zaircut.core.color.Filters
import com.zaircut.core.color.PaletteTransfer
import com.zaircut.core.export.ExportPlanner
import com.zaircut.core.export.VideoCodec
import com.zaircut.core.gif.GifEncoder
import com.zaircut.core.json.Json
import com.zaircut.core.model.Animation
import com.zaircut.core.model.ColorAdjust
import com.zaircut.core.model.Easing
import com.zaircut.core.model.Keyframe
import com.zaircut.core.model.ProjectCodec
import com.zaircut.core.model.TextAnimType
import com.zaircut.core.model.TextContent
import com.zaircut.core.model.Transform
import com.zaircut.core.montage.AutoMontage
import com.zaircut.core.montage.CaptionHeuristics
import com.zaircut.core.speed.SpeedCurve
import com.zaircut.core.subtitle.Subtitles
import com.zaircut.core.timeline.TimelineOps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class JsonAndCodecTest {
    @Test
    fun jsonRoundTrip() {
        val v = mapOf("a" to 1L, "b" to listOf(1.5, "x\"y\n", null, true), "ñ" to mapOf("emoji" to "🔥"))
        val s = Json.stringify(v, 2)
        assertEquals(v, Json.parse(s))
    }

    @Test
    fun projectRoundTripKeepsEverything() {
        var p = baseProject()
        p = TimelineOps.addText(p, TextContent("Título", isSubtitle = false), 1_000_000L)
        p = TimelineOps.addOverlay(p, video("ov", 3), 2_000_000L)
        val a = p.mainTrack.clips[0].id
        p = TimelineOps.updateClip(p, a) {
            it.copy(color = ColorAdjust(contrast = 20f, filterId = "noir"), keyframes = listOf(Keyframe(0, Transform(scale = 1.2f), Easing.EASE_IN_OUT)),
                fadeInUs = 300_000, volume = 0.7f)
        }
        p = TimelineOps.setSpeedCurve(p, p.mainTrack.clips[1].id, "hero", SpeedCurve.PRESETS.getValue("hero"))
        val decoded = ProjectCodec.decode(ProjectCodec.encode(p))
        assertEquals(p, decoded)
    }

    @Test
    fun newerFormatIsRejected() {
        val text = ProjectCodec.encode(baseProject()).replace("\"formatVersion\": 1", "\"formatVersion\": 99")
        var thrown = false
        try { ProjectCodec.decode(text) } catch (e: ProjectCodec.UnsupportedVersionException) { thrown = true }
        assertTrue(thrown)
    }
}

class SpeedAndKeyframeTest {
    @Test
    fun flatCurveMatchesConstantSpeed() {
        val pts = listOf(SpeedCurve.Point(0f, 0.5f), SpeedCurve.Point(1f, 0.5f))
        assertEquals(20_000_000.0, SpeedCurve.outputDurationUs(10_000_000L, pts).toDouble(), 1_000.0)
    }

    @Test
    fun inverseMappingRoundTrip() {
        val pts = SpeedCurve.PRESETS.getValue("montage")
        val src = 8_000_000L
        for (s in listOf(0L, 1_000_000L, 3_333_000L, 7_999_000L)) {
            val out = SpeedCurve.sourceToOutputUs(s, src, pts)
            val back = SpeedCurve.outputToSourceUs(out, src, pts)
            assertEquals(s.toDouble(), back.toDouble(), 30_000.0)
        }
    }

    @Test
    fun segmentsPreserveDuration() {
        val pts = SpeedCurve.PRESETS.getValue("bullet")
        val src = 6_000_000L
        val total = SpeedCurve.segments(src, pts).sumOf { (it.sourceEndUs - it.sourceStartUs) / it.speed.toDouble() }
        assertEquals(SpeedCurve.outputDurationUs(src, pts).toDouble(), total, 20_000.0)
    }

    @Test
    fun keyframeInterpolation() {
        val k = listOf(Keyframe(0, Transform(x = 0f)), Keyframe(1_000_000, Transform(x = 1f)), Keyframe(2_000_000, Transform(x = 1f), Easing.HOLD))
        assertEquals(0.5f, Keyframes.evaluate(k, 500_000, Transform()).x, 0.001f)
        assertEquals(0f, Keyframes.evaluate(k, -5, Transform()).x, 0.001f)
        val eased = listOf(Keyframe(0, Transform(x = 0f), Easing.EASE_IN), Keyframe(1_000_000, Transform(x = 1f)))
        assertTrue(Keyframes.evaluate(eased, 500_000, Transform()).x < 0.2f)
        val hold = listOf(Keyframe(0, Transform(x = 0f), Easing.HOLD), Keyframe(1_000_000, Transform(x = 1f)))
        assertEquals(0f, Keyframes.evaluate(hold, 900_000, Transform()).x, 0.001f)
    }

    @Test
    fun entryAnimationsReachRest() {
        val anim = Animation(inType = TextAnimType.SLIDE_UP, outType = TextAnimType.FADE)
        val atStart = Keyframes.animState(anim, 0, 3_000_000)
        val mid = Keyframes.animState(anim, 1_500_000, 3_000_000)
        val end = Keyframes.animState(anim, 3_000_000, 3_000_000)
        assertEquals(0f, atStart.alphaMul, 0.01f)
        assertEquals(1f, mid.alphaMul, 0.001f)
        assertEquals(0f, mid.dy, 0.001f)
        assertEquals(0f, end.alphaMul, 0.01f)
    }
}

class SubtitleTest {
    private val srt = "1\n00:00:01,000 --> 00:00:02,500\nHola <i>mundo</i>\n\n2\n00:00:03,000 --> 00:00:04,000\nSegunda\nlínea\n"

    @Test
    fun parseSrt() {
        val cues = Subtitles.parse(srt)
        assertEquals(2, cues.size)
        assertEquals(1_000_000L, cues[0].startUs)
        assertEquals(2_500_000L, cues[0].endUs)
        assertEquals("Hola mundo", cues[0].text)
        assertEquals("Segunda\nlínea", cues[1].text)
    }

    @Test
    fun vttRoundTrip() {
        val cues = Subtitles.parse(srt)
        val vtt = Subtitles.toVtt(cues)
        assertTrue(vtt.startsWith("WEBVTT"))
        assertEquals(cues, Subtitles.parse(vtt))
        assertEquals(cues, Subtitles.parse(Subtitles.toSrt(cues)))
    }

    @Test
    fun shortVttTimestamps() {
        val cues = Subtitles.parse("WEBVTT\n\n00:01.200 --> 00:02.000 align:start\nHi\n")
        assertEquals(1_200_000L, cues[0].startUs)
    }
}

class AudioTest {
    private fun clickTrack(bpm: Double, seconds: Int, sr: Int): FloatArray {
        val s = FloatArray(sr * seconds)
        val period = (60.0 / bpm * sr).toInt()
        var i = (0.1 * sr).toInt()
        while (i < s.size) {
            for (k in 0 until 600) if (i + k < s.size) s[i + k] = (0.9 * sin(2 * PI * 1000 * k / sr) * (1.0 - k / 600.0)).toFloat()
            i += period
        }
        return s
    }

    @Test
    fun detectsTempoOfClickTrack() {
        for (bpm in listOf(95.0, 128.0, 150.0)) assertEquals(bpm, BeatDetector.detect(clickTrack(bpm, 12, 22050), 22050).bpm.toDouble(), 4.0)
        val r = BeatDetector.detect(clickTrack(120.0, 12, 22050), 22050)
        assertEquals(120.0, r.bpm.toDouble(), 4.0)
        assertTrue(r.beatsUs.size >= 20)
        val gaps = r.beatsUs.zipWithNext { a, b -> b - a }
        assertEquals(500_000.0, gaps.average(), 25_000.0)
        assertTrue(r.onsetsUs.size >= 18)
    }

    @Test
    fun gainEnvelopeFadesAndDucks() {
        val env = GainEnvelope(1f, 10_000_000, 1_000_000, 1_000_000, listOf(4_000_000L..6_000_000L), 0.2f)
        assertEquals(0f, env.gainAt(0), 0.001f)
        assertEquals(0.5f, env.gainAt(500_000), 0.01f)
        assertEquals(1f, env.gainAt(2_000_000), 0.001f)
        assertEquals(0.2f, env.gainAt(5_000_000), 0.001f)
        assertEquals(0.5f, env.gainAt(9_500_000), 0.01f)
    }

    @Test
    fun unityRegionsAreReportedForGainProcessor() {
        val env = GainEnvelope(1f, 10_000_000, 1_000_000, 1_000_000, listOf(4_000_000L..6_000_000L), 0.2f, attackUs = 250_000)
        assertEquals(null, env.unityUntilUs(500_000))
        assertEquals(3_750_000L, env.unityUntilUs(1_000_000))
        assertEquals(null, env.unityUntilUs(5_000_000))
        assertEquals(9_000_000L, env.unityUntilUs(7_000_000))
        assertEquals(Long.MAX_VALUE, GainEnvelope(1f, 5_000_000, 0, 0).unityUntilUs(0))
        assertEquals(null, GainEnvelope(0.5f, 5_000_000, 0, 0).unityUntilUs(0))
    }

    @Test
    fun voiceActivityFindsSpeech() {
        val sr = 16000
        val s = FloatArray(sr * 4)
        for (i in sr until 2 * sr) s[i] = (0.3 * sin(2 * PI * 220 * i / sr)).toFloat()
        val ranges = VoiceActivity.detect(s, sr)
        assertEquals(1, ranges.size)
        assertEquals(1_000_000.0, ranges[0].first.toDouble(), 40_000.0)
        assertEquals(2_000_000.0, ranges[0].last.toDouble(), 40_000.0)
        assertEquals(0.95f / 0.3f, Waveform.normalizationGain(s), 0.01f)
    }
}

class ColorTest {
    @Test
    fun neutralAdjustIsIdentity() {
        val f = ColorPipeline.function(ColorAdjust())
        val c = ColorPipeline.Rgb(0.2f, 0.5f, 0.8f)
        val o = f(c)
        assertEquals(c.r, o.r, 0.0001f); assertEquals(c.g, o.g, 0.0001f); assertEquals(c.b, o.b, 0.0001f)
    }

    @Test
    fun noirIsGrayscale() {
        val f = ColorPipeline.function(ColorAdjust(filterId = "noir"))
        val o = f(ColorPipeline.Rgb(0.8f, 0.2f, 0.1f))
        assertEquals(o.r, o.g, 0.01f); assertEquals(o.g, o.b, 0.01f)
    }

    @Test
    fun bakedCubeHasExpectedLayout() {
        val cube = ColorPipeline.bake({ it }, 17)
        assertEquals(17, cube.size)
        assertEquals(0xFFFF0000.toInt(), cube[16][0][0])
        assertEquals(0xFF0000FF.toInt(), cube[0][0][16])
    }

    @Test
    fun cubeFileParsesAndSamples() {
        val sb = StringBuilder("TITLE \"inv\"\nLUT_3D_SIZE 2\n")
        for (b in 0..1) for (g in 0..1) for (r in 0..1) sb.append("${1 - r} ${1 - g} ${1 - b}\n")
        val lut = CubeLut.parse(sb.toString())
        val o = lut.sample(ColorPipeline.Rgb(0.25f, 0.5f, 1f))
        assertEquals(0.75f, o.r, 0.001f); assertEquals(0.5f, o.g, 0.001f); assertEquals(0f, o.b, 0.001f)
    }

    @Test
    fun cubeWriterRoundTrip() {
        val f = ColorPipeline.function(ColorAdjust(contrast = 30f, temperature = 20f))
        val lut = CubeLut.parse(com.zaircut.core.color.CubeWriter.write(f, 17))
        val c = ColorPipeline.Rgb(0.3f, 0.6f, 0.2f)
        val a = lut.sample(c)
        val b = f(c)
        assertEquals(b.r, a.r, 0.02f); assertEquals(b.g, a.g, 0.02f); assertEquals(b.b, a.b, 0.02f)
    }

    @Test
    fun paletteTransferToSelfIsIdentity() {
        val px = IntArray(500) { 0xFF000000.toInt() or ((it * 7919) and 0xFFFFFF) }
        val st = PaletteTransfer.stats(px)
        val t = PaletteTransfer(st, st, 1f)
        val c = ColorPipeline.Rgb(0.3f, 0.6f, 0.2f)
        val o = t.apply(c)
        assertEquals(c.r, o.r, 0.01f); assertEquals(c.g, o.g, 0.01f); assertEquals(c.b, o.b, 0.01f)
        assertEquals(5, PaletteTransfer.dominantColors(px).size)
    }

    @Test
    fun autoCorrectBrightensDarkFrame() {
        val dark = IntArray(1000) { val v = 20 + it % 40; 0xFF000000.toInt() or (v shl 16) or (v shl 8) or v }
        assertTrue(Filters.autoCorrect(dark, 1f).exposure > 0f)
    }
}

class ExportAndMontageTest {
    @Test
    fun bitrateScalesWithResolutionAndCodec() {
        val hd = ExportPlanner.recommendedBitrate(1080, 1920, 30, VideoCodec.H264)
        val uhd = ExportPlanner.recommendedBitrate(2160, 3840, 30, VideoCodec.H264)
        val hevc = ExportPlanner.recommendedBitrate(1080, 1920, 30, VideoCodec.H265)
        assertTrue(uhd > hd)
        assertTrue(hevc < hd)
        val size = ExportPlanner.estimateSizeBytes(60_000_000, 8_000_000, 192_000)
        assertEquals(62_668_800.0, size.toDouble(), 1_000_000.0)
        assertTrue(ExportPlanner.hasEnoughSpace(1L shl 32, size))
        assertTrue(!ExportPlanner.hasEnoughSpace(10_000_000, size))
        assertEquals(10_000L, ExportPlanner.etaMs(50, 10_000))
    }

    @Test
    fun montageFollowsBeatsAndTarget() {
        val beats = (0 until 40).map { it * 500_000L }
        val opts = AutoMontage.Options(targetDurationUs = 10_000_000L)
        val shots = AutoMontage.plan(listOf(video("a", 20), image("b"), video("c", 2)), beats, opts)
        val total = shots.sumOf { it.durationUs }
        assertTrue(total in 9_000_000L..10_000_000L)
        shots.forEach { assertTrue(it.durationUs >= 500_000L) }
        val p = AutoMontage.apply(baseProject(), shots, audio("m", 60), beats)
        assertEquals(shots.size, p.mainTrack.clips.size)
        assertTrue(p.markers.isNotEmpty())
    }

    @Test
    fun captionHeuristics() {
        val words = "Ganamos 3 premios increíbles en la FINAL de hoy!".split(" ")
        val h = CaptionHeuristics.highlightWords(words)
        assertTrue(1 in h || 6 in h)
        assertTrue(CaptionHeuristics.suggestEmojis("me encanta la música y el café".split(" ")).isNotEmpty())
    }

    @Test
    fun gifEncodesReadableAnimation() {
        val w = 32
        val h = 24
        val out = ByteArrayOutputStream()
        val enc = GifEncoder(out, w, h, 10)
        for (f in 0 until 3) enc.addFrame(IntArray(w * h) { i -> 0xFF000000.toInt() or (((i + f * 50) * 2654435761L).toInt() and 0xFFFFFF) })
        enc.finish()
        val bytes = out.toByteArray()
        val readers = javax.imageio.ImageIO.getImageReadersByFormatName("gif")
        val reader = readers.next()
        reader.input = javax.imageio.ImageIO.createImageInputStream(ByteArrayInputStream(bytes))
        assertEquals(3, reader.getNumImages(true))
        val img = reader.read(0)
        assertNotNull(img)
        assertEquals(w, img.width)
        // A solid color frame must decode to (approximately) that color.
        val out2 = ByteArrayOutputStream()
        val enc2 = GifEncoder(out2, 8, 8, 10)
        enc2.addFrame(IntArray(64) { 0xFFFF0000.toInt() })
        enc2.finish()
        val red = javax.imageio.ImageIO.read(ByteArrayInputStream(out2.toByteArray())).getRGB(3, 3)
        assertTrue(abs(((red shr 16) and 0xFF) - 255) < 20 && (red and 0xFF) < 40)
    }

    @Test
    fun distributeWordsCoversDuration() {
        val words = TimelineOps.distributeWords("uno dos tres cuatro", 2_000_000)
        assertEquals(4, words.size)
        assertEquals(0L, words.first().startUs)
        assertEquals(2_000_000L, words.last().endUs)
    }
}
