package com.zaircut.core.model

import com.zaircut.core.speed.SpeedCurve
import java.util.UUID

/**
 * Project model. All types are immutable so undo/redo can keep cheap snapshots and
 * edits never touch the original media files (non-destructive editing).
 *
 * Time unit everywhere: microseconds (Us). Spatial unit for positions: normalized device
 * coordinates of the canvas, x and y in [-1, 1], y pointing up (same convention as Media3).
 */
const val PROJECT_FORMAT_VERSION = 1

fun newId(): String = UUID.randomUUID().toString().replace("-", "").substring(0, 16)

enum class MediaType { VIDEO, IMAGE, AUDIO }

data class MediaAsset(
    val id: String,
    val uri: String,
    val type: MediaType,
    val displayName: String,
    val mimeType: String? = null,
    val durationUs: Long = 0L,
    val width: Int = 0,
    val height: Int = 0,
    val rotationDegrees: Int = 0,
    val hasAudio: Boolean = false,
    val hasVideo: Boolean = type != MediaType.AUDIO,
    val sizeBytes: Long = 0L,
    val isHdr: Boolean = false,
    val frameRate: Float = 0f,
    /** True when the file lives inside the project folder (packaged / recorded / generated). */
    val copiedIntoProject: Boolean = false,
    /** Origin of generated material: "camera", "voiceover", "tts", "freeze", "ai:<module>"... */
    val origin: String? = null,
) {
    /** Size after applying rotation metadata, i.e. as displayed. */
    val displayWidth: Int get() = if (rotationDegrees % 180 != 0) height else width
    val displayHeight: Int get() = if (rotationDegrees % 180 != 0) width else height
}

enum class BackgroundMode { COLOR, IMAGE, BLUR, GRADIENT, PATTERN }

data class Background(
    val mode: BackgroundMode = BackgroundMode.COLOR,
    val color: Int = 0xFF000000.toInt(),
    val imageAssetId: String? = null,
    val blurSigma: Float = 30f,
    /** Second color for gradients and patterns. */
    val color2: Int = 0xFF333333.toInt(),
    /** Gradient direction in degrees (0 = left to right, 90 = top to bottom). */
    val angle: Float = 90f,
    /** Pattern id from the app catalog (dots, stripes, grid, checker...). */
    val pattern: String? = null,
)

data class Canvas(
    val aspectW: Int = 9,
    val aspectH: Int = 16,
    /** Length of the short side in pixels for preview/default export (720, 1080, 1440, 2160). */
    val shortSide: Int = 1080,
    val fps: Int = 30,
    val background: Background = Background(),
) {
    val width: Int get() = if (aspectW >= aspectH) even(shortSide * aspectW.toFloat() / aspectH) else even(shortSide.toFloat())
    val height: Int get() = if (aspectW >= aspectH) even(shortSide.toFloat()) else even(shortSide * aspectH.toFloat() / aspectW)

    fun sizeForShortSide(side: Int): Pair<Int, Int> = copy(shortSide = side).let { it.width to it.height }

    private fun even(v: Float): Int = (Math.round(v / 2f) * 2).coerceAtLeast(2)

    companion object {
        val PRESETS = listOf(9 to 16, 16 to 9, 1 to 1, 4 to 5, 4 to 3, 3 to 4, 21 to 9, 2 to 3)
    }
}

/** Spatial transform of a visual clip relative to the canvas. */
data class Transform(
    val x: Float = 0f,
    val y: Float = 0f,
    val scale: Float = 1f,
    val rotation: Float = 0f,
    val opacity: Float = 1f,
)

enum class Easing { LINEAR, HOLD, EASE_IN, EASE_OUT, EASE_IN_OUT }

/** Keyframe time is relative to the start of the clip on the timeline. */
data class Keyframe(
    val timeUs: Long,
    val transform: Transform,
    val easing: Easing = Easing.LINEAR,
)

/** Normalized crop rectangle of the source frame, values in [0, 1]. */
data class CropRect(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f,
) {
    val isFull: Boolean get() = left <= 0f && top <= 0f && right >= 1f && bottom >= 1f
}

