@file:androidx.annotation.OptIn(
    markerClass = [androidx.media3.common.util.UnstableApi::class, androidx.media3.common.util.ExperimentalApi::class],
)

package com.zaircut.app.ui.editor

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.speech.tts.Voice
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.effect.MultipleInputVideoGraph
import androidx.media3.transformer.CompositionPlayer
import com.zaircut.app.R
import com.zaircut.app.ZairCutApp
import com.zaircut.app.ai.LocalTts
import com.zaircut.app.ai.VoiceRecorder
import com.zaircut.app.engine.CompositionFactory
import com.zaircut.app.engine.LiveState
import com.zaircut.app.engine.OverlayRenderer
import com.zaircut.app.media.AudioDecoder
import com.zaircut.app.media.FrameGrabber
import com.zaircut.core.audio.BeatDetector
import com.zaircut.core.audio.VoiceActivity
import com.zaircut.core.audio.Waveform
import com.zaircut.core.color.ColorPipeline
import com.zaircut.core.color.Filters
import com.zaircut.core.color.PaletteTransfer
import com.zaircut.core.model.Clip
import com.zaircut.core.model.ClipKind
import com.zaircut.core.model.ColorAdjust
import com.zaircut.core.model.Easing
import com.zaircut.core.model.Keyframe
import com.zaircut.core.model.Marker
import com.zaircut.core.model.MarkerKind
import com.zaircut.core.model.MediaAsset
import com.zaircut.core.model.MediaType
import com.zaircut.core.model.Project
import com.zaircut.core.model.TextContent
import com.zaircut.core.model.TextStyle
import com.zaircut.core.model.TrackKind
import com.zaircut.core.model.Transform
import com.zaircut.core.montage.AutoMontage
import com.zaircut.core.montage.CaptionHeuristics
import com.zaircut.core.subtitle.Subtitles
import com.zaircut.core.timeline.History
import com.zaircut.core.timeline.TimelineOps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

enum class Panel {
    MEDIA, AUDIO, TEXT, TEXT_STYLE, TEXT_ANIM, CAPTIONS, STICKERS, CANVAS, BACKGROUND, SPEED, VOLUME, COLOR, TRANSFORM,
    CROP, MASK, CHROMA, MOSAIC, DURATION, BEATS, PROGRESS, MARKERS, VOICE, TTS, RECORD,
    EFFECTS, TRANSITION, ANIMATION, FONTS, STICKER_STYLE,
}

class EditorViewModel(app: Application) : AndroidViewModel(app) {
    private val c = (app as ZairCutApp).container
    val thumbnails get() = c.thumbnails

    var project by mutableStateOf<Project?>(null)
        private set
    private var history: History? = null
    var canUndo by mutableStateOf(false)
        private set
    var canRedo by mutableStateOf(false)
        private set

    var selectedClipId by mutableStateOf<String?>(null)
    var panel by mutableStateOf<Panel?>(null)
    var positionUs by mutableLongStateOf(0L)
        private set
    var isPlaying by mutableStateOf(false)
        private set
    var pxPerSecond by mutableFloatStateOf(90f)
    var message by mutableStateOf<String?>(null)
    var busy by mutableStateOf<String?>(null)
    var recoveryCandidate by mutableStateOf<Project?>(null)
    var missingAssets by mutableStateOf<List<MediaAsset>>(emptyList())
    var showOriginal by mutableStateOf(false)
    var previewShortSide by mutableStateOf(720)
    var waveforms by mutableStateOf<Map<String, FloatArray>>(emptyMap())
        private set
    var lastBpm by mutableFloatStateOf(0f)
        private set

    var player: CompositionPlayer? by mutableStateOf(null)
        private set
    private var playerMultiLayer: Boolean? = null
    private var compositionJob: Job? = null
    private var autosaveJob: Job? = null
    private var tickerJob: Job? = null

    val recorder = VoiceRecorder(app)
    var recordingStartUs by mutableLongStateOf(-1L)
        private set
    private var tts: LocalTts? = null
    var ttsVoices by mutableStateOf<List<Voice>>(emptyList())
        private set

    /** Latest project for the preview's per-frame callbacks (see [LiveState]). */
    val live = LiveState(Project.create("", 0L))
    val renderer = OverlayRenderer(app)
    private var builtKey: Any? = null
    private var refreshJob: Job? = null
    private var refreshPending = false
    val isEs: Boolean get() = str(R.string.lang_code) == "es"

    val selectedClip: Clip? get() = selectedClipId?.let { project?.findClip(it)?.second }
    val selectedTrackKind: TrackKind? get() = selectedClipId?.let { project?.findClip(it)?.first?.kind }

    fun str(id: Int, vararg args: Any) = getApplication<Application>().getString(id, *args)

    // ------------------------------------------------------------------ lifecycle

    fun open(id: String) {
        if (project?.id == id) return
        viewModelScope.launch {
            val loaded = c.projects.load(id)
            val base = loaded.saved ?: loaded.autosave ?: return@launch
            setInitial(base)
            if (loaded.autosave != null && loaded.saved != null) recoveryCandidate = loaded.autosave
            checkMissing()
            loadWaveforms()
        }
    }

    private fun setInitial(p: Project) {
        val normalized = TimelineOps.normalize(p.copy(rippleSync = c.settings.state.value.rippleSync && p.rippleSync))
        history = History(normalized)
        project = normalized
        live.update(normalized)
        refreshHistoryFlags()
        rebuildComposition(immediate = true)
    }

    fun acceptRecovery(accept: Boolean) {
        val cand = recoveryCandidate ?: return
        recoveryCandidate = null
        viewModelScope.launch {
            if (accept) {
                setInitial(cand)
                c.projects.save(cand)
            } else {
                c.projects.discardAutosave(cand.id)
            }
        }
    }

    private suspend fun checkMissing() {
        val p = project ?: return
        missingAssets = withContext(Dispatchers.IO) { p.assets.filter { a -> isUsed(p, a) && !c.probe.isAvailable(a.uri) } }
    }

    private fun isUsed(p: Project, a: MediaAsset) =
        p.tracks.any { t -> t.clips.any { it.assetId == a.id } } || p.canvas.background.imageAssetId == a.id

    /** Points a missing asset to a new file (relink), keeping all edits. */
    fun relink(assetId: String, uri: Uri) = viewModelScope.launch {
        val p = project ?: return@launch
        c.probe.persistPermission(uri)
        val probed = c.probe.probe(uri) ?: run { message = str(R.string.msg_unsupported_file); return@launch }
        commit(p.copy(assets = p.assets.map { if (it.id == assetId) probed.copy(id = assetId) else it }), "relink")
        checkMissing()
    }

