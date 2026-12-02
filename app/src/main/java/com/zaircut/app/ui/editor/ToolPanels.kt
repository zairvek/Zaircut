package com.zaircut.app.ui.editor

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zaircut.app.R
import com.zaircut.app.ui.ChipRow
import com.zaircut.app.ui.ColorSwatches
import com.zaircut.app.ui.PALETTE
import com.zaircut.app.ui.SectionTitle
import com.zaircut.app.ui.SliderRow
import com.zaircut.app.ui.ToggleRow
import com.zaircut.app.ui.ToolButton
import com.zaircut.app.ui.ToolRow
import com.zaircut.app.engine.CompositionFactory
import com.zaircut.core.color.Filters
import com.zaircut.core.model.BackgroundMode
import com.zaircut.core.model.Canvas as ProjectCanvas
import com.zaircut.core.model.Clip
import com.zaircut.core.model.ColorAdjust
import com.zaircut.core.model.DynamicCaptionMode
import com.zaircut.core.model.Easing
import com.zaircut.core.model.LoopAnimType
import com.zaircut.core.model.MarkerKind
import com.zaircut.core.model.MaskShape
import com.zaircut.core.model.MosaicMode
import com.zaircut.core.model.ProgressPosition
import com.zaircut.core.model.ProgressStyle
import com.zaircut.core.model.TextAlign
import com.zaircut.core.model.TextAnimType
import com.zaircut.core.model.TextStyle
import com.zaircut.core.model.TrackKind
import com.zaircut.core.speed.SpeedCurve

/** Contextual panels. They sit under the timeline so the preview stays visible while adjusting. */
@Composable
fun ToolPanel(panel: Panel, vm: EditorViewModel, actions: EditorActions) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 12.dp)) {
        when (panel) {
            Panel.MEDIA -> MediaPanel(vm, actions)
            Panel.AUDIO -> AudioPanel(vm, actions)
            Panel.TEXT -> TextEditPanel(vm)
            Panel.TEXT_STYLE -> TextStylePanel(vm)
            Panel.TEXT_ANIM -> AnimationPanel(vm)
            Panel.CAPTIONS -> CaptionsPanel(vm)
            Panel.STICKERS -> StickersPanel(vm)
            Panel.CANVAS -> CanvasPanel(vm)
            Panel.BACKGROUND -> BackgroundPanel(vm)
            Panel.SPEED -> SpeedPanel(vm)
            Panel.VOLUME -> VolumePanel(vm)
            Panel.COLOR -> ColorPanel(vm)
            Panel.TRANSFORM -> TransformPanel(vm)
            Panel.CROP -> CropPanel(vm)
            Panel.MASK -> MaskPanel(vm)
            Panel.CHROMA -> ChromaPanel(vm)
            Panel.MOSAIC -> MosaicPanel(vm)
            Panel.DURATION -> DurationPanel(vm)
            Panel.BEATS -> BeatsPanel(vm)
            Panel.PROGRESS -> ProgressPanel(vm)
            Panel.MARKERS -> MarkersPanel(vm)
            Panel.VOICE -> VoicePanel(vm)
            Panel.TTS -> TtsPanel(vm)
            Panel.RECORD -> RecordPanel(vm, actions)
        }
    }
}

private fun pct(v: Float) = String.format("%.0f%%", v * 100)
private fun secs(us: Long) = String.format("%.1f s", us / 1e6)

@Composable
private fun MediaPanel(vm: EditorViewModel, a: EditorActions) {
    ToolRow {
        ToolButton(Icons.Filled.PhotoLibrary, stringResource(R.string.from_gallery)) { a.addMedia(TrackKind.MAIN) }
        ToolButton(Icons.Filled.Folder, stringResource(R.string.from_files)) { a.addFiles(TrackKind.MAIN, "*/*") }
        ToolButton(Icons.Filled.Videocam, stringResource(R.string.record_video)) { a.recordVideo(TrackKind.MAIN) }
        ToolButton(Icons.Filled.PhotoCamera, stringResource(R.string.take_photo)) { a.takePhoto(TrackKind.MAIN) }
        ToolButton(Icons.Filled.PictureInPicture, stringResource(R.string.tool_overlay)) { a.addMedia(TrackKind.OVERLAY) }
    }
    Text(stringResource(R.string.media_hint), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp))
}

@Composable
private fun AudioPanel(vm: EditorViewModel, a: EditorActions) {
    ToolRow {
        ToolButton(Icons.Filled.LibraryMusic, stringResource(R.string.import_music)) { a.addFiles(TrackKind.AUDIO, "audio/*") }
        ToolButton(Icons.Filled.Mic, stringResource(R.string.tool_record)) { vm.panel = Panel.RECORD }
        ToolButton(Icons.Filled.RecordVoiceOver, stringResource(R.string.tool_tts)) { vm.panel = Panel.TTS }
        ToolButton(Icons.Filled.VideoLibrary, stringResource(R.string.audio_from_video)) { a.addFiles(TrackKind.AUDIO, "video/*") }
        ToolButton(Icons.Filled.GraphicEq, stringResource(R.string.tool_beats)) { vm.panel = Panel.BEATS }
    }
    val p = vm.project ?: return
    ToggleRow(stringResource(R.string.auto_ducking), p.ducking.enabled) { vm.enableDucking(it) }
    if (p.ducking.enabled) {
        SliderRow(stringResource(R.string.duck_level), p.ducking.duckGain, 0f..1f, ::pct, onDone = vm::endGesture) { v ->
            vm.edit("duck", "duck", rebuild = false) { it.copy(ducking = it.ducking.copy(duckGain = v)) }
        }
    }
    Text(stringResource(R.string.library_note), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp))
}

