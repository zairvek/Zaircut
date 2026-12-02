@file:androidx.annotation.OptIn(
    markerClass = [androidx.media3.common.util.UnstableApi::class, androidx.media3.common.util.ExperimentalApi::class],
)

package com.zaircut.app.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.OverlaySettings
import androidx.media3.common.SpeedParameters
import androidx.media3.common.VideoCompositorSettings
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.audio.GainProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.util.Size
import androidx.media3.effect.Crop
import androidx.media3.effect.GaussianBlur
import androidx.media3.effect.MatrixTransformation
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.effect.StaticOverlaySettings
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import com.zaircut.core.anim.Keyframes
import com.zaircut.core.audio.GainEnvelope
import com.zaircut.core.model.Animation
import com.zaircut.core.model.BackgroundMode
import com.zaircut.core.model.ChromaKey
import com.zaircut.core.model.LoopAnimType
import com.zaircut.core.model.Mask
import com.zaircut.core.model.Mosaic
import com.zaircut.core.model.TextAnimType
import com.zaircut.core.timeline.TimelineOps
import com.zaircut.core.model.Clip
import com.zaircut.core.model.ClipKind
import com.zaircut.core.model.MaskShape
import com.zaircut.core.model.MediaType
import com.zaircut.core.model.Project
import com.zaircut.core.model.Track
import com.zaircut.core.model.TrackKind
import com.zaircut.core.model.Transform
import com.zaircut.core.speed.SpeedCurve
import java.io.File
import java.io.FileOutputStream

/**
 * Converts a [Project] into a Media3 [Composition]. The SAME composition feeds the preview
 * (CompositionPlayer) and the export (Transformer), which is what keeps them consistent.
 *
 * Two layouts:
 *  - Single layer (fast path): one video sequence (main track) + audio sequences. Each item is scaled
 *    into the canvas with Presentation and positioned with a keyframed MatrixTransformation.
 *  - Multi layer: used when there are overlay layers (PiP), a non-black background, masks, chroma
 *    key or opacity on the main track. Sequences are ordered top-first; the first one is an invisible
 *    "clock" image that fixes output frame rate and duration. The compositor fades layers in and out
 *    (alpha 0 in gaps) and applies opacity.
 * Titles, subtitles, stickers, progress bar and watermark are drawn by [TimelineOverlay] as a
 * composition-level effect on top of everything.
 */
class CompositionFactory(private val context: Context, private val luts: LutCache) {

    data class Target(
        val width: Int,
        val height: Int,
        val fps: Int,
        val hdrToSdr: Boolean = true,
        val watermark: Boolean = false,
        val audioOnly: Boolean = false,
    )

    class Built(val composition: Composition, val multiLayer: Boolean, val durationUs: Long)

    /** Per-build context: the snapshot, the optional live state (preview only) and derived data. */
    private class Ctx(val p: Project, val target: Target, val live: LiveState?, val multi: Boolean) {
        val windows: List<TimelineOps.TransitionWindow> = TimelineOps.transitionWindows(p)

        /** Latest version of a clip: live in the preview, the snapshot in exports. */
        fun cur(clip: Clip): Clip = live?.clip(clip.id) ?: clip
        fun hidden(clip: Clip): Boolean = live?.hiddenClipId == clip.id
    }

    fun isMultiLayer(p: Project): Boolean {
        val overlays = p.tracks.any { it.kind == TrackKind.OVERLAY && !it.hidden && it.clips.isNotEmpty() }
        val bg = p.canvas.background
        val customBg = bg.mode != BackgroundMode.COLOR || (bg.color and 0xFFFFFF) != 0
        val mainNeedsAlpha = p.mainTrack.clips.any { c ->
            c.mask.shape != MaskShape.NONE || c.chroma.enabled || c.transform.opacity < 0.999f ||
                c.keyframes.any { it.transform.opacity < 0.999f }
        }
        return overlays || customBg || mainNeedsAlpha
    }