/** Color adjustments; each slider is in [-100, 100] with 0 as neutral. */
data class ColorAdjust(
    val enabled: Boolean = true,
    val exposure: Float = 0f,
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val vibrance: Float = 0f,
    val temperature: Float = 0f,
    val tint: Float = 0f,
    val highlights: Float = 0f,
    val shadows: Float = 0f,
    val hue: Float = 0f,
    val filterId: String? = null,
    val filterIntensity: Float = 1f,
    val lutAssetId: String? = null,
    val lutIntensity: Float = 1f,
) {
    val isNeutral: Boolean
        get() = !enabled || (exposure == 0f && brightness == 0f && contrast == 0f && saturation == 0f &&
            vibrance == 0f && temperature == 0f && tint == 0f && highlights == 0f && shadows == 0f &&
            hue == 0f && filterId == null && lutAssetId == null)
}

enum class MaskShape { NONE, LINEAR, MIRROR, CIRCLE, RECTANGLE }

data class Mask(
    val shape: MaskShape = MaskShape.NONE,
    val cx: Float = 0.5f,
    val cy: Float = 0.5f,
    val width: Float = 0.5f,
    val height: Float = 0.5f,
    val rotation: Float = 0f,
    val feather: Float = 0.05f,
    val invert: Boolean = false,
)

data class ChromaKey(
    val enabled: Boolean = false,
    val color: Int = 0xFF00FF00.toInt(),
    val similarity: Float = 0.35f,
    val smoothness: Float = 0.08f,
)

enum class MosaicMode { PIXELATE, BLUR }

data class Mosaic(
    val enabled: Boolean = false,
    val mode: MosaicMode = MosaicMode.PIXELATE,
    val cx: Float = 0.5f,
    val cy: Float = 0.5f,
    val width: Float = 0.3f,
    val height: Float = 0.2f,
    val strength: Float = 0.5f,
)

/** Not supported by the Media3 compositor yet; stored so projects keep the user's intent. */
enum class BlendMode { NORMAL, SCREEN, MULTIPLY, OVERLAY, LIGHTEN, DARKEN }

enum class TextAlign { LEFT, CENTER, RIGHT }

/** Shape of the text background: one box, square box, pill, or one box per line. */
enum class BgShape { ROUNDED, SQUARE, PILL, LINES }

data class TextStyle(
    val fontFamily: String = "sans-serif",
    val fontAssetId: String? = null,
    /** Text height relative to canvas height. */
    val size: Float = 0.05f,
    val color: Int = 0xFFFFFFFF.toInt(),
    val bold: Boolean = true,
    val italic: Boolean = false,
    val strokeColor: Int = 0xFF000000.toInt(),
    val strokeWidth: Float = 0f,
    val backgroundColor: Int = 0x00000000,
    val shadowColor: Int = 0x99000000.toInt(),
    val shadowRadius: Float = 0f,
    val letterSpacing: Float = 0f,
    val lineSpacing: Float = 1f,
    val align: TextAlign = TextAlign.CENTER,
    val maxWidth: Float = 0.9f,
    /** Bottom color of a vertical gradient fill; 0 = solid [color]. */
    val gradientColor: Int = 0,
    /** Glow (blur shadow without offset) color and radius relative to the text size; 0 = off. */
    val glowColor: Int = 0,
    val glowRadius: Float = 0f,
    val bgShape: BgShape = BgShape.ROUNDED,
    /** Hard (unblurred) shadow offset relative to text size, drawn down-right in [shadowColor]; 0 = off. */
    val shadowOffset: Float = 0f,
    val uppercase: Boolean = false,
    val underline: Boolean = false,
    /** Id of the style preset last applied (UI hint only). */
    val presetId: String? = null,
)

/** Entry/exit animations. Used by texts, stickers and (except TYPEWRITER) by video and image clips. */
enum class TextAnimType {
    NONE, FADE, SLIDE_UP, SLIDE_DOWN, SLIDE_LEFT, SLIDE_RIGHT, ZOOM, TYPEWRITER,
    POP, BOUNCE, DROP, SPIN, FLIP, WIPE, BLUR, GLITCH, FLICKER, ZOOM_OUT, ROLL,
}