@Composable
private fun RecordPanel(vm: EditorViewModel, a: EditorActions) {
    val recording = vm.recordingStartUs >= 0
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(recording) {
        while (recording) {
            kotlinx.coroutines.delay(100)
            tick++
        }
    }
    Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (recording) {
            val level = if (tick >= 0) (vm.recorder.amplitude() / 32767f).coerceIn(0f, 1f) else 0f
            Text(secs(vm.recorder.elapsedMs * 1000), style = MaterialTheme.typography.headlineSmall)
            Box(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                Box(Modifier.fillMaxWidth(level).height(10.dp).background(MaterialTheme.colorScheme.primary))
            }
            Spacer(Modifier.height(12.dp))
            Button(onClick = { vm.stopRecording() }) { Text(stringResource(R.string.stop_recording)) }
        } else {
            Text(stringResource(R.string.record_hint), style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(12.dp))
            Button(onClick = a.startRecording) { Text(stringResource(R.string.start_recording)) }
        }
    }
}

@Composable
private fun TtsPanel(vm: EditorViewModel) {
    val tts = remember { vm.ensureTts() }
    var text by remember { mutableStateOf("") }
    var rate by remember { mutableFloatStateOf(1f) }
    var pitch by remember { mutableFloatStateOf(1f) }
    var voiceIdx by remember { mutableStateOf(0) }
    var expanded by remember { mutableStateOf(false) }
    val voices = vm.ttsVoices
    OutlinedTextField(text, { text = it }, label = { Text(stringResource(R.string.tts_text)) }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
    Box(Modifier.padding(16.dp)) {
        OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
            Text(voices.getOrNull(voiceIdx)?.let { it.locale.displayName + " · " + it.name.takeLast(24) } ?: stringResource(R.string.tts_default_voice))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            voices.forEachIndexed { i, v ->
                DropdownMenuItem(text = { Text(v.locale.displayName + " · " + v.name.takeLast(24)) }, onClick = { voiceIdx = i; expanded = false })
            }
        }
    }
    SliderRow(stringResource(R.string.tts_rate), rate, 0.5f..2f, { String.format("%.2fx", it) }) { rate = it }
    SliderRow(stringResource(R.string.tts_pitch), pitch, 0.5f..2f, { String.format("%.2f", it) }) { pitch = it }
    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(onClick = { tts.preview(text, voices.getOrNull(voiceIdx), rate, pitch) }, enabled = text.isNotBlank()) { Text(stringResource(R.string.listen)) }
        Button(onClick = { vm.insertTts(text, voices.getOrNull(voiceIdx), rate, pitch) }, enabled = text.isNotBlank()) { Text(stringResource(R.string.insert)) }
    }
    Text(stringResource(R.string.tts_local_note), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp))
}

@Composable
private fun TextEditPanel(vm: EditorViewModel) {
    val c = vm.selectedClip ?: return
    val t = c.text ?: return
    OutlinedTextField(
        value = t.text,
        onValueChange = { v -> vm.editClip("text", "text") { cl -> cl.copy(text = cl.text?.let { tx -> tx.copy(text = v, words = if (tx.words.isEmpty()) emptyList() else com.zaircut.core.timeline.TimelineOps.distributeWords(v, cl.durationUs)) }) } },
        label = { Text(stringResource(R.string.text)) }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
    )
    OutlinedTextField(
        value = t.secondaryText ?: "",
        onValueChange = { v -> vm.editClip("text2", "text2") { it.copy(text = it.text?.copy(secondaryText = v.ifBlank { null })) } },
        label = { Text(stringResource(R.string.second_line)) }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    )
    SectionTitle(stringResource(R.string.dynamic_words))
    ChipRow(DynamicCaptionMode.entries, t.dynamicMode, { dynamicLabel(vm, it) }) { m ->
        vm.editClip("dyn") { cl -> cl.copy(text = cl.text?.let { tx -> tx.copy(dynamicMode = m, words = tx.words.ifEmpty { com.zaircut.core.timeline.TimelineOps.distributeWords(tx.text, cl.durationUs) }) }) }
    }
    SectionTitle(stringResource(R.string.highlight_color))
    ColorSwatches(PALETTE, t.highlightColor) { col -> vm.editClip("hl") { it.copy(text = it.text?.copy(highlightColor = col)) } }
    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = vm::autoHighlight) { Text(stringResource(R.string.tool_highlight)) }
        OutlinedButton(onClick = vm::suggestEmojis) { Text(stringResource(R.string.tool_emoji)) }
        if (t.isSubtitle) OutlinedButton(onClick = vm::applyCaptionStyleToAll) { Text(stringResource(R.string.style_all_captions)) }
    }
}

private fun dynamicLabel(vm: EditorViewModel, m: DynamicCaptionMode) = vm.str(
    when (m) {
        DynamicCaptionMode.NONE -> R.string.dyn_none
        DynamicCaptionMode.KARAOKE -> R.string.dyn_karaoke
        DynamicCaptionMode.WORD_POP -> R.string.dyn_pop
        DynamicCaptionMode.ONE_WORD -> R.string.dyn_one
    },
)

