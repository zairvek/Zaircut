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
import com.zaircut.core.model.BackgroundMode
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

    fun build(p: Project, target: Target): Built {
        val total = p.durationUs.coerceAtLeast(500_000L)
        if (target.audioOnly) return Built(buildAudioOnly(p, total), false, total)

        val multi = isMultiLayer(p)
        val sequences = ArrayList<EditedMediaItemSequence>()
        val layerTracks = ArrayList<Track?>() // per video sequence: the timeline track (null = always visible / invisible clock)
        val alwaysHidden = HashSet<Int>()

        if (multi) {
            sequences += solidSequence(0x00000000, total, target, transparent = true)
            layerTracks += null
            alwaysHidden += 0
            for (t in p.tracks.filter { it.kind == TrackKind.OVERLAY && !it.hidden && it.clips.isNotEmpty() }) {
                sequences += visualTrackSequence(p, t, total, target, applyTransform = true)
                layerTracks += t
            }
            sequences += visualTrackSequence(p, p.mainTrack, total, target, applyTransform = true)
            layerTracks += p.mainTrack
            sequences += backgroundSequence(p, total, target)
            layerTracks += null
        } else {
            sequences += visualTrackSequence(p, p.mainTrack, total, target, applyTransform = true, fillWithBackground = true)
            layerTracks += null
        }
        for (t in p.tracks.filter { it.kind == TrackKind.AUDIO && it.clips.isNotEmpty() }) {
            sequences += audioTrackSequence(p, t)
        }

        val compositionEffects = ArrayList<Effect>()
        val needsOverlay = p.tracks.any { it.kind == TrackKind.TEXT && !it.hidden && it.clips.isNotEmpty() } ||
            p.progressBar.enabled || (target.watermark && p.watermark.enabled)
        if (needsOverlay) {
            compositionEffects += OverlayEffect(listOf<TextureOverlay>(TimelineOverlay(context, p, target.width, target.height, target.watermark)))
        }

        val builder = Composition.Builder(sequences)
            .setEffects(Effects(emptyList<AudioProcessor>(), compositionEffects))
            .setHdrMode(if (target.hdrToSdr || multi) Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL else Composition.HDR_MODE_KEEP_HDR)
        if (multi) builder.setVideoCompositorSettings(compositorSettings(target, layerTracks, alwaysHidden))
        return Built(builder.build(), multi, total)
    }

    // ------------------------------------------------------------------ compositor

    private fun compositorSettings(target: Target, layers: List<Track?>, hidden: Set<Int>): VideoCompositorSettings =
        object : VideoCompositorSettings {
            override fun getOutputSize(inputSizes: List<Size>): Size = Size(target.width, target.height)

            override fun getOverlaySettings(inputId: Int, presentationTimeUs: Long): OverlaySettings {
                if (inputId in hidden) return ALPHA_ZERO
                val track = layers.getOrNull(inputId) ?: return OPAQUE // background
                val clip = track.clipAt(presentationTimeUs) ?: return ALPHA_ZERO
                val tr = Keyframes.evaluate(clip.keyframes, presentationTimeUs - clip.startUs, clip.transform)
                val a = tr.opacity.coerceIn(0f, 1f)
                return if (a >= 0.999f) OPAQUE else StaticOverlaySettings.Builder().setAlphaScale(a).build()
            }
        }

    // ------------------------------------------------------------------ sequences

    private fun visualTrackSequence(
        p: Project,
        track: Track,
        total: Long,
        target: Target,
        applyTransform: Boolean,
        fillWithBackground: Boolean = false,
    ): EditedMediaItemSequence {
        // Explicit track types make Media3 generate silence/blank frames where an item lacks a track
        // (images, gaps). Do not combine with the deprecated experimentalSetForce*Track(): it throws.
        val b = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO, C.TRACK_TYPE_VIDEO))
        var cursor = 0L
        for (clip in track.clips.sortedBy { it.startUs }) {
            if (clip.startUs > cursor) {
                if (fillWithBackground) b.addItem(solidItem(p.canvas.background.color, clip.startUs - cursor, target, false))
                else b.addGap(clip.startUs - cursor)
            }
            val item = visualItem(p, track, clip, target, applyTransform)
            if (item != null) b.addItem(item) else b.addGap(clip.durationUs.coerceAtLeast(1L))
            cursor = clip.startUs + clip.durationUs
        }
        if (total > cursor) {
            if (fillWithBackground) b.addItem(solidItem(p.canvas.background.color, total - cursor, target, false))
            else b.addGap(total - cursor)
        }
        return b.build()
    }

    private fun visualItem(p: Project, track: Track, clip: Clip, target: Target, applyTransform: Boolean): EditedMediaItem? {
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
        if (clip.chroma.enabled) video += ShaderEffect.chroma(clip.chroma)
        if (clip.mosaic.enabled) video += ShaderEffect.mosaic(clip.mosaic)
        if (clip.mask.shape != MaskShape.NONE) video += ShaderEffect.mask(clip.mask)
        video += Presentation.createForWidthAndHeight(target.width, target.height, Presentation.LAYOUT_SCALE_TO_FIT)
        if (applyTransform && (clip.keyframes.isNotEmpty() || !clip.transform.isIdentityPlacement())) {
            video += transformEffect(clip, target)
        }

        val audio = audioProcessors(p, track, clip)
        return when (asset.type) {
            MediaType.IMAGE -> EditedMediaItem.Builder(
                MediaItem.Builder().setUri(Uri.parse(asset.uri)).setImageDurationMs((clip.durationUs / 1000).coerceAtLeast(1)).build(),
            ).setDurationUs(clip.durationUs.coerceAtLeast(1L)).setFrameRate(target.fps)
                .setEffects(Effects(emptyList<AudioProcessor>(), video)).build()

            MediaType.VIDEO -> mediaItem(asset.uri, asset.durationUs, clip)
                .setFrameRate(target.fps)
                .setRemoveAudio(!asset.hasAudio)
                .setEffects(Effects(audio, video))
                .also { applySpeed(it, clip) }
                .build()

            MediaType.AUDIO -> null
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
     * Keyframed position/scale/rotation in canvas NDC space. Effects receive sequence timestamps,
     * which equal timeline time because every sequence is laid out with gaps from time 0.
     */
    private fun transformEffect(clip: Clip, target: Target): MatrixTransformation {
        val aspect = target.width.toFloat() / target.height
        return MatrixTransformation { presentationTimeUs ->
            val rel = (presentationTimeUs - clip.startUs).coerceAtLeast(0L)
            val tr = Keyframes.evaluate(clip.keyframes, rel, clip.transform)
            Matrix().apply {
                postScale(tr.scale, tr.scale)
                postScale(aspect, 1f)
                postRotate(-tr.rotation)
                postScale(1f / aspect, 1f)
                postTranslate(tr.x, tr.y)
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

    private fun buildAudioOnly(p: Project, total: Long): Composition {
        val seqs = ArrayList<EditedMediaItemSequence>()
        for (t in p.tracks.filter { (it.kind == TrackKind.MAIN || it.kind == TrackKind.OVERLAY || it.kind == TrackKind.AUDIO) && it.clips.isNotEmpty() }) {
            val b = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO))
            var cursor = 0L
            for (clip in t.clips.sortedBy { it.startUs }) {
                if (clip.startUs > cursor) b.addGap(clip.startUs - cursor)
                val asset = p.asset(clip.assetId)
                if (asset == null || !asset.hasAudio || clip.kind == ClipKind.IMAGE) {
                    b.addGap(clip.durationUs.coerceAtLeast(1L))
                } else {
                    b.addItem(mediaItem(asset.uri, asset.durationUs, clip).setRemoveVideo(true)
                        .setEffects(Effects(audioProcessors(p, t, clip), emptyList())).also { applySpeed(it, clip) }.build())
                }
                cursor = clip.startUs + clip.durationUs
            }
            if (total > cursor) b.addGap(total - cursor)
            seqs += b.build()
        }
        if (seqs.isEmpty()) seqs += EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO)).addGap(total).build()
        return Composition.Builder(seqs).build()
    }

    // ------------------------------------------------------------------ background & solid frames

    private fun backgroundSequence(p: Project, total: Long, target: Target): EditedMediaItemSequence {
        val bg = p.canvas.background
        return when (bg.mode) {
            BackgroundMode.COLOR -> solidSequence(bg.color, total, target, transparent = false)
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
        private val OPAQUE: OverlaySettings = StaticOverlaySettings.Builder().build()
        private val ALPHA_ZERO: OverlaySettings = StaticOverlaySettings.Builder().setAlphaScale(0f).build()

        /** Pitch multipliers for the local voice changer (Sonic). */
        val VOICE_PRESETS: Map<String, Float> = linkedMapOf(
            "deep" to 0.78f, "monster" to 0.6f, "high" to 1.3f, "chipmunk" to 1.75f,
        )
    }
}