    /**
     * What the composition structure depends on. When two projects have the same key, the preview
     * can keep its composition and only refresh the frame (values are read from [LiveState]).
     */
    fun structureKey(p: Project): Any {
        val visual = p.tracks.filter { it.kind != TrackKind.TEXT }.map { t ->
            t.copy(name = "", clips = t.clips.map { c ->
                c.copy(
                    transform = Transform(), keyframes = emptyList(), animation = Animation(), text = null, label = null, sticker = null,
                    stickerColor = 0, mask = Mask(shape = c.mask.shape), chroma = ChromaKey(enabled = c.chroma.enabled),
                    mosaic = Mosaic(enabled = c.mosaic.enabled), effects = c.effects.map { it.copy(intensity = 0f, speed = 1f) },
                )
            })
        }
        val animShaders = p.tracks.filter { it.kind != TrackKind.TEXT }.flatMap { t -> t.clips.map { needsAnimShader(it.animation) } }
        return listOf(isMultiLayer(p), needsOverlay(p, false), p.canvas, p.assets, visual, animShaders, p.ducking)
    }

    private fun needsOverlay(p: Project, watermark: Boolean): Boolean =
        p.tracks.any { it.kind == TrackKind.TEXT && it.clips.isNotEmpty() } || p.progressBar.enabled || (watermark && p.watermark.enabled)

    fun build(p: Project, target: Target, live: LiveState? = null): Built {
        val total = p.durationUs.coerceAtLeast(500_000L)
        if (target.audioOnly) return Built(buildAudioOnly(p, total), false, total)

        val multi = isMultiLayer(p)
        val ctx = Ctx(p, target, live, multi)
        val sequences = ArrayList<EditedMediaItemSequence>()
        val layerTracks = ArrayList<Track?>() // per video sequence: the timeline track (null = always visible / invisible clock)
        val alwaysHidden = HashSet<Int>()

        if (multi) {
            sequences += solidSequence(0x00000000, total, target, transparent = true)
            layerTracks += null
            alwaysHidden += 0
            for (t in p.tracks.filter { it.kind == TrackKind.OVERLAY && !it.hidden && it.clips.isNotEmpty() }) {
                sequences += visualTrackSequence(ctx, t, total)
                layerTracks += t
            }
            sequences += visualTrackSequence(ctx, p.mainTrack, total)
            layerTracks += p.mainTrack
            sequences += backgroundSequence(p, total, target)
            layerTracks += null
        } else {
            sequences += visualTrackSequence(ctx, p.mainTrack, total, fillWithBackground = true)
            layerTracks += null
        }
        // Audio: sound of the main track and of overlay videos, then the audio tracks. If nothing
        // has sound, a silent sequence keeps an audio track (and the preview clock) running.
        var audioSequences = 0
        for (t in p.tracks.filter { (it.kind == TrackKind.MAIN || it.kind == TrackKind.OVERLAY) && !it.hidden }) {
            trackAudioSequence(p, t, total)?.let { sequences += it; audioSequences++ }
        }
        for (t in p.tracks.filter { it.kind == TrackKind.AUDIO && it.clips.isNotEmpty() }) {
            sequences += audioTrackSequence(p, t)
            audioSequences++
        }
        if (audioSequences == 0) sequences += silenceSequence(total)

        val compositionEffects = ArrayList<Effect>()
        if (needsOverlay(p, target.watermark)) {
            compositionEffects += OverlayEffect(listOf<TextureOverlay>(TimelineOverlay(context, p, target.width, target.height, target.watermark, live)))
        }

        val builder = Composition.Builder(sequences)
            .setEffects(Effects(emptyList<AudioProcessor>(), compositionEffects))
            .setHdrMode(if (target.hdrToSdr || multi) Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL else Composition.HDR_MODE_KEEP_HDR)
        if (multi) builder.setVideoCompositorSettings(compositorSettings(ctx, layerTracks, alwaysHidden))
        return Built(builder.build(), multi, total)
    }

    // ------------------------------------------------------------------ compositor

    private fun compositorSettings(ctx: Ctx, layers: List<Track?>, hidden: Set<Int>): VideoCompositorSettings =
        object : VideoCompositorSettings {
            override fun getOutputSize(inputSizes: List<Size>): Size = Size(ctx.target.width, ctx.target.height)