@Composable
private fun TextStylePanel(vm: EditorViewModel) {
    val c = vm.selectedClip ?: return
    val s = c.text?.style ?: return
    val fontPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::importFont) }
    fun upd(key: String, rebuild: Boolean = false, f: (TextStyle) -> TextStyle) =
        vm.editClip("style", key, rebuild) { it.copy(text = it.text?.let { t -> t.copy(style = f(t.style)) }) }
    SectionTitle(stringResource(R.string.font))
    ChipRow(listOf("sans-serif", "sans-serif-condensed", "serif", "monospace", "cursive", "sans-serif-black"), s.fontFamily, { it.substringAfter("sans-serif-").replaceFirstChar { ch -> ch.uppercase() } }) { f ->
        upd("font", true) { it.copy(fontFamily = f, fontAssetId = null) }
    }
    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { fontPicker.launch(arrayOf("font/*", "application/x-font-ttf", "application/octet-stream")) }) { Text(stringResource(R.string.import_font)) }
        OutlinedButton(onClick = { upd("bold", true) { it.copy(bold = !it.bold) } }) { Text("B") }
        OutlinedButton(onClick = { upd("italic", true) { it.copy(italic = !it.italic) } }) { Text("I") }
    }
    SliderRow(stringResource(R.string.size), s.size, 0.015f..0.2f, { String.format("%.0f", it * 1000) }, vm::endGesture) { v -> upd("size") { it.copy(size = v) } }
    SectionTitle(stringResource(R.string.color))
    ColorSwatches(PALETTE, s.color) { col -> upd("color", true) { it.copy(color = col) } }
    SectionTitle(stringResource(R.string.stroke))
    ColorSwatches(PALETTE, s.strokeColor) { col -> upd("strokeColor", true) { it.copy(strokeColor = col) } }
    SliderRow(stringResource(R.string.stroke_width), s.strokeWidth, 0f..6f, { String.format("%.1f", it) }, vm::endGesture) { v -> upd("stroke") { it.copy(strokeWidth = v) } }
    SectionTitle(stringResource(R.string.background))
    ColorSwatches(listOf(0x00000000) + PALETTE.map { (it and 0x00FFFFFF) or 0xB3000000.toInt() }, s.backgroundColor) { col -> upd("bg", true) { it.copy(backgroundColor = col) } }
    SliderRow(stringResource(R.string.shadow), s.shadowRadius, 0f..20f, { String.format("%.0f", it) }, vm::endGesture) { v -> upd("shadow") { it.copy(shadowRadius = v) } }
    SliderRow(stringResource(R.string.letter_spacing), s.letterSpacing, -0.1f..0.5f, { String.format("%.2f", it) }, vm::endGesture) { v -> upd("ls") { it.copy(letterSpacing = v) } }
    SliderRow(stringResource(R.string.line_spacing), s.lineSpacing, 0.7f..2f, { String.format("%.2f", it) }, vm::endGesture) { v -> upd("lh") { it.copy(lineSpacing = v) } }
    SliderRow(stringResource(R.string.max_width), s.maxWidth, 0.2f..1f, ::pct, vm::endGesture) { v -> upd("mw") { it.copy(maxWidth = v) } }
    ChipRow(TextAlign.entries, s.align, { it.name.lowercase() }) { al -> upd("align", true) { it.copy(align = al) } }
}

@Composable
private fun AnimationPanel(vm: EditorViewModel) {
    val c = vm.selectedClip ?: return
    val a = c.animation
    SectionTitle(stringResource(R.string.anim_in))
    ChipRow(TextAnimType.entries, a.inType, { animLabel(vm, it) }) { t -> vm.editClip("animIn") { it.copy(animation = it.animation.copy(inType = t)) } }
    SliderRow(stringResource(R.string.duration), a.inDurationUs / 1e6f, 0.1f..3f, { String.format("%.1f s", it) }, vm::endGesture) { v ->
        vm.editClip("animInD", "animInD", false) { it.copy(animation = it.animation.copy(inDurationUs = (v * 1e6).toLong())) }
    }
    SectionTitle(stringResource(R.string.anim_out))
    ChipRow(TextAnimType.entries, a.outType, { animLabel(vm, it) }) { t -> vm.editClip("animOut") { it.copy(animation = it.animation.copy(outType = t)) } }
    SliderRow(stringResource(R.string.duration), a.outDurationUs / 1e6f, 0.1f..3f, { String.format("%.1f s", it) }, vm::endGesture) { v ->
        vm.editClip("animOutD", "animOutD", false) { it.copy(animation = it.animation.copy(outDurationUs = (v * 1e6).toLong())) }
    }
    SectionTitle(stringResource(R.string.anim_loop))
    ChipRow(LoopAnimType.entries, a.loop, { it.name.lowercase() }) { t -> vm.editClip("loop") { it.copy(animation = it.animation.copy(loop = t)) } }
}

private fun animLabel(vm: EditorViewModel, t: TextAnimType) = vm.str(
    when (t) {
        TextAnimType.NONE -> R.string.anim_none
        TextAnimType.FADE -> R.string.anim_fade
        TextAnimType.SLIDE_UP -> R.string.anim_slide_up
        TextAnimType.SLIDE_DOWN -> R.string.anim_slide_down
        TextAnimType.SLIDE_LEFT -> R.string.anim_slide_left
        TextAnimType.SLIDE_RIGHT -> R.string.anim_slide_right
        TextAnimType.ZOOM -> R.string.anim_zoom
        TextAnimType.TYPEWRITER -> R.string.anim_typewriter
    },
)