enum class LoopAnimType {
    NONE, PULSE, BOUNCE, WIGGLE,
    SWING, FLOAT, SHAKE, SPIN, HEARTBEAT, BLINK, FLICKER, GLITCH, BREATHE, KEN_BURNS_IN, KEN_BURNS_OUT,
}

data class Animation(
    val inType: TextAnimType = TextAnimType.NONE,
    val inDurationUs: Long = 400_000L,
    val outType: TextAnimType = TextAnimType.NONE,
    val outDurationUs: Long = 400_000L,
    val loop: LoopAnimType = LoopAnimType.NONE,
)

data class CaptionWord(
    val text: String,
    /** Relative to clip start. */
    val startUs: Long,
    val endUs: Long,
    val highlighted: Boolean = false,
)

enum class DynamicCaptionMode { NONE, KARAOKE, WORD_POP, ONE_WORD }

data class TextContent(
    val text: String,
    val style: TextStyle = TextStyle(),
    val words: List<CaptionWord> = emptyList(),
    val dynamicMode: DynamicCaptionMode = DynamicCaptionMode.NONE,
    val highlightColor: Int = 0xFFFFD400.toInt(),
    /** Second line for bilingual subtitles. */
    val secondaryText: String? = null,
    val speakerId: String? = null,
    val isSubtitle: Boolean = false,
)

enum class ClipKind { VIDEO, IMAGE, AUDIO, TEXT, STICKER }

/**
 * Video effect on a visual clip. [type] is an id from the app's effect catalog; unknown ids are kept
 * in the file and ignored when rendering, so newer projects still open.
 */
data class ClipEffect(
    val type: String,
    /** 0..1 */
    val intensity: Float = 0.6f,
    /** Animation speed multiplier for time-based effects. */
    val speed: Float = 1f,
)

/**
 * Transition from the previous main-track clip into this one. It is rendered without overlap: the
 * first half on the tail of the previous clip and the second half on the head of this clip, so the
 * timeline length does not change.
 */
data class Transition(
    val type: String,
    val durationUs: Long = 600_000L,
)

data class Clip(
    val id: String = newId(),
    val kind: ClipKind,
    val assetId: String? = null,
    /** Position on the timeline. */
    val startUs: Long = 0L,
    /** Source range. For IMAGE/TEXT/STICKER the source is static and only the length matters. */
    val sourceInUs: Long = 0L,
    val sourceOutUs: Long,
    val speed: Float = 1f,
    val speedCurve: List<SpeedCurve.Point> = emptyList(),
    val speedCurveName: String? = null,
    val keepPitch: Boolean = true,
    val reversed: Boolean = false,
    val volume: Float = 1f,
    val muted: Boolean = false,
    val fadeInUs: Long = 0L,
    val fadeOutUs: Long = 0L,
    val voicePreset: String? = null,
    val transform: Transform = Transform(),
    val keyframes: List<Keyframe> = emptyList(),
    val animation: Animation = Animation(),
    val crop: CropRect = CropRect(),
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    val color: ColorAdjust = ColorAdjust(),
    val mask: Mask = Mask(),
    val chroma: ChromaKey = ChromaKey(),
    val mosaic: Mosaic = Mosaic(),
    val blend: BlendMode = BlendMode.NORMAL,
    val text: TextContent? = null,
    /** Emoji, short glyph, or "vec:<id>" for the app's own vector stickers. */
    val sticker: String? = null,
    val label: String? = null,
    val effects: List<ClipEffect> = emptyList(),
    val transitionIn: Transition? = null,
    /** Main color of vector stickers; 0 = the sticker's own colors. */
    val stickerColor: Int = 0,
) {
    val sourceDurationUs: Long get() = (sourceOutUs - sourceInUs).coerceAtLeast(0L)

    /** Duration on the timeline after applying speed (constant or curve). */
    val durationUs: Long
        get() = when {
            kind == ClipKind.IMAGE || kind == ClipKind.TEXT || kind == ClipKind.STICKER -> sourceDurationUs
            speedCurve.size >= 2 -> SpeedCurve.outputDurationUs(sourceDurationUs, speedCurve)
            else -> (sourceDurationUs / speed.toDouble()).toLong()
        }

    val endUs: Long get() = startUs + durationUs

    val isVisual: Boolean get() = kind != ClipKind.AUDIO

    fun contains(timeUs: Long): Boolean = timeUs >= startUs && timeUs < endUs

    /** Maps a timeline time inside this clip to the source time of the media. */
    fun timelineToSourceUs(timelineUs: Long): Long {
        val offset = (timelineUs - startUs).coerceIn(0L, durationUs)
        return when {
            kind == ClipKind.IMAGE || kind == ClipKind.TEXT || kind == ClipKind.STICKER -> sourceInUs
            speedCurve.size >= 2 -> sourceInUs + SpeedCurve.outputToSourceUs(offset, sourceDurationUs, speedCurve)
            else -> sourceInUs + (offset * speed.toDouble()).toLong()
        }
    }
}