            override fun getOverlaySettings(inputId: Int, presentationTimeUs: Long): OverlaySettings {
                if (inputId in hidden) return ALPHA_ZERO
                val track = layers.getOrNull(inputId) ?: return OPAQUE // background
                val snap = track.clipAt(presentationTimeUs) ?: return ALPHA_ZERO
                if (ctx.hidden(snap)) return ALPHA_ZERO
                val clip = ctx.cur(snap)
                val tr = Keyframes.evaluate(clip.keyframes, presentationTimeUs - clip.startUs, clip.transform)
                val a = tr.opacity.coerceIn(0f, 1f)
                return if (a >= 0.999f) OPAQUE else StaticOverlaySettings.Builder().setAlphaScale(a).build()
            }
        }

    // ------------------------------------------------------------------ sequences

    private fun visualTrackSequence(
        ctx: Ctx,
        track: Track,
        total: Long,
        fillWithBackground: Boolean = false,
    ): EditedMediaItemSequence {
        val p = ctx.p
        val target = ctx.target
        // Video only. The audio of these clips goes to a separate audio-only sequence: a sequence
        // that is not the first one, starts with an image and also declares audio makes Media3
        // 1.11 request a forced audio track and can fail with a race (NPE in
        // SequenceAssetLoader.onOutputFormat) when another sequence has not created the audio
        // exporter yet.
        val b = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_VIDEO))
        var cursor = 0L
        for (clip in track.clips.sortedBy { it.startUs }) {
            if (clip.startUs > cursor) {
                if (fillWithBackground) b.addItem(solidItem(p.canvas.background.color, clip.startUs - cursor, target, false))
                else b.addGap(clip.startUs - cursor)
            }
            val item = visualItem(ctx, track, clip)
            if (item != null) b.addItem(item) else b.addGap(clip.durationUs.coerceAtLeast(1L))
            cursor = clip.startUs + clip.durationUs
        }
        if (total > cursor) {
            if (fillWithBackground) b.addItem(solidItem(p.canvas.background.color, total - cursor, target, false))
            else b.addGap(total - cursor)
        }
        return b.build()
    }

    private fun visualItem(ctx: Ctx, track: Track, clip: Clip): EditedMediaItem? {
        val p = ctx.p
        val target = ctx.target
        val asset = p.asset(clip.assetId) ?: return null
        if (track.hidden) return solidItem(0xFF000000.toInt(), clip.durationUs, target, false)
        val video = ArrayList<Effect>()
        if (!clip.crop.isFull) {
            video += Crop(clip.crop.left * 2f - 1f, clip.crop.right * 2f - 1f, 1f - clip.crop.bottom * 2f, 1f - clip.crop.top * 2f)
        }
        if (clip.flipH || clip.flipV) {
            video += ScaleAndRotateTransformation.Builder().setScale(if (clip.flipH) -1f else 1f, if (clip.flipV) -1f else 1f).build()
        }
        if (!clip.color.isNeutral) video += luts.lutEffect(clip.color, clip.color.lutAssetId?.let { p.asset(it)?.uri })
        if (clip.chroma.enabled) video += ShaderEffect.chroma { ctx.cur(clip).chroma }
        if (clip.mosaic.enabled) video += ShaderEffect.mosaic { ctx.cur(clip).mosaic }
        if (clip.mask.shape != MaskShape.NONE) video += ShaderEffect.mask { ctx.cur(clip).mask }
        video += Presentation.createForWidthAndHeight(target.width, target.height, Presentation.LAYOUT_SCALE_TO_FIT)
        clip.effects.forEachIndexed { i, fx -> effectShader(ctx, clip, i, fx.type)?.let { video += it } }
        if (needsAnimShader(clip.animation)) video += animShader(ctx, clip)
        if (ctx.live != null || clip.keyframes.isNotEmpty() || !clip.transform.isIdentityPlacement() || Keyframes.hasAnimation(clip.animation)) {
            video += transformEffect(ctx, clip)
        }
        if (track.kind == TrackKind.MAIN) {
            for (w in ctx.windows) if (w.prevClipId == clip.id || w.nextClipId == clip.id) transitionShader(w)?.let { video += it }
        }

        return when (asset.type) {
            MediaType.IMAGE -> EditedMediaItem.Builder(
                MediaItem.Builder().setUri(Uri.parse(asset.uri)).setImageDurationMs((clip.durationUs / 1000).coerceAtLeast(1)).build(),
            ).setDurationUs(clip.durationUs.coerceAtLeast(1L)).setFrameRate(target.fps)
                .setEffects(Effects(emptyList<AudioProcessor>(), video)).build()

            MediaType.VIDEO -> mediaItem(asset.uri, asset.durationUs, clip)
                .setFrameRate(target.fps)
                .setRemoveAudio(true)
                .setEffects(Effects(emptyList<AudioProcessor>(), video))
                .also { applySpeed(it, clip) }
                .build()

            MediaType.AUDIO -> null
        }
    }

    // ------------------------------------------------------------------ effects, animation, transitions

    private fun needsAnimShader(a: Animation): Boolean {
        val special = setOf(TextAnimType.WIPE, TextAnimType.BLUR, TextAnimType.GLITCH)
        return Keyframes.affectsAlpha(a) || a.inType in special || a.outType in special || a.loop == LoopAnimType.GLITCH
    }

    /** Effect [index] of the clip; intensity and speed are read live. Time is relative to the clip. */
    private fun effectShader(ctx: Ctx, clip: Clip, index: Int, type: String): ShaderEffect? {
        val src = FxShaders.EFFECTS[type] ?: return null
        return ShaderEffect(src) { t ->
            val c = ctx.cur(clip)
            val fx = c.effects.getOrNull(index) ?: clip.effects[index]
            val rel = (t - c.startUs).coerceAtLeast(0L) / 1_000_000f
            mapOf("uTime" to floatArrayOf(rel * fx.speed), "uIntensity" to floatArrayOf(fx.intensity.coerceIn(0f, 1f)))
        }
    }

    private fun animShader(ctx: Ctx, clip: Clip): ShaderEffect {
        val multi = if (ctx.multi) 1f else 0f
        return ShaderEffect(FxShaders.ANIM) { t ->
            val c = ctx.cur(clip)
            val s = Keyframes.animState(c.animation, t - c.startUs, c.durationUs)
            mapOf(
                "uAlpha" to floatArrayOf(s.alphaMul), "uBlur" to floatArrayOf(s.blur), "uGlitch" to floatArrayOf(s.glitch),
                "uWipe" to floatArrayOf(s.wipe), "uMulti" to floatArrayOf(multi),
            )
        }
    }

    private fun transitionShader(w: TimelineOps.TransitionWindow): ShaderEffect? {
        val (id, dir) = FxShaders.transitionShader(w.type) ?: return null
        val src = FxShaders.TRANSITIONS[id] ?: return null
        val inactive = mapOf("uActive" to floatArrayOf(0f))
        return ShaderEffect(src) { t ->
            if (t < w.startUs || t > w.endUs) inactive
            else mapOf("uActive" to floatArrayOf(1f), "uProgress" to floatArrayOf(w.progress(t)), "uDir" to dir)
        }
    }

    private fun mediaItem(uri: String, assetDurationUs: Long, clip: Clip): EditedMediaItem.Builder {
        val end = clip.sourceOutUs.coerceAtMost(if (assetDurationUs > 0) assetDurationUs else Long.MAX_VALUE)
        val clipping = MediaItem.ClippingConfiguration.Builder()
            .setStartPositionUs(clip.sourceInUs.coerceAtLeast(0L))
            .setEndPositionUs(if (assetDurationUs > 0 && end >= assetDurationUs) C.TIME_END_OF_SOURCE else end)
            .build()
        val mi = MediaItem.Builder().setUri(Uri.parse(uri)).setClippingConfiguration(clipping).build()
        val b = EditedMediaItem.Builder(mi)
        if (assetDurationUs > 0) b.setDurationUs(assetDurationUs)
        return b
    }

    private fun applySpeed(b: EditedMediaItem.Builder, clip: Clip) {
        val provider: SpeedProvider? = when {
            clip.speedCurve.size >= 2 -> SegmentSpeedProvider(SpeedCurve.segments(clip.sourceDurationUs, clip.speedCurve))
            clip.speed != 1f -> ConstantSpeedProvider(clip.speed)
            else -> null
        }
        if (provider != null) b.setSpeed(SpeedParameters(provider, clip.keepPitch))
    }

    private class ConstantSpeedProvider(private val speed: Float) : SpeedProvider {
        override fun getSpeed(timeUs: Long): Float = speed
        override fun getNextSpeedChangeTimeUs(timeUs: Long): Long = C.TIME_UNSET
    }

    /** Speed curves are rendered as short constant-speed segments whose total length is exact. */
    private class SegmentSpeedProvider(private val segments: List<SpeedCurve.Segment>) : SpeedProvider {
        override fun getSpeed(timeUs: Long): Float =
            (segments.firstOrNull { timeUs < it.sourceEndUs } ?: segments.last()).speed

        override fun getNextSpeedChangeTimeUs(timeUs: Long): Long =
            segments.firstOrNull { it.sourceStartUs > timeUs }?.sourceStartUs ?: C.TIME_UNSET
    }

    /**
     * Keyframed position/scale/rotation plus in/out/loop animation, in canvas NDC space. Effects
     * receive sequence timestamps, which equal timeline time because every sequence is laid out with
     * gaps from time 0. In the preview the clip is read live; a hidden clip collapses to nothing.
     */
    private fun transformEffect(ctx: Ctx, clip: Clip): MatrixTransformation {
        val aspect = ctx.target.width.toFloat() / ctx.target.height
        return MatrixTransformation { presentationTimeUs ->
            val c = ctx.cur(clip)
            if (ctx.hidden(clip)) return@MatrixTransformation Matrix().apply { setScale(1e-4f, 1e-4f) }
            val rel = (presentationTimeUs - c.startUs).coerceAtLeast(0L)
            val tr = Keyframes.evaluate(c.keyframes, rel, c.transform)
            val a = Keyframes.animState(c.animation, rel, c.durationUs)
            val sc = tr.scale * a.scaleMul
            Matrix().apply {
                postScale(sc * a.scaleXMul, sc)
                postScale(aspect, 1f)
                postRotate(-(tr.rotation + a.rotationAdd))
                postScale(1f / aspect, 1f)
                postTranslate(tr.x + a.dx, tr.y + a.dy)
            }
        }
    }

    private fun Transform.isIdentityPlacement() = x == 0f && y == 0f && scale == 1f && rotation == 0f

    // ------------------------------------------------------------------ audio

    private fun audioProcessors(p: Project, track: Track, clip: Clip): List<AudioProcessor> {
        val list = ArrayList<AudioProcessor>()
        clip.voicePreset?.let { preset ->
            VOICE_PRESETS[preset]?.let { pitch -> list += SonicAudioProcessor().apply { setPitch(pitch) } }
        }
        val muted = clip.muted || track.muted
        val duckRanges = if (p.ducking.enabled && track.kind == TrackKind.AUDIO && !isVoiceTrack(p, track)) duckRangesFor(p, clip) else emptyList()
        val env = GainEnvelope(
            volume = if (muted) 0f else clip.volume.coerceIn(0f, 1f), durationUs = clip.durationUs,
            fadeInUs = clip.fadeInUs, fadeOutUs = clip.fadeOutUs, duckRanges = duckRanges, duckGain = p.ducking.duckGain,
            attackUs = p.ducking.attackUs, releaseUs = p.ducking.releaseUs,
        )
        if (!env.isUnity) list += GainProcessor(EnvelopeGainProvider(env))
        if (!muted && clip.volume > 1.001f) {
            // Gain above 100%: GainProcessor is limited to [0, 1], so boost with a mixing matrix.
            list += ChannelMixingAudioProcessor().apply {
                for (ch in 1..2) putChannelMixingMatrix(ChannelMixingMatrix.createForConstantGain(ch, ch).scaleBy(clip.volume.coerceAtMost(3f)))
            }
        }
        return list
    }

    private class EnvelopeGainProvider(private val env: GainEnvelope) : GainProcessor.GainProvider {
        override fun getGainFactorAtSamplePosition(samplePosition: Long, sampleRate: Int): Float =
            env.gainAt(samplePosition * 1_000_000L / sampleRate).coerceIn(0f, 1f)

        override fun isUnityUntil(samplePosition: Long, sampleRate: Int): Long {
            val end = env.unityUntilUs(samplePosition * 1_000_000L / sampleRate) ?: return C.TIME_UNSET
            if (end == Long.MAX_VALUE) return C.TIME_END_OF_SOURCE
            return maxOf(samplePosition + 1, end * sampleRate / 1_000_000L)
        }
    }

    /** Voice = tracks holding voiceover / TTS material (by asset origin). */
    private fun isVoiceTrack(p: Project, track: Track): Boolean =
        track.clips.isNotEmpty() && track.clips.all { c -> p.asset(c.assetId)?.origin?.let { it == "voiceover" || it.startsWith("tts") } == true }

    private fun duckRangesFor(p: Project, clip: Clip): List<LongRange> {
        val voice = p.tracks.filter { it.kind == TrackKind.AUDIO && isVoiceTrack(p, it) }.flatMap { it.clips } +
            p.mainTrack.clips.filter { c -> !c.muted && p.asset(c.assetId)?.let { it.hasAudio && it.origin == "voiceover" } == true }
        return voice.mapNotNull { v ->
            val a = (v.startUs - clip.startUs)
            val b = (v.endUs - clip.startUs)
            if (b <= 0 || a >= clip.durationUs) null else a.coerceAtLeast(0L)..b.coerceAtMost(clip.durationUs)
        }
    }

    private fun audioTrackSequence(p: Project, track: Track): EditedMediaItemSequence {
        val b = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO))
        var cursor = 0L
        for (clip in track.clips.sortedBy { it.startUs }) {
            if (clip.startUs > cursor) b.addGap(clip.startUs - cursor)
            val asset = p.asset(clip.assetId)
            if (asset == null) {
                b.addGap(clip.durationUs.coerceAtLeast(1L))
            } else {
                b.addItem(mediaItem(asset.uri, asset.durationUs, clip).setRemoveVideo(true)
                    .setEffects(Effects(audioProcessors(p, track, clip), emptyList())).also { applySpeed(it, clip) }.build())
            }
            cursor = clip.startUs + clip.durationUs
        }
        return b.build()
    }

    /** Audio-only sequence with the sound of a visual track's video clips (null if none has sound). */
    private fun trackAudioSequence(p: Project, t: Track, total: Long): EditedMediaItemSequence? {
        val withSound = t.clips.filter { c -> c.kind == ClipKind.VIDEO && p.asset(c.assetId)?.let { it.type == MediaType.VIDEO && it.hasAudio } == true }
        if (withSound.isEmpty()) return null
        val b = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO))
        var cursor = 0L
        for (clip in t.clips.sortedBy { it.startUs }) {
            if (clip.startUs > cursor) b.addGap(clip.startUs - cursor)
            val asset = p.asset(clip.assetId)
            if (clip in withSound && asset != null) {
                b.addItem(mediaItem(asset.uri, asset.durationUs, clip).setRemoveVideo(true)
                    .setEffects(Effects(audioProcessors(p, t, clip), emptyList())).also { applySpeed(it, clip) }.build())
            } else {
                b.addGap(clip.durationUs.coerceAtLeast(1L))
            }
            cursor = clip.startUs + clip.durationUs
        }
        if (total > cursor) b.addGap(total - cursor)
        return b.build()
    }

    /** Silence made of a short generated WAV repeated over [total] (no gap-only sequences). */
    private fun silenceSequence(total: Long): EditedMediaItemSequence {
        val file = silentWav()
        val b = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO))
        var left = total
        while (left > 0) {
            val len = minOf(left, SILENCE_US)
            val clipping = MediaItem.ClippingConfiguration.Builder()
                .setEndPositionUs(if (len >= SILENCE_US) C.TIME_END_OF_SOURCE else len).build()
            b.addItem(EditedMediaItem.Builder(MediaItem.Builder().setUri(Uri.fromFile(file)).setClippingConfiguration(clipping).build())
                .setDurationUs(SILENCE_US).build())
            left -= len
        }
        return b.build()
    }

    private fun silentWav(): File {
        val f = File(File(context.cacheDir, "solid").apply { mkdirs() }, "silence_5s.wav")
        if (f.exists() && f.length() > 44) return f
        val sr = 22050
        val n = (sr * SILENCE_US / 1_000_000L).toInt()
        val tmp = File(f.parentFile, f.name + ".tmp")
        java.io.DataOutputStream(FileOutputStream(tmp)).use { o ->
            fun le32(v: Int) = o.write(byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte()))
            fun le16(v: Int) = o.write(byteArrayOf(v.toByte(), (v shr 8).toByte()))
            o.writeBytes("RIFF"); le32(36 + n * 2); o.writeBytes("WAVEfmt "); le32(16); le16(1); le16(1); le32(sr); le32(sr * 2); le16(2); le16(16)
            o.writeBytes("data"); le32(n * 2)
            o.write(ByteArray(n * 2))
        }
        tmp.renameTo(f)
        return f
    }

    private fun buildAudioOnly(p: Project, total: Long): Composition {
        val seqs = ArrayList<EditedMediaItemSequence>()
        for (t in p.tracks.filter { (it.kind == TrackKind.MAIN || it.kind == TrackKind.OVERLAY) && !it.hidden }) {
            trackAudioSequence(p, t, total)?.let { seqs += it }
        }
        for (t in p.tracks.filter { it.kind == TrackKind.AUDIO && it.clips.isNotEmpty() }) {
            val seq = audioTrackSequence(p, t)
            seqs += seq
        }
        if (seqs.isEmpty()) seqs += silenceSequence(total)
        return Composition.Builder(seqs).build()
    }

    // ------------------------------------------------------------------ background & solid frames

    private fun backgroundSequence(p: Project, total: Long, target: Target): EditedMediaItemSequence {
        val bg = p.canvas.background
        return when (bg.mode) {
            BackgroundMode.COLOR -> solidSequence(bg.color, total, target, transparent = false)
            BackgroundMode.GRADIENT, BackgroundMode.PATTERN -> {
                val file = generatedBackgroundFile(bg, target.width, target.height)
                EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_VIDEO)).addItem(
                    EditedMediaItem.Builder(MediaItem.Builder().setUri(Uri.fromFile(file)).setImageDurationMs((total / 1000).coerceAtLeast(1)).build())
                        .setDurationUs(total).setFrameRate(target.fps)
                        .setEffects(Effects(emptyList<AudioProcessor>(), listOf(
                            Presentation.createForWidthAndHeight(target.width, target.height, Presentation.LAYOUT_STRETCH_TO_FIT))))
                        .build(),
                ).build()
            }
            BackgroundMode.IMAGE -> {
                val asset = p.asset(bg.imageAssetId)
                if (asset == null) solidSequence(bg.color, total, target, false)
                else EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_VIDEO)).addItem(
                    EditedMediaItem.Builder(MediaItem.Builder().setUri(Uri.parse(asset.uri)).setImageDurationMs(total / 1000).build())
                        .setDurationUs(total).setFrameRate(target.fps)
                        .setEffects(Effects(emptyList<AudioProcessor>(), listOf(
                            Presentation.createForWidthAndHeight(target.width, target.height, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP))))
                        .build(),
                ).build()
            }
            BackgroundMode.BLUR -> {
                val b = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_VIDEO))
                var cursor = 0L
                val sigma = bg.blurSigma.coerceIn(2f, 80f)
                val smallW = (target.width / 4).coerceAtLeast(16) / 2 * 2
                val smallH = (target.height / 4).coerceAtLeast(16) / 2 * 2
                for (clip in p.mainTrack.clips) {
                    val asset = p.asset(clip.assetId)
                    // Blur at quarter resolution, then upscale: same look, ~16x cheaper.
                    val fx: List<Effect> = listOf(
                        Presentation.createForWidthAndHeight(smallW, smallH, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP),
                        GaussianBlur(sigma / 4f),
                        Presentation.createForWidthAndHeight(target.width, target.height, Presentation.LAYOUT_STRETCH_TO_FIT),
                    )
                    val item = when (asset?.type) {
                        MediaType.VIDEO -> mediaItem(asset.uri, asset.durationUs, clip).setRemoveAudio(true).setFrameRate(target.fps)
                            .setEffects(Effects(emptyList<AudioProcessor>(), fx)).also { applySpeed(it, clip) }.build()
                        MediaType.IMAGE -> EditedMediaItem.Builder(MediaItem.Builder().setUri(Uri.parse(asset.uri))
                            .setImageDurationMs((clip.durationUs / 1000).coerceAtLeast(1)).build())
                            .setDurationUs(clip.durationUs.coerceAtLeast(1)).setFrameRate(target.fps)
                            .setEffects(Effects(emptyList<AudioProcessor>(), fx)).build()
                        else -> null
                    }
                    if (item != null) b.addItem(item) else b.addGap(clip.durationUs.coerceAtLeast(1))
                    cursor += clip.durationUs
                }
                if (total > cursor) b.addItem(solidItem(bg.color, total - cursor, target, false))
                b.build()
            }
        }
    }

    private fun solidSequence(color: Int, durationUs: Long, target: Target, transparent: Boolean): EditedMediaItemSequence =
        EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_VIDEO)).addItem(solidItem(color, durationUs, target, transparent)).build()

    private fun solidItem(color: Int, durationUs: Long, target: Target, transparent: Boolean): EditedMediaItem {
        val file = solidColorFile(if (transparent) 0 else (color or 0xFF000000.toInt()))
        return EditedMediaItem.Builder(
            MediaItem.Builder().setUri(Uri.fromFile(file)).setImageDurationMs((durationUs / 1000).coerceAtLeast(1)).build(),
        ).setDurationUs(durationUs.coerceAtLeast(1)).setFrameRate(target.fps)
            .setEffects(Effects(emptyList<AudioProcessor>(), listOf(
                Presentation.createForWidthAndHeight(target.width, target.height, Presentation.LAYOUT_STRETCH_TO_FIT))))
            .build()
    }

    /** Gradient/pattern backgrounds are rendered once per setting and size, then used as an image. */
    private fun generatedBackgroundFile(bg: com.zaircut.core.model.Background, w: Int, h: Int): File {
        val dir = File(context.cacheDir, "bg").apply { mkdirs() }
        val key = listOf(bg.mode, bg.color, bg.color2, bg.angle, bg.pattern, w, h).joinToString("_").hashCode()
        val f = File(dir, "bg_" + Integer.toHexString(key) + ".png")
        if (!f.exists()) {
            val bmp = BackgroundArt.render(bg, w, h)
            val tmp = File(dir, f.name + ".tmp")
            FileOutputStream(tmp).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bmp.recycle()
            tmp.renameTo(f)
        }
        return f
    }

    private fun solidColorFile(argb: Int): File {
        val dir = File(context.cacheDir, "solid").apply { mkdirs() }
        val f = File(dir, "c_" + Integer.toHexString(argb) + ".png")
        if (!f.exists()) {
            val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply { eraseColor(argb) }
            FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bmp.recycle()
        }
        return f
    }

    companion object {
        private const val SILENCE_US = 5_000_000L
        private val OPAQUE: OverlaySettings = StaticOverlaySettings.Builder().build()
        private val ALPHA_ZERO: OverlaySettings = StaticOverlaySettings.Builder().setAlphaScale(0f).build()

        /** Pitch multipliers for the local voice changer (Sonic). */
        val VOICE_PRESETS: Map<String, Float> = linkedMapOf(
            "deep" to 0.78f, "monster" to 0.6f, "high" to 1.3f, "chipmunk" to 1.75f,
        )
    }
}