@Composable
private fun CaptionsPanel(vm: EditorViewModel) {
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::importSubtitles) }
    val exportSrt = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-subrip")) { it?.let { u -> vm.exportSubtitles(u, false) } }
    val exportVtt = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/vtt")) { it?.let { u -> vm.exportSubtitles(u, true) } }
    var confirmStt by remember { mutableStateOf(false) }
    var lang by remember { mutableStateOf("es") }
    ToolRow {
        ToolButton(Icons.Filled.Add, stringResource(R.string.add_caption)) { vm.addCaptionAtPlayhead() }
        ToolButton(Icons.Filled.FileOpen, stringResource(R.string.import_srt)) { importer.launch(arrayOf("*/*")) }
        ToolButton(Icons.Filled.Download, "SRT") { exportSrt.launch("subtitulos.srt") }
        ToolButton(Icons.Filled.Download, "VTT") { exportVtt.launch("subtitulos.vtt") }
        ToolButton(Icons.Filled.AutoAwesome, stringResource(R.string.auto_captions)) { confirmStt = true }
    }
    SectionTitle(stringResource(R.string.language))
    ChipRow(listOf("es", "en", ""), lang, { if (it.isEmpty()) "auto" else it }) { lang = it }
    Text(stringResource(R.string.captions_note), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp))
    if (confirmStt) {
        AlertDialog(
            onDismissRequest = { confirmStt = false },
            title = { Text(stringResource(R.string.upload_confirm_title)) },
            text = { Text(stringResource(R.string.upload_confirm_body)) },
            confirmButton = { TextButton(onClick = { confirmStt = false; vm.transcribe(lang.ifEmpty { null }) }) { Text(stringResource(R.string.upload_accept)) } },
            dismissButton = { TextButton(onClick = { confirmStt = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StickersPanel(vm: EditorViewModel) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(vm::addImageSticker) }
    ToolRow {
        ToolButton(Icons.Filled.AddPhotoAlternate, stringResource(R.string.image_sticker)) { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    }
    val emojis = listOf("🔥", "❤️", "😂", "😍", "🤩", "👏", "👀", "💯", "✨", "⭐", "🎉", "🎵", "⚡", "💥", "👉", "👈", "⬆️", "⬇️", "✅", "❌",
        "🎮", "🏆", "✈️", "🏖️", "🍔", "☕", "📸", "🎬", "💡", "⏰", "💰", "🛒", "📍", "🐶", "🐱", "🌙", "☀️", "🌈", "😎", "🤔")
    FlowRow(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        emojis.forEach { e -> Text(e, fontSize = 30.sp, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { vm.addSticker(e) }.padding(6.dp)) }
    }
    Text(stringResource(R.string.emoji_license), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp))
}

@Composable
private fun CanvasPanel(vm: EditorViewModel) {
    val p = vm.project ?: return
    SectionTitle(stringResource(R.string.aspect_ratio))
    ChipRow(ProjectCanvas.PRESETS, p.canvas.aspectW to p.canvas.aspectH, { "${it.first}:${it.second}" }) { (w, h) -> vm.setCanvas(w, h) }
    SectionTitle(stringResource(R.string.frame_rate))
    ChipRow(listOf(24, 25, 30, 50, 60), p.canvas.fps, { "$it fps" }) { f -> vm.edit("fps") { it.copy(canvas = it.canvas.copy(fps = f)) } }
    SectionTitle(stringResource(R.string.preview_quality))
    ChipRow(listOf(480, 720, 1080), vm.previewShortSide, { "${it}p" }) { vm.setPreviewQuality(it) }
    ToggleRow(stringResource(R.string.ripple_sync), p.rippleSync) { v -> vm.edit("ripple", rebuild = false) { it.copy(rippleSync = v) } }
}

@Composable
private fun BackgroundPanel(vm: EditorViewModel) {
    val p = vm.project ?: return
    val bg = p.canvas.background
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(vm::setBackgroundImage) }
    ChipRow(BackgroundMode.entries, bg.mode, { bgLabel(vm, it) }) { m ->
        if (m == BackgroundMode.IMAGE && bg.imageAssetId == null) picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        else vm.edit("bgMode") { it.copy(canvas = it.canvas.copy(background = it.canvas.background.copy(mode = m))) }
    }
    when (bg.mode) {
        BackgroundMode.COLOR -> ColorSwatches(PALETTE, bg.color) { col -> vm.edit("bgColor") { it.copy(canvas = it.canvas.copy(background = it.canvas.background.copy(color = col))) } }
        BackgroundMode.IMAGE -> OutlinedButton(onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, modifier = Modifier.padding(16.dp)) { Text(stringResource(R.string.choose_image)) }
        BackgroundMode.BLUR -> SliderRow(stringResource(R.string.blur), bg.blurSigma, 4f..80f, onDone = vm::endGesture) { v ->
            vm.edit("blur", "blur", rebuild = false) { it.copy(canvas = it.canvas.copy(background = it.canvas.background.copy(blurSigma = v))) }
        }
    }
}

private fun bgLabel(vm: EditorViewModel, m: BackgroundMode) = vm.str(
    when (m) {
        BackgroundMode.COLOR -> R.string.bg_color
        BackgroundMode.IMAGE -> R.string.bg_image
        BackgroundMode.BLUR -> R.string.bg_blur
    },
)

@Composable
private fun SpeedPanel(vm: EditorViewModel) {
    val c = vm.selectedClip ?: return
    var curveMode by remember(c.id) { mutableStateOf(c.speedCurve.isNotEmpty()) }
    ChipRow(listOf(false, true), curveMode, { if (it) vm.str(R.string.speed_curve) else vm.str(R.string.speed_uniform) }) { curveMode = it }
    if (!curveMode) {
        SliderRow(stringResource(R.string.speed), c.speed, 0.1f..10f, { String.format("%.2fx", it) }, vm::endGesture) { vm.setSpeed(it, coalesce = true) }
        ChipRow(listOf(0.25f, 0.5f, 1f, 2f, 4f), c.speed, { "${it}x" }) { vm.setSpeed(it, coalesce = false) }
    } else {
        ChipRow(SpeedCurve.PRESETS.keys.toList(), c.speedCurveName, { curveLabel(vm, it) }) { name -> vm.setSpeedCurve(name, SpeedCurve.PRESETS.getValue(name)) }
        CurveEditor(c, vm)
        TextButton(onClick = { vm.setSpeedCurve(null, emptyList()) }, modifier = Modifier.padding(horizontal = 8.dp)) { Text(stringResource(R.string.remove_curve)) }
    }
    ToggleRow(stringResource(R.string.keep_pitch), c.keepPitch) { v -> vm.editClip("pitch") { it.copy(keepPitch = v) } }
    Text(stringResource(R.string.duration_now, secs(c.durationUs)), modifier = Modifier.padding(horizontal = 16.dp))
}

private fun curveLabel(vm: EditorViewModel, key: String): String = when (key) {
    "montage" -> vm.str(R.string.curve_montage)
    "hero" -> vm.str(R.string.curve_hero)
    "bullet" -> vm.str(R.string.curve_bullet)
    "jump_cut" -> vm.str(R.string.curve_jump)
    "flash_in" -> vm.str(R.string.curve_flash_in)
    "flash_out" -> vm.str(R.string.curve_flash_out)
    "ramp_up" -> vm.str(R.string.curve_ramp_up)
    else -> vm.str(R.string.curve_ramp_down)
}

/** Editable speed curve: drag points vertically (speed, log scale) and horizontally (time); double tap adds. */
@Composable
private fun CurveEditor(c: Clip, vm: EditorViewModel) {
    val points = if (c.speedCurve.size >= 2) c.speedCurve else listOf(SpeedCurve.Point(0f, 1f), SpeedCurve.Point(1f, 1f))
    val line = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f)
    fun yOf(speed: Float, h: Float) = h / 2f - (kotlin.math.log2(speed) / 4f) * (h / 2f) // 1/16x .. 16x
    fun speedOf(y: Float, h: Float) = Math.pow(2.0, ((h / 2f - y) / (h / 2f) * 4f).toDouble()).toFloat().coerceIn(0.1f, 10f)
    var dragIdx by remember { mutableStateOf(-1) }
    var local by remember(c.speedCurve) { mutableStateOf(points) }
    Canvas(
        Modifier.fillMaxWidth().height(140.dp).padding(horizontal = 16.dp).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
            .pointerInput(c.id) {
                detectDragGestures(
                    onDragStart = { pos ->
                        dragIdx = local.indices.minByOrNull { i -> kotlin.math.abs(local[i].t * size.width - pos.x) } ?: -1
                    },
                    onDragEnd = { vm.setSpeedCurve("custom", local); dragIdx = -1 },
                ) { change, _ ->
                    val i = dragIdx
                    if (i < 0) return@detectDragGestures
                    val pos = change.position
                    val t = if (i == 0) 0f else if (i == local.lastIndex) 1f else (pos.x / size.width).coerceIn(local[i - 1].t + 0.02f, local[i + 1].t - 0.02f)
                    local = local.toMutableList().also { it[i] = SpeedCurve.Point(t, speedOf(pos.y, size.height.toFloat())) }
                }
            }
            .pointerInput(c.id, "tap") {
                detectTapGestures(onDoubleTap = { pos ->
                    val t = (pos.x / size.width).coerceIn(0.02f, 0.98f)
                    local = (local + SpeedCurve.Point(t, speedOf(pos.y, size.height.toFloat()))).sortedBy { it.t }
                    vm.setSpeedCurve("custom", local)
                })
            },
    ) {
        drawLine(grid, Offset(0f, size.height / 2), Offset(size.width, size.height / 2))
        val path = Path()
        local.forEachIndexed { i, pt ->
            val x = pt.t * size.width
            val y = yOf(pt.speed, size.height)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, line, style = Stroke(width = 4f))
        local.forEach { pt -> drawCircle(line, 10f, Offset(pt.t * size.width, yOf(pt.speed, size.height))) }
    }
}

@Composable
private fun VolumePanel(vm: EditorViewModel) {
    val c = vm.selectedClip ?: return
    SliderRow(stringResource(R.string.volume), c.volume, 0f..3f, ::pct, vm::endGesture) { v -> vm.editClip("vol", "vol", false) { it.copy(volume = v) } }
    ToggleRow(stringResource(R.string.mute), c.muted) { v -> vm.editClip("mute") { it.copy(muted = v) } }
    SliderRow(stringResource(R.string.fade_in), c.fadeInUs / 1e6f, 0f..5f, { String.format("%.1f s", it) }, vm::endGesture) { v ->
        vm.editClip("fadeIn", "fadeIn", false) { it.copy(fadeInUs = (v * 1e6).toLong().coerceAtMost(it.durationUs / 2)) }
    }
    SliderRow(stringResource(R.string.fade_out), c.fadeOutUs / 1e6f, 0f..5f, { String.format("%.1f s", it) }, vm::endGesture) { v ->
        vm.editClip("fadeOut", "fadeOut", false) { it.copy(fadeOutUs = (v * 1e6).toLong().coerceAtMost(it.durationUs / 2)) }
    }
    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = vm::normalizeSelected) { Text(stringResource(R.string.normalize)) }
        if (c.kind == com.zaircut.core.model.ClipKind.VIDEO) OutlinedButton(onClick = vm::extractAudio) { Text(stringResource(R.string.tool_extract_audio)) }
    }
}