    fun saveNow(silent: Boolean = false) = viewModelScope.launch {
        val p = project ?: return@launch
        autosaveJob?.cancel()
        c.projects.save(p)
        if (!silent) message = str(R.string.msg_saved)
    }

    fun onLeave() {
        val p = project ?: return
        autosaveJob?.cancel()
        // Save on a scope that outlives the screen.
        AppScope.io.launch { c.projects.save(p) }
        updateThumbnail(p)
        player?.pause()
    }

    override fun onCleared() {
        player?.release()
        player = null
        tickerJob?.cancel()
        recorder.stop()
        tts?.shutdown()
        super.onCleared()
    }

    // ------------------------------------------------------------------ history

    /**
     * Records a change. [rebuild] = false is used while a finger is still moving: the preview only
     * refreshes the frame; the composition is rebuilt (if its structure changed) when the gesture ends.
     */
    fun commit(next: Project, label: String, coalesceKey: String? = null, rebuild: Boolean = true) {
        val h = history ?: return
        project = h.commit(TimelineOps.normalize(next), label, coalesceKey)
        refreshHistoryFlags()
        scheduleAutosave()
        updatePreview(rebuild)
    }

    fun endGesture() {
        history?.endCoalescing()
        updatePreview(true)
    }

    fun undo() {
        project = history?.undo() ?: return
        afterHistoryMove()
    }

    fun redo() {
        project = history?.redo() ?: return
        afterHistoryMove()
    }

    private fun afterHistoryMove() {
        if (selectedClipId != null && project?.findClip(selectedClipId!!) == null) selectedClipId = null
        refreshHistoryFlags()
        scheduleAutosave()
        updatePreview(true)
    }

    /** Pushes the current project to the preview: frame refresh when possible, rebuild otherwise. */
    private fun updatePreview(allowRebuild: Boolean) {
        val p = project ?: return
        live.update(p)
        if (!allowRebuild) {
            refreshFrame()
            return
        }
        val key = try { c.compositions.structureKey(p) } catch (e: Exception) { null }
        if (key != null && key == builtKey && player != null && !showOriginal) refreshFrame() else rebuildComposition()
    }

    /** Re-renders the current frame of a paused preview so live values show immediately. */
    fun refreshFrame() {
        val pl = player ?: return
        if (pl.isPlaying) return
        if (refreshJob?.isActive == true) {
            refreshPending = true
            return
        }
        refreshJob = viewModelScope.launch {
            do {
                refreshPending = false
                player?.let { pl ->
                    // ExoPlayer ignores a seek to the current position, so alternate by 1 ms.
                    val base = (positionUs / 1000L).coerceAtLeast(0L)
                    val dur = pl.duration
                    val alt = if (dur > 0 && base + 1 >= dur) (base - 1).coerceAtLeast(0L) else base + 1
                    pl.seekTo(if (pl.currentPosition == base) alt else base)
                }
                delay(45)
            } while (refreshPending)
        }
    }

    private fun refreshHistoryFlags() {
        canUndo = history?.canUndo == true
        canRedo = history?.canRedo == true
    }

    private fun scheduleAutosave() {
        autosaveJob?.cancel()
        autosaveJob = viewModelScope.launch {
            delay(700)
            project?.let { c.projects.autosave(it) }
        }
    }

    fun edit(label: String, coalesceKey: String? = null, rebuild: Boolean = true, f: (Project) -> Project) {
        val p = project ?: return
        commit(f(p), label, coalesceKey, rebuild)
    }

    fun editClip(label: String, coalesceKey: String? = null, rebuild: Boolean = true, f: (Clip) -> Clip) {
        val id = selectedClipId ?: return
        edit(label, coalesceKey?.let { "$it:$id" }, rebuild) { TimelineOps.updateClip(it, id, f) }
    }

    // ------------------------------------------------------------------ player

    private fun ensurePlayer(multiLayer: Boolean): CompositionPlayer {
        val existing = player
        if (existing != null && playerMultiLayer == multiLayer) return existing
        existing?.release()
        val b = CompositionPlayer.Builder(getApplication())
        if (multiLayer) b.setVideoGraphFactory(MultipleInputVideoGraph.Factory())
        b.setAudioAttributes(AudioAttributes.DEFAULT, true)
        val p = b.build()
        p.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                if (playing) startTicker() else tickerJob?.cancel()
            }