enum class TrackKind { MAIN, OVERLAY, AUDIO, TEXT }

data class Track(
    val id: String = newId(),
    val kind: TrackKind,
    val name: String = "",
    val clips: List<Clip> = emptyList(),
    val muted: Boolean = false,
    val hidden: Boolean = false,
    val locked: Boolean = false,
) {
    val endUs: Long get() = clips.maxOfOrNull { it.endUs } ?: 0L
    fun clipAt(timeUs: Long): Clip? = clips.firstOrNull { it.contains(timeUs) }
}

enum class MarkerKind { USER, BEAT, CHAPTER }

data class Marker(
    val id: String = newId(),
    val timeUs: Long,
    val label: String = "",
    val color: Int = 0xFFFFC107.toInt(),
    val kind: MarkerKind = MarkerKind.USER,
)

enum class ProgressStyle { BAR, LINE, SEGMENTS }
enum class ProgressPosition { TOP, BOTTOM }

/** Timeline progress indicator burned into the video; chapters come from CHAPTER markers. */
data class ProgressBar(
    val enabled: Boolean = false,
    val style: ProgressStyle = ProgressStyle.BAR,
    val position: ProgressPosition = ProgressPosition.BOTTOM,
    val thickness: Float = 0.012f,
    val foreground: Int = 0xFFFF3D6E.toInt(),
    val background: Int = 0x66FFFFFF,
    val showLabels: Boolean = true,
    val labelColor: Int = 0xFFFFFFFF.toInt(),
)

data class Ducking(
    val enabled: Boolean = false,
    /** Music gain while voice is present (0..1). */
    val duckGain: Float = 0.25f,
    val attackUs: Long = 250_000L,
    val releaseUs: Long = 500_000L,
)

data class Watermark(
    val enabled: Boolean = false,
    val text: String = "ZairCut",
    val imageAssetId: String? = null,
    val x: Float = 0.8f,
    val y: Float = -0.85f,
    val opacity: Float = 0.6f,
)

data class Project(
    val formatVersion: Int = PROJECT_FORMAT_VERSION,
    val id: String = newId(),
    val name: String,
    val createdAt: Long,
    val updatedAt: Long,
    val canvas: Canvas = Canvas(),
    val assets: List<MediaAsset> = emptyList(),
    val tracks: List<Track> = listOf(Track(kind = TrackKind.MAIN, name = "Principal")),
    val markers: List<Marker> = emptyList(),
    val coverTimeUs: Long = 0L,
    val coverAssetId: String? = null,
    val progressBar: ProgressBar = ProgressBar(),
    val ducking: Ducking = Ducking(),
    val watermark: Watermark = Watermark(),
    /** Keep other tracks in sync when the main track changes length. */
    val rippleSync: Boolean = true,
) {
    val mainTrack: Track get() = tracks.first { it.kind == TrackKind.MAIN }
    val durationUs: Long get() = tracks.maxOfOrNull { it.endUs } ?: 0L
    fun asset(id: String?): MediaAsset? = if (id == null) null else assets.firstOrNull { it.id == id }
    fun track(id: String): Track? = tracks.firstOrNull { it.id == id }
    fun findClip(clipId: String): Pair<Track, Clip>? {
        for (t in tracks) for (c in t.clips) if (c.id == clipId) return t to c
        return null
    }

    companion object {
        fun create(name: String, now: Long, aspectW: Int = 9, aspectH: Int = 16): Project =
            Project(name = name, createdAt = now, updatedAt = now, canvas = Canvas(aspectW = aspectW, aspectH = aspectH))
    }
}