@Composable
private fun VoicePanel(vm: EditorViewModel) {
    val c = vm.selectedClip ?: return
    val presets = listOf<String?>(null) + CompositionFactory.VOICE_PRESETS.keys
    ChipRow(presets, c.voicePreset, { voiceLabel(vm, it) }) { v -> vm.editClip("voice") { it.copy(voicePreset = v) } }
    Text(stringResource(R.string.voice_note), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp))
}

private fun voiceLabel(vm: EditorViewModel, key: String?) = when (key) {
    null -> vm.str(R.string.voice_original)
    "deep" -> vm.str(R.string.voice_deep)
    "monster" -> vm.str(R.string.voice_monster)
    "high" -> vm.str(R.string.voice_high)
    else -> vm.str(R.string.voice_chipmunk)
}

@Composable
private fun ColorPanel(vm: EditorViewModel) {
    val c = vm.selectedClip ?: return
    val a = c.color
    val lutPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::importLut) }
    val palettePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let { u -> vm.paletteFromImage(u, 0.8f) } }
    var autoIntensity by remember { mutableFloatStateOf(0.7f) }
    var category by remember { mutableStateOf(Filters.CATEGORIES.first()) }
    fun upd(key: String, f: (ColorAdjust) -> ColorAdjust) = vm.editClip("color", key, rebuild = false) { it.copy(color = f(it.color)) }
    ToggleRow(stringResource(R.string.enabled), a.enabled) { v -> vm.editClip("colorOn") { it.copy(color = it.color.copy(enabled = v)) } }
    SectionTitle(stringResource(R.string.filters))
    ChipRow(Filters.CATEGORIES, category, { it }) { category = it }
    ChipRow(listOf<String?>(null) + Filters.ALL.filter { it.category == category }.map { it.id }, a.filterId, { id -> id?.let { Filters.byId(it)?.let { f -> if (vm.str(R.string.lang_code) == "es") f.nameEs else f.nameEn } } ?: vm.str(R.string.none) }) { id ->
        vm.editClip("filter") { it.copy(color = it.color.copy(filterId = id)) }
    }
    if (a.filterId != null) SliderRow(stringResource(R.string.intensity), a.filterIntensity, 0f..1f, ::pct, vm::endGesture) { v -> upd("fi") { it.copy(filterIntensity = v) } }
    SectionTitle(stringResource(R.string.adjust))
    SliderRow(stringResource(R.string.exposure), a.exposure, -100f..100f, onDone = vm::endGesture) { v -> upd("exp") { it.copy(exposure = v) } }
    SliderRow(stringResource(R.string.brightness), a.brightness, -100f..100f, onDone = vm::endGesture) { v -> upd("bri") { it.copy(brightness = v) } }
    SliderRow(stringResource(R.string.contrast), a.contrast, -100f..100f, onDone = vm::endGesture) { v -> upd("con") { it.copy(contrast = v) } }
    SliderRow(stringResource(R.string.saturation), a.saturation, -100f..100f, onDone = vm::endGesture) { v -> upd("sat") { it.copy(saturation = v) } }
    SliderRow(stringResource(R.string.vibrance), a.vibrance, -100f..100f, onDone = vm::endGesture) { v -> upd("vib") { it.copy(vibrance = v) } }
    SliderRow(stringResource(R.string.temperature), a.temperature, -100f..100f, onDone = vm::endGesture) { v -> upd("tmp") { it.copy(temperature = v) } }
    SliderRow(stringResource(R.string.tint), a.tint, -100f..100f, onDone = vm::endGesture) { v -> upd("tnt") { it.copy(tint = v) } }
    SliderRow(stringResource(R.string.highlights), a.highlights, -100f..100f, onDone = vm::endGesture) { v -> upd("hl") { it.copy(highlights = v) } }
    SliderRow(stringResource(R.string.shadows), a.shadows, -100f..100f, onDone = vm::endGesture) { v -> upd("sh") { it.copy(shadows = v) } }
    SliderRow(stringResource(R.string.hue), a.hue, -100f..100f, onDone = vm::endGesture) { v -> upd("hue") { it.copy(hue = v) } }
    SectionTitle(stringResource(R.string.auto_color))
    SliderRow(stringResource(R.string.intensity), autoIntensity, 0f..1f, ::pct) { autoIntensity = it }
    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { vm.autoColor(autoIntensity) }) { Text(stringResource(R.string.auto)) }
        OutlinedButton(onClick = { palettePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { Text(stringResource(R.string.palette_from_image)) }
    }
    Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { lutPicker.launch(arrayOf("*/*")) }) { Text(stringResource(R.string.import_lut)) }
        OutlinedButton(onClick = vm::applyColorToAll) { Text(stringResource(R.string.apply_all)) }
        OutlinedButton(onClick = { vm.editClip("reset") { it.copy(color = ColorAdjust()) } }) { Text(stringResource(R.string.reset)) }
    }
    if (a.lutAssetId != null) SliderRow(stringResource(R.string.lut_intensity), a.lutIntensity, 0f..1f, ::pct, vm::endGesture) { v -> upd("lut") { it.copy(lutIntensity = v) } }
}