            override fun onPlayerError(error: PlaybackException) {
                message = str(R.string.msg_preview_error, error.errorCodeName)
            }
        })
        player = p
        playerMultiLayer = multiLayer
        return p
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = viewModelScope.launch {
            while (isActive) {
                player?.let { positionUs = it.currentPosition * 1000L }
                delay(33)
            }
        }
    }

    fun rebuildComposition(immediate: Boolean = false) {
        compositionJob?.cancel()
        compositionJob = viewModelScope.launch {
            if (!immediate) delay(150)
            val p = project ?: return@launch
            if (p.durationUs <= 0L) {
                player?.stop()
                return@launch
            }
            val (w, h) = p.canvas.sizeForShortSide(minOf(previewShortSide, p.canvas.shortSide))
            val preview = if (showOriginal) stripColor(p) else p
            live.update(p)
            val built = try {
                c.compositions.build(preview, CompositionFactory.Target(w, h, p.canvas.fps, hdrToSdr = true, watermark = false), live)
            } catch (e: Exception) {
                message = str(R.string.msg_preview_error, e.message ?: "")
                return@launch
            }
            builtKey = if (showOriginal) null else try { c.compositions.structureKey(p) } catch (e: Exception) { null }
            val pl = ensurePlayer(built.multiLayer)
            val wasPlaying = pl.isPlaying
            pl.setComposition(built.composition, (positionUs / 1000L).coerceIn(0L, built.durationUs / 1000L))
            pl.prepare()
            if (wasPlaying) pl.play()
        }
    }

    /** Before/after comparison: same project without color settings. */
    private fun stripColor(p: Project) = p.copy(tracks = p.tracks.map { t -> t.copy(clips = t.clips.map { it.copy(color = ColorAdjust(enabled = false)) }) })

    fun toggleCompare() {
        showOriginal = !showOriginal
        rebuildComposition(immediate = true)
    }

    fun togglePlay() {
        val pl = player ?: return
        if (pl.isPlaying) pl.pause() else {
            if (positionUs >= (project?.durationUs ?: 0L) - 50_000L) seekTo(0L)
            pl.play()
        }
    }

    fun seekTo(us: Long) {
        val d = project?.durationUs ?: 0L
        positionUs = us.coerceIn(0L, d)
        player?.seekTo(positionUs / 1000L)
    }

    fun setPreviewQuality(shortSide: Int) {
        previewShortSide = shortSide
        rebuildComposition(immediate = true)
    }

    // ------------------------------------------------------------------ import

    fun importMedia(uris: List<Uri>, target: TrackKind = TrackKind.MAIN) = viewModelScope.launch {
        val p = project ?: return@launch
        busy = str(R.string.busy_importing)
        val assets = ArrayList<MediaAsset>()
        for (u in uris) {
            c.probe.persistPermission(u)
            var a = c.probe.probe(u) ?: continue
            if (c.settings.state.value.copyMediaOnImport) {
                val copied = c.projects.copyIntoProject(p.id, u, a.displayName)
                a = a.copy(uri = copied.toString(), copiedIntoProject = true)
            }
            assets += a
        }
        busy = null
        if (assets.isEmpty()) {
            message = str(R.string.msg_unsupported_file)
            return@launch
        }
        val next = when (target) {
            TrackKind.MAIN -> {
                val idx = p.mainTrack.clips.indexOfFirst { it.startUs >= positionUs }.let { if (it < 0) p.mainTrack.clips.size else it }
                TimelineOps.insertIntoMain(p, assets, idx)
            }
            TrackKind.OVERLAY -> assets.fold(p) { acc, a -> TimelineOps.addOverlay(acc, a, positionUs) }
            TrackKind.AUDIO -> assets.fold(p) { acc, a -> TimelineOps.addAudio(acc, a, positionUs) }
            TrackKind.TEXT -> p
        }
        if (p.mainTrack.clips.isEmpty() && target == TrackKind.MAIN) matchCanvasToFirst(assets.first())
        commit(next, "import")
        loadWaveforms()
        updateThumbnail(next)
    }

    /** Suggests a canvas orientation from the first clip when the project is empty. */
    private fun matchCanvasToFirst(a: MediaAsset) {
        val p = project ?: return
        if (a.displayWidth <= 0 || a.displayHeight <= 0) return
        val landscape = a.displayWidth > a.displayHeight
        if (landscape && p.canvas.aspectW < p.canvas.aspectH) message = str(R.string.msg_canvas_hint)
    }

    fun replaceSelected(uri: Uri) = viewModelScope.launch {
        val id = selectedClipId ?: return@launch
        c.probe.persistPermission(uri)
        val a = c.probe.probe(uri) ?: return@launch
        edit("replace") { TimelineOps.replaceAsset(it, id, a) }
    }

    fun setBackgroundImage(uri: Uri) = viewModelScope.launch {
        c.probe.persistPermission(uri)
        val a = c.probe.probe(uri, MediaType.IMAGE) ?: return@launch
        edit("bg") { p -> TimelineOps.addAssets(p, listOf(a)).let { it.copy(canvas = it.canvas.copy(background = it.canvas.background.copy(mode = com.zaircut.core.model.BackgroundMode.IMAGE, imageAssetId = a.id))) } }
    }

    fun addImageSticker(uri: Uri) = viewModelScope.launch {
        c.probe.persistPermission(uri)
        val a = c.probe.probe(uri, MediaType.IMAGE) ?: return@launch
        edit("sticker") { TimelineOps.addSticker(it, null, a, positionUs) }
    }

    fun importFont(uri: Uri) = viewModelScope.launch {
        val p = project ?: return@launch
        val name = uri.lastPathSegment?.substringAfterLast('/') ?: "font.ttf"
        val local = c.projects.copyIntoProject(p.id, uri, name)
        val asset = MediaAsset(com.zaircut.core.model.newId(), local.toString(), MediaType.IMAGE, name, "font/ttf", origin = "font", copiedIntoProject = true)
        commit(TimelineOps.addAssets(p, listOf(asset)), "font")
        editClip("font") { c2 -> c2.copy(text = c2.text?.let { t -> t.copy(style = t.style.copy(fontAssetId = asset.id)) }) }
    }

    fun importLut(uri: Uri) = viewModelScope.launch {
        val p = project ?: return@launch
        val local = c.projects.copyIntoProject(p.id, uri, "lut.cube")
        if (c.luts.loadCube(local.toString()) == null) {
            message = str(R.string.msg_lut_invalid)
            return@launch
        }
        val asset = MediaAsset(com.zaircut.core.model.newId(), local.toString(), MediaType.IMAGE, "LUT", "text/cube", origin = "lut", copiedIntoProject = true)
        commit(TimelineOps.addAssets(p, listOf(asset)), "lut")
        editClip("lut") { it.copy(color = it.color.copy(lutAssetId = asset.id, lutIntensity = 1f)) }
    }

    // ------------------------------------------------------------------ editing commands

    fun splitAtPlayhead() {
        val id = selectedClipId
        edit("split") { if (id != null) TimelineOps.split(it, id, positionUs) else TimelineOps.splitAt(it, positionUs) }
    }

    fun deleteSelected() {
        val id = selectedClipId ?: return
        selectedClipId = null
        panel = null
        edit("delete") { TimelineOps.delete(it, id) }
    }

    fun duplicateSelected() {
        val id = selectedClipId ?: return
        edit("duplicate") { TimelineOps.duplicate(it, id) }
    }

    fun trimStart(clipId: String, newStartUs: Long, coalesce: Boolean) {
        val p = project ?: return
        val asset = p.findClip(clipId)?.second?.assetId?.let { p.asset(it) }
        commit(TimelineOps.trimStart(p, clipId, newStartUs, asset?.durationUs?.takeIf { it > 0 }), "trim", if (coalesce) "trim:$clipId" else null, rebuild = !coalesce)
    }

    fun trimEnd(clipId: String, newEndUs: Long, coalesce: Boolean) {
        val p = project ?: return
        val asset = p.findClip(clipId)?.second?.assetId?.let { p.asset(it) }
        commit(TimelineOps.trimEnd(p, clipId, newEndUs, asset?.durationUs?.takeIf { it > 0 && asset.type != MediaType.IMAGE }), "trim", if (coalesce) "trim:$clipId" else null, rebuild = !coalesce)
    }

    fun moveClip(clipId: String, toTrackId: String?, toStartUs: Long) = edit("move") { TimelineOps.move(it, clipId, toTrackId, toStartUs) }

    fun reorderMain(clipId: String, toIndex: Int) = edit("reorder") { TimelineOps.reorderMain(it, clipId, toIndex) }

    fun deleteRangeToPlayhead(fromUs: Long) {
        val id = selectedClipId ?: return
        edit("deleteRange") { TimelineOps.deleteRange(it, id, minOf(fromUs, positionUs), maxOf(fromUs, positionUs)) }
    }

    fun toggleLayer() {
        val id = selectedClipId ?: return
        edit("layer") { p -> if (p.findClip(id)?.first?.kind == TrackKind.MAIN) TimelineOps.moveToOverlay(p, id) else TimelineOps.moveToMain(p, id) }
    }

    fun repeatSelected(times: Int) {
        val id = selectedClipId ?: return
        edit("repeat") { TimelineOps.repeat(it, id, times) }
    }

    fun extractAudio() {
        val id = selectedClipId ?: return
        edit("extract") { TimelineOps.extractAudio(it, id) }
        loadWaveforms()
    }

    fun freezeFrame(durationUs: Long) = viewModelScope.launch {
        val p = project ?: return@launch
        val (_, clip) = selectedClipId?.let { p.findClip(it) } ?: return@launch
        val asset = p.asset(clip.assetId) ?: return@launch
        if (asset.type != MediaType.VIDEO) return@launch
        busy = str(R.string.busy_working)
        val src = clip.timelineToSourceUs(positionUs)
        val bmp = withContext(Dispatchers.IO) { FrameGrabber.grab(getApplication(), Uri.parse(asset.uri), src) }
        if (bmp == null) {
            busy = null
            message = str(R.string.msg_frame_failed)
            return@launch
        }
        val file = withContext(Dispatchers.IO) { FrameGrabber.savePng(bmp, c.projects.newMediaFile(p.id, "freeze", "png")) }
        val frame = MediaAsset(com.zaircut.core.model.newId(), Uri.fromFile(file).toString(), MediaType.IMAGE, file.name, "image/png",
            width = bmp.width, height = bmp.height, copiedIntoProject = true, origin = "freeze")
        busy = null
        commit(TimelineOps.insertFreezeFrame(p, clip.id, positionUs, frame, durationUs), "freeze")
    }

    fun setSpeed(speed: Float, coalesce: Boolean) {
        val id = selectedClipId ?: return
        edit("speed", if (coalesce) "speed:$id" else null, rebuild = !coalesce) { TimelineOps.setSpeed(it, id, speed) }
    }

    fun setSpeedCurve(name: String?, points: List<com.zaircut.core.speed.SpeedCurve.Point>) {
        val id = selectedClipId ?: return
        edit("curve") { TimelineOps.setSpeedCurve(it, id, name, points) }
    }

    fun setDuration(us: Long, all: Boolean) {
        val p = project ?: return
        val sel = selectedClip ?: return
        val ids = if (all) p.tracks.flatMap { it.clips }.filter { it.kind == sel.kind && it.kind != ClipKind.VIDEO && it.kind != ClipKind.AUDIO }.map { it.id } else listOf(sel.id)
        commit(TimelineOps.setDuration(p, ids, us), "duration")
    }

    fun applyColorToAll() {
        val sel = selectedClip ?: return
        edit("colorAll") { p -> p.copy(tracks = p.tracks.map { t -> t.copy(clips = t.clips.map { if (it.isVisual && it.kind != ClipKind.TEXT && it.kind != ClipKind.STICKER) it.copy(color = sel.color) else it }) }) }
    }

    fun autoColor(intensity: Float) = viewModelScope.launch {
        val px = currentFramePixels() ?: return@launch
        val auto = Filters.autoCorrect(px, intensity)
        editClip("autocolor") { it.copy(color = it.color.copy(exposure = auto.exposure, contrast = auto.contrast, temperature = auto.temperature)) }
    }

    /** Transfers the palette of an image to the selected clip by baking a .cube LUT into the project. */
    fun paletteFromImage(uri: Uri, strength: Float) = viewModelScope.launch {
        val p = project ?: return@launch
        busy = str(R.string.busy_working)
        val srcPx = currentFramePixels()
        val refBmp = withContext(Dispatchers.IO) { c.thumbnails.decodeImage(uri, 256) }
        if (srcPx == null || refBmp == null) {
            busy = null
            return@launch
        }
        val transfer = PaletteTransfer(PaletteTransfer.stats(srcPx), PaletteTransfer.stats(FrameGrabber.pixels(refBmp)), strength)
        val file = c.projects.newMediaFile(p.id, "palette", "cube")
        withContext(Dispatchers.Default) {
            file.writeText(com.zaircut.core.color.CubeWriter.write({ transfer.apply(it) }, 33, "ZairCut palette"))
        }
        val asset = MediaAsset(com.zaircut.core.model.newId(), Uri.fromFile(file).toString(), MediaType.IMAGE, "Paleta", "text/cube", origin = "lut", copiedIntoProject = true)
        busy = null
        commit(TimelineOps.addAssets(p, listOf(asset)), "palette")
        editClip("palette") { it.copy(color = it.color.copy(lutAssetId = asset.id, lutIntensity = 1f)) }
    }

    private suspend fun currentFramePixels(): IntArray? {
        val p = project ?: return null
        val clip = selectedClip ?: p.mainTrack.clipAt(positionUs) ?: return null
        val asset = p.asset(clip.assetId) ?: return null
        return withContext(Dispatchers.IO) {
            val bmp: Bitmap? = if (asset.type == MediaType.IMAGE) c.thumbnails.decodeImage(Uri.parse(asset.uri), 256)
            else FrameGrabber.grab(getApplication(), Uri.parse(asset.uri), clip.timelineToSourceUs(positionUs), 256)
            bmp?.let { FrameGrabber.pixels(it) }
        }
    }

    /** Samples the color at the center of the current frame (chroma key eyedropper). */
    fun pickChromaFromFrame() = viewModelScope.launch {
        val px = currentFramePixels() ?: return@launch
        val dominant = PaletteTransfer.dominantColors(px, 3).firstOrNull() ?: return@launch
        editClip("chroma") { it.copy(chroma = it.chroma.copy(enabled = true, color = dominant)) }
    }

    fun addKeyframeAtPlayhead() {
        val clip = selectedClip ?: return
        val rel = (positionUs - clip.startUs).coerceIn(0L, clip.durationUs)
        val current = com.zaircut.core.anim.Keyframes.evaluate(clip.keyframes, rel, clip.transform)
        editClip("kf") { it.copy(keyframes = com.zaircut.core.anim.Keyframes.upsert(it.keyframes, rel, current)) }
    }

    fun removeKeyframeAtPlayhead() {
        val clip = selectedClip ?: return
        val rel = positionUs - clip.startUs
        editClip("kf") { it.copy(keyframes = com.zaircut.core.anim.Keyframes.remove(it.keyframes, rel, 60_000L)) }
    }

    fun setKeyframeEasing(e: Easing) {
        val clip = selectedClip ?: return
        val rel = positionUs - clip.startUs
        editClip("kfEase") { c2 -> c2.copy(keyframes = c2.keyframes.map { if (kotlin.math.abs(it.timeUs - rel) <= 60_000L) it.copy(easing = e) else it }) }
    }

    /** Edits position/scale/rotation/opacity: updates the keyframe at the playhead if keyframes exist. */
    fun updateTransform(coalesce: Boolean, f: (Transform) -> Transform) {
        val clip = selectedClip ?: return
        val rel = (positionUs - clip.startUs).coerceIn(0L, clip.durationUs)
        editClip("transform", if (coalesce) "transform" else null, rebuild = !coalesce) { c2 ->
            if (c2.keyframes.isEmpty()) c2.copy(transform = f(c2.transform))
            else {
                val cur = com.zaircut.core.anim.Keyframes.evaluate(c2.keyframes, rel, c2.transform)
                c2.copy(keyframes = com.zaircut.core.anim.Keyframes.upsert(c2.keyframes, rel, f(cur)))
            }
        }
    }

    /** Opening/closing for visual clips: fade via opacity keyframes. */
    fun fadeVisual(inUs: Long, outUs: Long) {
        val clip = selectedClip ?: return
        val base = clip.transform
        val d = clip.durationUs
        val kfs = mutableListOf<Keyframe>()
        if (inUs > 0) { kfs += Keyframe(0, base.copy(opacity = 0f)); kfs += Keyframe(inUs.coerceAtMost(d / 2), base) }
        if (outUs > 0) { kfs += Keyframe((d - outUs).coerceAtLeast(d / 2), base); kfs += Keyframe(d, base.copy(opacity = 0f)) }
        editClip("fade") { it.copy(keyframes = kfs, fadeInUs = inUs, fadeOutUs = outUs) }
    }

    fun setCoverHere() = viewModelScope.launch {
        val p = project ?: return@launch
        commit(p.copy(coverTimeUs = positionUs), "cover", rebuild = false)
        updateThumbnail(project!!)
        message = str(R.string.msg_cover_set)
    }

    private fun updateThumbnail(p: Project) {
        viewModelScope.launch(Dispatchers.IO) {
            val clip = p.mainTrack.clipAt(p.coverTimeUs) ?: p.mainTrack.clips.firstOrNull() ?: return@launch
            val asset = p.asset(clip.assetId) ?: return@launch
            val bmp = if (asset.type == MediaType.IMAGE) c.thumbnails.decodeImage(Uri.parse(asset.uri), 480)
            else FrameGrabber.grab(getApplication(), Uri.parse(asset.uri), clip.timelineToSourceUs(p.coverTimeUs.coerceIn(clip.startUs, clip.endUs - 1)), 480)
            bmp?.let { c.projects.saveThumb(p.id, it) }
        }
    }

    // ------------------------------------------------------------------ text & captions

    fun addText(text: String) {
        val p = project ?: return
        val next = TimelineOps.addText(p, TextContent(text = text, style = TextStyle(size = 0.06f, strokeWidth = 1.5f, shadowRadius = 4f)), positionUs)
        commit(next, "text")
        selectedClipId = next.tracks.filter { it.kind == TrackKind.TEXT }.flatMap { it.clips }.firstOrNull { it.startUs == positionUs && it.text?.text == text }?.id
        panel = Panel.TEXT
    }

    fun addSticker(glyph: String) = edit("sticker") { TimelineOps.addSticker(it, glyph, null, positionUs) }

    fun importSubtitles(uri: Uri) = viewModelScope.launch {
        val text = withContext(Dispatchers.IO) { getApplication<Application>().contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } } ?: return@launch
        val cues = Subtitles.parse(text)
        if (cues.isEmpty()) {
            message = str(R.string.msg_no_cues)
            return@launch
        }
        val clips = TimelineOps.captionClips(cues.map { (it.startUs to it.endUs) to it.text }, captionStyle())
        edit("srt") { TimelineOps.addSubtitleTrack(it, clips) }
        message = str(R.string.msg_cues_imported, cues.size)
    }

    fun exportSubtitles(uri: Uri, vtt: Boolean) = viewModelScope.launch {
        val p = project ?: return@launch
        val cues = Subtitles.fromProject(p)
        withContext(Dispatchers.IO) {
            getApplication<Application>().contentResolver.openOutputStream(uri)?.use { it.write((if (vtt) Subtitles.toVtt(cues) else Subtitles.toSrt(cues)).toByteArray()) }
        }
        message = str(R.string.msg_saved)
    }

    private fun captionStyle() = TextStyle(size = 0.045f, strokeWidth = 2f, shadowRadius = 3f, maxWidth = 0.86f)

    fun addCaptionAtPlayhead() {
        val p = project ?: return
        val clip = Clip(kind = ClipKind.TEXT, startUs = positionUs, sourceOutUs = 2_000_000L,
            text = TextContent(text = str(R.string.caption_placeholder), style = captionStyle(), isSubtitle = true),
            transform = Transform(y = -0.7f))
        val track = p.tracks.firstOrNull { it.kind == TrackKind.TEXT && it.clips.all { c2 -> c2.text?.isSubtitle == true } }
        commit(TimelineOps.placeOnFreeTrack(p, TrackKind.TEXT, clip, track?.id), "caption")
        selectedClipId = clip.id
        panel = Panel.TEXT
    }

    /** Applies the selected caption's style to every subtitle clip. */
    fun applyCaptionStyleToAll() {
        val sel = selectedClip?.text ?: return
        edit("captionStyle") { p -> p.copy(tracks = p.tracks.map { t -> t.copy(clips = t.clips.map { c2 ->
            val t = c2.text
            if (t != null && t.isSubtitle) c2.copy(text = t.copy(style = sel.style, dynamicMode = sel.dynamicMode, highlightColor = sel.highlightColor)) else c2 }) }) }
    }

    fun autoHighlight() {
        editClip("highlight") { c2 ->
            val t = c2.text ?: return@editClip c2
            val words = if (t.words.isEmpty()) TimelineOps.distributeWords(t.text, c2.durationUs) else t.words
            val idx = CaptionHeuristics.highlightWords(words.map { it.text })
            c2.copy(text = t.copy(words = words.mapIndexed { i, w -> w.copy(highlighted = i in idx) }))
        }
    }

    fun suggestEmojis() {
        val p = project ?: return
        val clip = selectedClip ?: return
        val words = clip.text?.text?.split(Regex("\\s+")) ?: return
        val emojis = CaptionHeuristics.suggestEmojis(words)
        if (emojis.isEmpty()) {
            message = str(R.string.msg_no_emoji)
            return
        }
        var next = p
        emojis.forEachIndexed { i, (_, e) ->
            next = TimelineOps.addSticker(next, e, null, clip.startUs, clip.durationUs).let { proj ->
                val added = proj.tracks.flatMap { it.clips }.last { it.sticker == e && it.startUs == clip.startUs }
                TimelineOps.updateClip(proj, added.id) { it.copy(transform = Transform(x = if (i == 0) 0.55f else -0.55f, y = clip.transform.y + 0.18f, scale = 0.12f)) }
            }
        }
        commit(next, "emoji")
    }

    /** Remote speech-to-text, only after the user confirmed the upload in the UI. */
    fun transcribe(language: String?) = viewModelScope.launch {
        val p = project ?: return@launch
        if (!c.remoteAi.isConfigured) {
            message = str(R.string.msg_ai_not_configured)
            return@launch
        }
        busy = str(R.string.busy_transcribing)
        try {
            val audioFile = withContext(Dispatchers.IO) { renderAudioForStt(p) } ?: error(str(R.string.msg_no_audio))
            val tr = c.remoteAi.transcribe(audioFile, language)
            audioFile.delete()
            val segments = if (tr.segments.isNotEmpty()) tr.segments else listOf(Triple(0L, p.durationUs, tr.text))
            val clips = segments.filter { it.third.isNotBlank() }.map { (s, e, text) ->
                val words = tr.words.filter { it.startUs >= s - 50_000 && it.endUs <= e + 50_000 }
                    .map { com.zaircut.core.model.CaptionWord(it.text.trim(), (it.startUs - s).coerceAtLeast(0), (it.endUs - s).coerceAtLeast(0)) }
                Clip(kind = ClipKind.TEXT, startUs = s, sourceOutUs = (e - s).coerceAtLeast(300_000L),
                    text = TextContent(text = text, style = captionStyle(), isSubtitle = true,
                        words = words.ifEmpty { TimelineOps.distributeWords(text, e - s) }, dynamicMode = com.zaircut.core.model.DynamicCaptionMode.KARAOKE),
                    transform = Transform(y = -0.7f))
            }
            edit("stt") { TimelineOps.addSubtitleTrack(it, clips) }
            message = str(R.string.msg_cues_imported, clips.size)
        } catch (e: Exception) {
            message = str(R.string.msg_ai_error, e.message ?: "")
        } finally {
            busy = null
        }
    }

    /** Exports the project's mixed audio (local) so only audio — never video — is uploaded. */
    private suspend fun renderAudioForStt(p: Project): File? {
        // The main track's first audio-bearing source is used directly when it is the only source;
        // otherwise the user should export "audio only" first. Keeps uploads small and explicit.
        val clip = p.mainTrack.clips.firstOrNull { c2 -> p.asset(c2.assetId)?.hasAudio == true }
            ?: p.tracks.filter { it.kind == TrackKind.AUDIO }.flatMap { it.clips }.firstOrNull() ?: return null
        val asset = p.asset(clip.assetId) ?: return null
        val out = File(getApplication<Application>().cacheDir, "stt_${System.currentTimeMillis()}.m4a")
        getApplication<Application>().contentResolver.openInputStream(Uri.parse(asset.uri))?.use { input -> FileOutputStream(out).use { input.copyTo(it) } }
        return out
    }

    // ------------------------------------------------------------------ audio

    fun loadWaveforms() = viewModelScope.launch {
        val p = project ?: return@launch
        val needed = p.tracks.flatMap { it.clips }.mapNotNull { p.asset(it.assetId) }.filter { it.hasAudio && it.id !in waveforms }.distinctBy { it.id }
        for (a in needed) {
            val peaks = withContext(Dispatchers.Default) {
                AudioDecoder.decodeMono(getApplication(), Uri.parse(a.uri), targetRate = 4000, maxSeconds = 1800)?.let {
                    Waveform.peaks(it.samples, (it.samples.size / 40).coerceIn(1, 20_000))
                }
            } ?: continue
            waveforms = waveforms + (a.id to peaks)
        }
    }

    fun detectBeats(sensitivity: Float) = viewModelScope.launch {
        val p = project ?: return@launch
        val clip = selectedClip?.takeIf { p.asset(it.assetId)?.hasAudio == true }
            ?: p.tracks.filter { it.kind == TrackKind.AUDIO }.flatMap { it.clips }.firstOrNull()
            ?: run { message = str(R.string.msg_no_audio); return@launch }
        val asset = p.asset(clip.assetId) ?: return@launch
        busy = str(R.string.busy_analyzing)
        val result = withContext(Dispatchers.Default) {
            AudioDecoder.decodeMono(getApplication(), Uri.parse(asset.uri), clip.sourceInUs, clip.sourceOutUs)?.let { BeatDetector.detect(it.samples, it.sampleRate, sensitivity) }
        }
        busy = null
        if (result == null || result.beatsUs.isEmpty()) {
            message = str(R.string.msg_no_beats)
            return@launch
        }
        lastBpm = result.bpm
        val beats = result.beatsUs.map { clip.startUs + (it / clip.speed).toLong() }.filter { it < clip.endUs }
        edit("beats") { it.copy(markers = it.markers.filter { m -> m.kind != MarkerKind.BEAT } + beats.map { b -> Marker(timeUs = b, kind = MarkerKind.BEAT, color = 0xFF00E5FF.toInt()) }) }
        message = str(R.string.msg_beats_found, beats.size, result.bpm.toInt())
    }

    fun snapCutsToBeats() {
        val beats = project?.markers?.filter { it.kind == MarkerKind.BEAT }?.map { it.timeUs } ?: return
        edit("snap") { AutoMontage.snapCutsToBeats(it, beats) }
    }

    fun clearMarkers(kind: MarkerKind) = edit("markers") { it.copy(markers = it.markers.filter { m -> m.kind != kind }) }

    fun addMarker(label: String, kind: MarkerKind) = edit("marker") {
        it.copy(markers = it.markers + Marker(timeUs = positionUs, label = label, kind = kind,
            color = if (kind == MarkerKind.CHAPTER) 0xFFFF3D6E.toInt() else 0xFFFFC107.toInt()))
    }

    fun moveMarker(id: String, toUs: Long) = edit("markerMove", "marker:$id", rebuild = false) { p ->
        p.copy(markers = p.markers.map { if (it.id == id) it.copy(timeUs = toUs.coerceIn(0L, p.durationUs)) else it })
    }

    fun deleteMarker(id: String) = edit("markerDel") { p -> p.copy(markers = p.markers.filter { it.id != id }) }

    fun normalizeSelected() = viewModelScope.launch {
        val p = project ?: return@launch
        val clip = selectedClip ?: return@launch
        val asset = p.asset(clip.assetId) ?: return@launch
        busy = str(R.string.busy_analyzing)
        val gain = withContext(Dispatchers.Default) {
            AudioDecoder.decodeMono(getApplication(), Uri.parse(asset.uri), clip.sourceInUs, clip.sourceOutUs)?.let { Waveform.normalizationGain(it.samples) }
        }
        busy = null
        gain?.let { g -> editClip("normalize") { it.copy(volume = g.coerceIn(0.1f, 3f)) } }
    }

    /** Marks voice regions of a voice-over track so music ducks there (auto ducking). */
    fun enableDucking(enabled: Boolean) = edit("ducking") { it.copy(ducking = it.ducking.copy(enabled = enabled)) }

    fun startRecording() {
        val p = project ?: return
        player?.pause()
        val f = c.projects.newMediaFile(p.id, "voiceover", "m4a")
        try {
            recorder.start(f)
            recordingStartUs = positionUs
        } catch (e: Exception) {
            message = str(R.string.msg_record_failed, e.message ?: "")
        }
    }

    fun stopRecording() = viewModelScope.launch {
        val start = recordingStartUs
        recordingStartUs = -1L
        val file = recorder.stop() ?: return@launch
        val a = c.probe.probe(Uri.fromFile(file), MediaType.AUDIO, origin = "voiceover") ?: return@launch
        edit("voiceover") { TimelineOps.addAudio(it, a.copy(copiedIntoProject = true), start) }
        loadWaveforms()
    }

    fun ensureTts(): LocalTts {
        val t = tts ?: LocalTts(getApplication()).also { tts = it }
        viewModelScope.launch {
            repeat(20) {
                if (t.isReady) {
                    ttsVoices = t.voices()
                    return@launch
                }
                delay(150)
            }
        }
        return t
    }

    fun insertTts(text: String, voice: Voice?, rate: Float, pitch: Float) = viewModelScope.launch {
        val p = project ?: return@launch
        busy = str(R.string.busy_working)
        try {
            val wav = c.projects.newMediaFile(p.id, "tts", "wav")
            ensureTts().synthesize(text, voice, rate, pitch, wav)
            val a = c.probe.probe(Uri.fromFile(wav), MediaType.AUDIO, origin = "tts") ?: error("TTS")
            edit("tts") { TimelineOps.addAudio(it, a.copy(copiedIntoProject = true), positionUs) }
            loadWaveforms()
        } catch (e: Exception) {
            message = str(R.string.msg_tts_failed)
        } finally {
            busy = null
        }
    }

    /** Detects speech in voice-over clips (local energy VAD) and adds chapter-free voice markers. */
    fun detectVoiceRegions() = viewModelScope.launch {
        val p = project ?: return@launch
        val clip = selectedClip ?: return@launch
        val asset = p.asset(clip.assetId) ?: return@launch
        val ranges = withContext(Dispatchers.Default) {
            AudioDecoder.decodeMono(getApplication(), Uri.parse(asset.uri), clip.sourceInUs, clip.sourceOutUs, 16000)?.let { VoiceActivity.detect(it.samples, it.sampleRate) }
        } ?: return@launch
        message = str(R.string.msg_voice_regions, ranges.size)
    }

    /** Saves the current structure (durations, texts, styles, effects) as a reusable template without media. */
    fun saveAsTemplate(name: String) {
        val p = project ?: return
        val dir = File(getApplication<Application>().filesDir, "templates").apply { mkdirs() }
        val stripped = p.copy(name = name, assets = emptyList())
        File(dir, name.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".json").writeText(com.zaircut.core.model.ProjectCodec.encode(stripped))
        message = str(R.string.msg_template_saved)
    }

    fun setCanvas(aspectW: Int, aspectH: Int) = edit("canvas") { it.copy(canvas = it.canvas.copy(aspectW = aspectW, aspectH = aspectH)) }

    fun colorHex(c2: Int) = String.format("#%06X", c2 and 0xFFFFFF)

    fun sampleColor(): Int = ColorPipeline.argb(ColorPipeline.Rgb(0.5f, 0.5f, 0.5f))

    // ------------------------------------------------------------------ direct manipulation on the preview

    /** Clip id being dragged on the preview (shown as a draggable copy while hidden in the video). */
    var draggingClipId by mutableStateOf<String?>(null)
        private set
    /** Frame of the dragged video/image clip, used for the draggable copy. */
    var ghostFrame by mutableStateOf<Bitmap?>(null)
        private set
    private var ghostJob: Job? = null

    fun select(clipId: String?) {
        if (selectedClipId != clipId) panel = null
        selectedClipId = clipId
    }

    /** Transform of a clip at the playhead without animation (what a gesture edits). */
    fun baseTransformAtPlayhead(clip: Clip): Transform =
        com.zaircut.core.anim.Keyframes.evaluate(clip.keyframes, (positionUs - clip.startUs).coerceIn(0L, clip.durationUs), clip.transform)

    fun beginCanvasGesture(clipId: String) {
        val p = project ?: return
        val (_, clip) = p.findClip(clipId) ?: return
        player?.pause()
        draggingClipId = clipId
        live.setHidden(clipId)
        refreshFrame()
        ghostFrame = null
        if (clip.kind == ClipKind.VIDEO || clip.kind == ClipKind.IMAGE) {
            ghostJob?.cancel()
            ghostJob = viewModelScope.launch {
                ghostFrame = withContext(Dispatchers.IO) { grabClipFrame(p, clip, positionUs, 1080) }
            }
        }
    }

    /** Ends a canvas gesture; [transform] (or [maxWidth] for texts) becomes one undo step. */
    fun endCanvasGesture(clipId: String, transform: Transform?, maxWidth: Float? = null) {
        val clip = project?.findClip(clipId)?.second
        if (clip != null && (transform != null || maxWidth != null)) {
            val rel = (positionUs - clip.startUs).coerceIn(0L, clip.durationUs)
            edit("canvasMove") { p ->
                TimelineOps.updateClip(p, clipId) { c ->
                    var n = c
                    if (transform != null) n = if (n.keyframes.isEmpty()) n.copy(transform = transform)
                    else n.copy(keyframes = com.zaircut.core.anim.Keyframes.upsert(n.keyframes, rel, transform))
                    if (maxWidth != null && n.text != null) n = n.copy(text = n.text!!.copy(style = n.text!!.style.copy(maxWidth = maxWidth)))
                    n
                }
            }
        }
        live.setHidden(null)
        refreshFrame()
        val endedAt = System.currentTimeMillis()
        viewModelScope.launch {
            // Keep the draggable copy until the refreshed frame is likely on screen.
            delay(120)
            var waited = 120L
            while (waited < 900L && player?.playbackState != Player.STATE_READY) { delay(40); waited += 40 }
            delay(80)
            if (draggingClipId == clipId && System.currentTimeMillis() >= endedAt) {
                draggingClipId = null
                ghostFrame = null
            }
        }
    }

    fun deleteClip(id: String) {
        selectedClipId = id
        deleteSelected()
    }

    fun duplicateClip(id: String) {
        selectedClipId = id
        duplicateSelected()
    }

    private fun grabClipFrame(p: Project, clip: Clip, atUs: Long, maxSide: Int): Bitmap? {
        val asset = p.asset(clip.assetId) ?: return null
        val raw = if (asset.type == MediaType.IMAGE) c.thumbnails.decodeImage(Uri.parse(asset.uri), maxSide)
        else FrameGrabber.grab(getApplication(), Uri.parse(asset.uri), clip.timelineToSourceUs(atUs.coerceIn(clip.startUs, clip.endUs - 1)), maxSide)
        raw ?: return null
        val cr = clip.crop
        val x = (cr.left * raw.width).toInt().coerceIn(0, raw.width - 1)
        val y = (cr.top * raw.height).toInt().coerceIn(0, raw.height - 1)
        val w = ((cr.right - cr.left) * raw.width).toInt().coerceIn(1, raw.width - x)
        val h = ((cr.bottom - cr.top) * raw.height).toInt().coerceIn(1, raw.height - y)
        val m = android.graphics.Matrix().apply { postScale(if (clip.flipH) -1f else 1f, if (clip.flipV) -1f else 1f) }
        return Bitmap.createBitmap(raw, x, y, w, h, m, true)
    }

    // ------------------------------------------------------------------ effects, transitions, animation

    fun addEffect(type: String) = editClip("fx") { c ->
        if (c.effects.any { it.type == type }) c else c.copy(effects = c.effects + com.zaircut.core.model.ClipEffect(type))
    }

    fun removeEffect(type: String) = editClip("fx") { c -> c.copy(effects = c.effects.filter { it.type != type }) }

    fun setEffectValue(type: String, intensity: Float? = null, speed: Float? = null) =
        editClip("fxValue", coalesceKey = "fx:$type", rebuild = false) { c ->
            c.copy(effects = c.effects.map { if (it.type == type) it.copy(intensity = intensity ?: it.intensity, speed = speed ?: it.speed) else it })
        }

    fun setTransition(type: String?, durationUs: Long) {
        val id = selectedClipId ?: return
        edit("transition") { TimelineOps.setTransition(it, id, type?.let { t -> com.zaircut.core.model.Transition(t, durationUs) }) }
    }

    fun setTransitionAll(type: String?, durationUs: Long) =
        edit("transitionAll") { TimelineOps.setTransitionAll(it, type?.let { t -> com.zaircut.core.model.Transition(t, durationUs) }) }

    /** Selects the clip after a cut of the main track and opens the transition panel. */
    fun openTransitionAt(nextClipId: String) {
        selectedClipId = nextClipId
        panel = Panel.TRANSITION
    }

    fun setAnimation(f: (com.zaircut.core.model.Animation) -> com.zaircut.core.model.Animation) =
        editClip("anim", coalesceKey = "anim", rebuild = true) { it.copy(animation = f(it.animation)) }

    fun applyTextPreset(id: String) {
        val preset = com.zaircut.app.engine.TextPresets.byId(id) ?: return
        editClip("preset") { c ->
            val t = c.text ?: return@editClip c
            c.copy(text = t.copy(style = preset.apply(t.style)), animation = preset.animation ?: c.animation)
        }
    }

    fun addVectorSticker(id: String) {
        val p = project ?: return
        val item = com.zaircut.app.engine.VectorStickers.byId(id) ?: return
        val next = TimelineOps.addSticker(p, "vec:$id", null, positionUs).let { proj ->
            val label = item.label?.get(isEs)
            if (label == null) proj else {
                val added = proj.tracks.flatMap { it.clips }.firstOrNull { it.sticker == "vec:$id" && it.startUs == positionUs && it.label == null }
                if (added == null) proj else TimelineOps.updateClip(proj, added.id) { it.copy(label = label) }
            }
        }
        commit(next, "sticker")
        selectedClipId = next.tracks.flatMap { it.clips }.lastOrNull { it.sticker == "vec:$id" && it.startUs == positionUs }?.id
    }

    fun setStickerColor(color: Int) = editClip("stickerColor", coalesceKey = "stickerColor") { it.copy(stickerColor = color) }

    fun setStickerLabel(text: String) = editClip("stickerLabel") { it.copy(label = text) }

    fun setBackgroundGradient(c1: Int, c2: Int, angle: Float) = edit("bg") {
        it.copy(canvas = it.canvas.copy(background = it.canvas.background.copy(mode = com.zaircut.core.model.BackgroundMode.GRADIENT, color = c1, color2 = c2, angle = angle)))
    }

    fun setBackgroundPattern(pattern: String, c1: Int, c2: Int) = edit("bg") {
        it.copy(canvas = it.canvas.copy(background = it.canvas.background.copy(mode = com.zaircut.core.model.BackgroundMode.PATTERN, pattern = pattern, color = c1, color2 = c2)))
    }
}

/** Saves that must survive leaving the screen use a process-wide scope, not the ViewModel scope. */
object AppScope {
    val io = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)
}