@Composable
private fun TransformPanel(vm: EditorViewModel) {
    val c = vm.selectedClip ?: return
    val rel = (vm.positionUs - c.startUs).coerceIn(0L, c.durationUs)
    val t = com.zaircut.core.anim.Keyframes.evaluate(c.keyframes, rel, c.transform)
    SliderRow(stringResource(R.string.pos_x), t.x, -1.5f..1.5f, { String.format("%.2f", it) }, vm::endGesture) { v -> vm.updateTransform(true) { it.copy(x = v) } }
    SliderRow(stringResource(R.string.pos_y), t.y, -1.5f..1.5f, { String.format("%.2f", it) }, vm::endGesture) { v -> vm.updateTransform(true) { it.copy(y = v) } }
    SliderRow(stringResource(R.string.scale), t.scale, 0.05f..4f, ::pct, vm::endGesture) { v -> vm.updateTransform(true) { it.copy(scale = v) } }
    SliderRow(stringResource(R.string.rotation), t.rotation, -180f..180f, { String.format("%.0f°", it) }, vm::endGesture) { v -> vm.updateTransform(true) { it.copy(rotation = v) } }
    SliderRow(stringResource(R.string.opacity), t.opacity, 0f..1f, ::pct, vm::endGesture) { v -> vm.updateTransform(true) { it.copy(opacity = v) } }
    SectionTitle(stringResource(R.string.keyframes_count, c.keyframes.size))
    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = vm::addKeyframeAtPlayhead) { Text(stringResource(R.string.add_keyframe)) }
        OutlinedButton(onClick = vm::removeKeyframeAtPlayhead) { Text(stringResource(R.string.remove_keyframe)) }
        OutlinedButton(onClick = { vm.editClip("kfClear") { it.copy(keyframes = emptyList()) } }) { Text(stringResource(R.string.clear)) }
    }
    ChipRow(Easing.entries, null, { easingLabel(vm, it) }) { vm.setKeyframeEasing(it) }
    Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { vm.editClip("flipH") { it.copy(flipH = !it.flipH) } }) { Text(stringResource(R.string.flip_h)) }
        OutlinedButton(onClick = { vm.editClip("flipV") { it.copy(flipV = !it.flipV) } }) { Text(stringResource(R.string.flip_v)) }
    }
    if (c.kind == com.zaircut.core.model.ClipKind.VIDEO || c.kind == com.zaircut.core.model.ClipKind.IMAGE) {
        SectionTitle(stringResource(R.string.open_close))
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { vm.fadeVisual(500_000L, 0L) }) { Text(stringResource(R.string.fade_in)) }
            OutlinedButton(onClick = { vm.fadeVisual(0L, 500_000L) }) { Text(stringResource(R.string.fade_out)) }
            OutlinedButton(onClick = { vm.fadeVisual(500_000L, 500_000L) }) { Text(stringResource(R.string.both)) }
        }
    }
}

private fun easingLabel(vm: EditorViewModel, e: Easing) = when (e) {
    Easing.LINEAR -> vm.str(R.string.ease_linear)
    Easing.HOLD -> vm.str(R.string.ease_hold)
    Easing.EASE_IN -> vm.str(R.string.ease_in)
    Easing.EASE_OUT -> vm.str(R.string.ease_out)
    Easing.EASE_IN_OUT -> vm.str(R.string.ease_in_out)
}

@Composable
private fun CropPanel(vm: EditorViewModel) {
    val c = vm.selectedClip ?: return
    val r = c.crop
    fun upd(key: String, f: (com.zaircut.core.model.CropRect) -> com.zaircut.core.model.CropRect) = vm.editClip("crop", key, false) { it.copy(crop = f(it.crop)) }
    SliderRow(stringResource(R.string.crop_left), r.left, 0f..0.9f, ::pct, vm::endGesture) { v -> upd("l") { it.copy(left = v.coerceAtMost(it.right - 0.05f)) } }
    SliderRow(stringResource(R.string.crop_right), r.right, 0.1f..1f, ::pct, vm::endGesture) { v -> upd("r") { it.copy(right = v.coerceAtLeast(it.left + 0.05f)) } }
    SliderRow(stringResource(R.string.crop_top), r.top, 0f..0.9f, ::pct, vm::endGesture) { v -> upd("t") { it.copy(top = v.coerceAtMost(it.bottom - 0.05f)) } }
    SliderRow(stringResource(R.string.crop_bottom), r.bottom, 0.1f..1f, ::pct, vm::endGesture) { v -> upd("b") { it.copy(bottom = v.coerceAtLeast(it.top + 0.05f)) } }
    TextButton(onClick = { vm.editClip("cropReset") { it.copy(crop = com.zaircut.core.model.CropRect()) } }, modifier = Modifier.padding(horizontal = 8.dp)) { Text(stringResource(R.string.reset)) }
}

@Composable
private fun MaskPanel(vm: EditorViewModel) {
    val c = vm.selectedClip ?: return
    val m = c.mask
    fun upd(key: String, f: (com.zaircut.core.model.Mask) -> com.zaircut.core.model.Mask) = vm.editClip("mask", key, false) { it.copy(mask = f(it.mask)) }
    ChipRow(MaskShape.entries, m.shape, { maskLabel(vm, it) }) { s -> vm.editClip("maskShape") { it.copy(mask = it.mask.copy(shape = s)) } }
    if (m.shape != MaskShape.NONE) {
        SliderRow(stringResource(R.string.center_x), m.cx, 0f..1f, ::pct, vm::endGesture) { v -> upd("cx") { it.copy(cx = v) } }
        SliderRow(stringResource(R.string.center_y), m.cy, 0f..1f, ::pct, vm::endGesture) { v -> upd("cy") { it.copy(cy = v) } }
        SliderRow(stringResource(R.string.width), m.width, 0.02f..1.5f, ::pct, vm::endGesture) { v -> upd("w") { it.copy(width = v) } }
        SliderRow(stringResource(R.string.height), m.height, 0.02f..1.5f, ::pct, vm::endGesture) { v -> upd("h") { it.copy(height = v) } }
        SliderRow(stringResource(R.string.rotation), m.rotation, -180f..180f, { String.format("%.0f°", it) }, vm::endGesture) { v -> upd("rot") { it.copy(rotation = v) } }
        SliderRow(stringResource(R.string.feather), m.feather, 0f..0.3f, ::pct, vm::endGesture) { v -> upd("f") { it.copy(feather = v) } }
        ToggleRow(stringResource(R.string.invert), m.invert) { v -> vm.editClip("maskInv") { it.copy(mask = it.mask.copy(invert = v)) } }
    }
    Text(stringResource(R.string.mask_note), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp))
}

private fun maskLabel(vm: EditorViewModel, s: MaskShape) = when (s) {
    MaskShape.NONE -> vm.str(R.string.none)
    MaskShape.LINEAR -> vm.str(R.string.mask_linear)
    MaskShape.MIRROR -> vm.str(R.string.mask_mirror)
    MaskShape.CIRCLE -> vm.str(R.string.mask_circle)
    MaskShape.RECTANGLE -> vm.str(R.string.mask_rect)
}

@Composable
private fun ChromaPanel(vm: EditorViewModel) {
    val c = vm.selectedClip ?: return
    val k = c.chroma
    ToggleRow(stringResource(R.string.enabled), k.enabled) { v -> vm.editClip("chromaOn") { it.copy(chroma = it.chroma.copy(enabled = v)) } }
    ColorSwatches(listOf(0xFF00FF00.toInt(), 0xFF00B140.toInt(), 0xFF0047BB.toInt(), 0xFF0000FF.toInt(), 0xFFFFFFFF.toInt(), 0xFF000000.toInt()), k.color) { col ->
        vm.editClip("chromaColor") { it.copy(chroma = it.chroma.copy(enabled = true, color = col)) }
    }
    OutlinedButton(onClick = vm::pickChromaFromFrame, modifier = Modifier.padding(horizontal = 16.dp)) { Text(stringResource(R.string.pick_from_frame)) }
    SliderRow(stringResource(R.string.similarity), k.similarity, 0f..1f, ::pct, vm::endGesture) { v -> vm.editClip("chroma", "sim", false) { it.copy(chroma = it.chroma.copy(similarity = v)) } }
    SliderRow(stringResource(R.string.smoothness), k.smoothness, 0f..0.5f, ::pct, vm::endGesture) { v -> vm.editClip("chroma", "smo", false) { it.copy(chroma = it.chroma.copy(smoothness = v)) } }
    Text(stringResource(R.string.mask_note), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp))
}

@Composable
private fun MosaicPanel(vm: EditorViewModel) {
    val c = vm.selectedClip ?: return
    val m = c.mosaic
    fun upd(key: String, f: (com.zaircut.core.model.Mosaic) -> com.zaircut.core.model.Mosaic) = vm.editClip("mosaic", key, false) { it.copy(mosaic = f(it.mosaic)) }
    ToggleRow(stringResource(R.string.enabled), m.enabled) { v -> vm.editClip("mosaicOn") { it.copy(mosaic = it.mosaic.copy(enabled = v)) } }
    ChipRow(MosaicMode.entries, m.mode, { if (it == MosaicMode.PIXELATE) vm.str(R.string.pixelate) else vm.str(R.string.blur) }) { md -> vm.editClip("mosaicMode") { it.copy(mosaic = it.mosaic.copy(mode = md)) } }
    SliderRow(stringResource(R.string.center_x), m.cx, 0f..1f, ::pct, vm::endGesture) { v -> upd("cx") { it.copy(cx = v) } }
    SliderRow(stringResource(R.string.center_y), m.cy, 0f..1f, ::pct, vm::endGesture) { v -> upd("cy") { it.copy(cy = v) } }
    SliderRow(stringResource(R.string.width), m.width, 0.02f..1f, ::pct, vm::endGesture) { v -> upd("w") { it.copy(width = v) } }
    SliderRow(stringResource(R.string.height), m.height, 0.02f..1f, ::pct, vm::endGesture) { v -> upd("h") { it.copy(height = v) } }
    SliderRow(stringResource(R.string.intensity), m.strength, 0f..1f, ::pct, vm::endGesture) { v -> upd("s") { it.copy(strength = v) } }
}

@Composable
private fun DurationPanel(vm: EditorViewModel) {
    val c = vm.selectedClip ?: return
    var seconds by remember(c.id) { mutableFloatStateOf(c.durationUs / 1e6f) }
    SliderRow(stringResource(R.string.duration), seconds, 0.2f..30f, { String.format("%.1f s", it) }, onDone = { vm.setDuration((seconds * 1e6).toLong(), false) }) { seconds = it }
    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { vm.setDuration((seconds * 1e6).toLong(), true) }) { Text(stringResource(R.string.apply_all_same_type)) }
    }
}

@Composable
private fun BeatsPanel(vm: EditorViewModel) {
    val p = vm.project ?: return
    var sensitivity by remember { mutableFloatStateOf(0.5f) }
    val beats = p.markers.count { it.kind == MarkerKind.BEAT }
    SliderRow(stringResource(R.string.sensitivity), sensitivity, 0f..1f, ::pct) { sensitivity = it }
    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { vm.detectBeats(sensitivity) }) { Text(stringResource(R.string.detect_beats)) }
        OutlinedButton(onClick = vm::snapCutsToBeats, enabled = beats > 0) { Text(stringResource(R.string.snap_cuts)) }
        OutlinedButton(onClick = { vm.clearMarkers(MarkerKind.BEAT) }, enabled = beats > 0) { Text(stringResource(R.string.clear)) }
    }
    Text(stringResource(R.string.beats_status, beats, vm.lastBpm.toInt()), modifier = Modifier.padding(16.dp))
    Text(stringResource(R.string.beats_note), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp))
}

@Composable
private fun ProgressPanel(vm: EditorViewModel) {
    val p = vm.project ?: return
    val b = p.progressBar
    fun upd(f: (com.zaircut.core.model.ProgressBar) -> com.zaircut.core.model.ProgressBar) = vm.edit("progress") { it.copy(progressBar = f(it.progressBar)) }
    ToggleRow(stringResource(R.string.enabled), b.enabled) { v -> upd { it.copy(enabled = v) } }
    ChipRow(ProgressStyle.entries, b.style, { it.name.lowercase() }) { s -> upd { it.copy(style = s) } }
    ChipRow(ProgressPosition.entries, b.position, { if (it == ProgressPosition.TOP) vm.str(R.string.top) else vm.str(R.string.bottom) }) { s -> upd { it.copy(position = s) } }
    SliderRow(stringResource(R.string.thickness), b.thickness, 0.003f..0.04f, { String.format("%.1f", it * 100) }, vm::endGesture) { v ->
        vm.edit("progressT", "progressT", rebuild = false) { it.copy(progressBar = it.progressBar.copy(thickness = v)) }
    }
    SectionTitle(stringResource(R.string.color))
    ColorSwatches(PALETTE, b.foreground) { col -> upd { it.copy(foreground = col) } }
    ToggleRow(stringResource(R.string.show_chapter_names), b.showLabels) { v -> upd { it.copy(showLabels = v) } }
    Text(stringResource(R.string.progress_note), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp))
}

@Composable
private fun MarkersPanel(vm: EditorViewModel) {
    val p = vm.project ?: return
    var label by remember { mutableStateOf("") }
    OutlinedTextField(label, { label = it }, label = { Text(stringResource(R.string.marker_name)) }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
    Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { vm.addMarker(label, MarkerKind.CHAPTER); label = "" }) { Text(stringResource(R.string.add_chapter)) }
        OutlinedButton(onClick = { vm.addMarker(label, MarkerKind.USER); label = "" }) { Text(stringResource(R.string.add_marker)) }
    }
    p.markers.filter { it.kind != MarkerKind.BEAT }.sortedBy { it.timeUs }.forEach { m ->
        Row(Modifier.fillMaxWidth().clickable { vm.seekTo(m.timeUs) }.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(12.dp).background(Color(m.color), RoundedCornerShape(3.dp)))
            Spacer(Modifier.width(8.dp))
            Text(com.zaircut.app.ui.formatTime(m.timeUs) + "  " + m.label.ifBlank { "—" }, modifier = Modifier.weight(1f))
            TextButton(onClick = { vm.moveMarker(m.id, vm.positionUs); vm.endGesture() }) { Text(stringResource(R.string.move_here)) }
            TextButton(onClick = { vm.deleteMarker(m.id) }) { Text(stringResource(R.string.delete)) }
        }
    }
}
