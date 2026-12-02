package com.zaircut.app.ui.editor

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zaircut.app.R
import com.zaircut.app.engine.AnimNames
import com.zaircut.app.engine.BackgroundArt
import com.zaircut.app.engine.BackgroundPresets
import com.zaircut.app.engine.EffectCatalog
import com.zaircut.app.engine.FontCatalog
import com.zaircut.app.engine.Name
import com.zaircut.app.engine.OverlayRenderer
import com.zaircut.app.engine.Placement
import com.zaircut.app.engine.TextPresets
import com.zaircut.app.engine.TransitionCatalog
import com.zaircut.app.engine.VectorStickers
import com.zaircut.app.ui.ChipRow
import com.zaircut.app.ui.ColorSwatches
import com.zaircut.app.ui.PALETTE
import com.zaircut.app.ui.SectionTitle
import com.zaircut.app.ui.SliderRow
import com.zaircut.app.ui.ToggleRow
import com.zaircut.app.ui.ToolButton
import com.zaircut.app.ui.ToolRow
import com.zaircut.core.model.Background
import com.zaircut.core.model.BackgroundMode
import com.zaircut.core.model.BgShape
import com.zaircut.core.model.Clip
import com.zaircut.core.model.ClipKind
import com.zaircut.core.model.LoopAnimType
import com.zaircut.core.model.Project
import com.zaircut.core.model.TextAlign
import com.zaircut.core.model.TextAnimType
import com.zaircut.core.model.TextContent
import com.zaircut.core.model.TextStyle

// ------------------------------------------------------------------------------- previews

private val PREVIEW_PROJECT = Project.create("", 0L)

/** Renders a text style with the export renderer, so the preview matches the video. */
private fun textPreview(r: OverlayRenderer, style: TextStyle, sample: String, w: Int = 240, h: Int = 120): Bitmap {
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    c.drawColor(0xFF2A2D35.toInt())
    val clip = Clip(kind = ClipKind.TEXT, sourceOutUs = 2_000_000L, text = TextContent(sample, style.copy(size = 0.38f, maxWidth = 0.95f)))
    r.drawElement(c, PREVIEW_PROJECT, clip, w, h, 1_000_000L, Placement(w / 2f, h / 2f, 1f, 1f, 0f, 1f), animate = false)
    return bmp
}

private fun stickerPreview(id: String, label: String?, size: Int = 120): Bitmap {
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val (bw, bh) = VectorStickers.box(id, size * 0.86f)
    c.translate(size / 2f, size / 2f)
    VectorStickers.draw(c, id, bw, bh, 0, 0.35f, label, 255)
    return bmp
}

@Composable
private fun PreviewTile(bitmap: Bitmap, label: String?, selected: Boolean, width: Int = 96, onClick: () -> Unit) {
    Column(
        Modifier.width(width.dp).clip(RoundedCornerShape(10.dp))
            .border(2.dp, if (selected) MaterialTheme.colorScheme.primary else Color.Transparent, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick).padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(bitmap.asImageBitmap(), contentDescription = label, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)))
        if (label != null) Text(label, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ------------------------------------------------------------------------------- text styles

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TextPresetsPanel(vm: EditorViewModel) {
    val c = vm.selectedClip ?: return
    val s = c.text?.style ?: return
    val es = vm.isEs
    fun upd(key: String, rebuild: Boolean = false, f: (TextStyle) -> TextStyle) =
        vm.editClip("style", key, rebuild) { it.copy(text = it.text?.let { t -> t.copy(style = f(t.style).copy(presetId = null)) }) }

    SectionTitle(stringResource(R.string.presets))
    FlowRow(Modifier.padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TextPresets.ALL.forEach { preset ->
            val bmp = remember(preset.id) { textPreview(vm.renderer, preset.apply(TextStyle()), "Abc") }
            PreviewTile(bmp, preset.name.get(es), s.presetId == preset.id) { vm.applyTextPreset(preset.id) }
        }
    }

    SectionTitle(stringResource(R.string.color))
    ColorSwatches(PALETTE, s.color) { col -> upd("color", true) { it.copy(color = col) } }
    SectionTitle(stringResource(R.string.gradient))
    ColorSwatches(listOf(0) + PALETTE, s.gradientColor) { col -> upd("gradient", true) { it.copy(gradientColor = col) } }
    SliderRow(stringResource(R.string.size), s.size, 0.015f..0.2f, { String.format("%.0f", it * 1000) }, vm::endGesture) { v -> upd("size") { it.copy(size = v) } }

    SectionTitle(stringResource(R.string.stroke))
    ColorSwatches(PALETTE, s.strokeColor) { col -> upd("strokeColor", true) { it.copy(strokeColor = col) } }
    SliderRow(stringResource(R.string.stroke_width), s.strokeWidth, 0f..6f, { String.format("%.1f", it) }, vm::endGesture) { v -> upd("stroke") { it.copy(strokeWidth = v) } }

    SectionTitle(stringResource(R.string.glow))
    ColorSwatches(listOf(0) + PALETTE, s.glowColor) { col -> upd("glowColor", true) { it.copy(glowColor = col, glowRadius = if (col != 0 && it.glowRadius == 0f) 0.3f else it.glowRadius) } }
    SliderRow(stringResource(R.string.glow_size), s.glowRadius, 0f..0.8f, { String.format("%.2f", it) }, vm::endGesture) { v -> upd("glow") { it.copy(glowRadius = v) } }

    SectionTitle(stringResource(R.string.background))
    ColorSwatches(listOf(0x00000000) + PALETTE + PALETTE.map { (it and 0x00FFFFFF) or 0xB3000000.toInt() }, s.backgroundColor) { col -> upd("bg", true) { it.copy(backgroundColor = col) } }
    ChipRow(BgShape.entries, s.bgShape, { bgShapeName(vm, it) }) { sh -> upd("bgShape", true) { it.copy(bgShape = sh) } }

    SectionTitle(stringResource(R.string.shadow))
    ColorSwatches(PALETTE, s.shadowColor or 0xFF000000.toInt()) { col -> upd("shadowColor", true) { it.copy(shadowColor = col) } }
    SliderRow(stringResource(R.string.soft_shadow), s.shadowRadius, 0f..20f, { String.format("%.0f", it) }, vm::endGesture) { v -> upd("shadow") { it.copy(shadowRadius = v) } }
    SliderRow(stringResource(R.string.hard_shadow), s.shadowOffset, 0f..0.2f, { String.format("%.2f", it) }, vm::endGesture) { v -> upd("shadowOff") { it.copy(shadowOffset = v) } }

    ToggleRow(stringResource(R.string.uppercase), s.uppercase) { v -> upd("upper", true) { it.copy(uppercase = v) } }
    ToggleRow(stringResource(R.string.underline), s.underline) { v -> upd("underline", true) { it.copy(underline = v) } }
    ToggleRow(stringResource(R.string.bold), s.bold) { v -> upd("bold", true) { it.copy(bold = v) } }
    ToggleRow(stringResource(R.string.italic), s.italic) { v -> upd("italic", true) { it.copy(italic = v) } }
    SliderRow(stringResource(R.string.letter_spacing), s.letterSpacing, -0.1f..0.5f, { String.format("%.2f", it) }, vm::endGesture) { v -> upd("ls") { it.copy(letterSpacing = v) } }
    SliderRow(stringResource(R.string.line_spacing), s.lineSpacing, 0.7f..2f, { String.format("%.2f", it) }, vm::endGesture) { v -> upd("lh") { it.copy(lineSpacing = v) } }
    SliderRow(stringResource(R.string.max_width), s.maxWidth, 0.2f..1.6f, { String.format("%.0f%%", it * 100) }, vm::endGesture) { v -> upd("mw") { it.copy(maxWidth = v) } }
    ChipRow(TextAlign.entries, s.align, { alignName(vm, it) }) { al -> upd("align", true) { it.copy(align = al) } }
}

private fun bgShapeName(vm: EditorViewModel, s: BgShape) = vm.str(
    when (s) {
        BgShape.ROUNDED -> R.string.shape_rounded
        BgShape.SQUARE -> R.string.shape_square
        BgShape.PILL -> R.string.shape_pill
        BgShape.LINES -> R.string.shape_lines
    },
)

private fun alignName(vm: EditorViewModel, a: TextAlign) = vm.str(
    when (a) {
        TextAlign.LEFT -> R.string.align_left
        TextAlign.CENTER -> R.string.align_center
        TextAlign.RIGHT -> R.string.align_right
    },
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FontsPanel(vm: EditorViewModel) {
    val c = vm.selectedClip ?: return
    val s = c.text?.style ?: return
    val fontPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::importFont) }
    OutlinedButton(onClick = { fontPicker.launch(arrayOf("font/*", "application/x-font-ttf", "application/octet-stream")) }, modifier = Modifier.padding(horizontal = 16.dp)) {
        Text(stringResource(R.string.import_font))
    }
    val cats = listOf("display", "sans", "serif", "script", "fun", "system")
    cats.forEach { cat ->
        SectionTitle(fontCategory(vm, cat))
        FlowRow(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FontCatalog.ALL.filter { it.category == cat }.forEach { f ->
                val family = remember(f.family) { FontFamily(androidx.compose.ui.text.font.Typeface(vm.renderer.familyTypeface(f.family))) }
                val sel = s.fontFamily == f.family && s.fontAssetId == null
                Text(
                    f.label, fontFamily = family, fontSize = 18.sp, maxLines = 1,
                    color = if (sel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.clip(RoundedCornerShape(10.dp))
                        .background(if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                        .clickable { vm.editClip("font") { it.copy(text = it.text?.let { t -> t.copy(style = t.style.copy(fontFamily = f.family, fontAssetId = null)) }) } }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
    }
    Text(stringResource(R.string.fonts_license), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp))
}

private fun fontCategory(vm: EditorViewModel, cat: String) = vm.str(
    when (cat) {
        "display" -> R.string.fonts_display
        "sans" -> R.string.fonts_sans
        "serif" -> R.string.fonts_serif
        "script" -> R.string.fonts_script
        "fun" -> R.string.fonts_fun
        else -> R.string.fonts_system
    },
)

// ------------------------------------------------------------------------------- animation

/** In/out/loop animation for any visual clip. Typewriter only applies to texts. */
@Composable
fun AnimationsPanel(vm: EditorViewModel) {
    val c = vm.selectedClip ?: return
    val a = c.animation
    val es = vm.isEs
    val entries = TextAnimType.entries.filter { it != TextAnimType.TYPEWRITER || c.kind == ClipKind.TEXT }
    val loops = LoopAnimType.entries.filter {
        (it != LoopAnimType.KEN_BURNS_IN && it != LoopAnimType.KEN_BURNS_OUT) || c.kind == ClipKind.IMAGE || c.kind == ClipKind.VIDEO
    }
    SectionTitle(stringResource(R.string.anim_in))
    ChipRow(entries, a.inType, { AnimNames.entry(it).get(es) }) { t -> vm.setAnimation { it.copy(inType = t) } }
    SliderRow(stringResource(R.string.duration), a.inDurationUs / 1e6f, 0.1f..3f, { String.format("%.1f s", it) }, vm::endGesture) { v ->
        vm.editClip("animInD", "animInD", false) { it.copy(animation = it.animation.copy(inDurationUs = (v * 1e6).toLong())) }
    }
    SectionTitle(stringResource(R.string.anim_out))
    ChipRow(entries, a.outType, { AnimNames.entry(it).get(es) }) { t -> vm.setAnimation { it.copy(outType = t) } }
    SliderRow(stringResource(R.string.duration), a.outDurationUs / 1e6f, 0.1f..3f, { String.format("%.1f s", it) }, vm::endGesture) { v ->
        vm.editClip("animOutD", "animOutD", false) { it.copy(animation = it.animation.copy(outDurationUs = (v * 1e6).toLong())) }
    }
    SectionTitle(stringResource(R.string.anim_loop))
    ChipRow(loops, a.loop, { AnimNames.loop(it).get(es) }) { t -> vm.setAnimation { it.copy(loop = t) } }
    Text(stringResource(R.string.anim_hint), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp))
}

// ------------------------------------------------------------------------------- effects

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EffectsPanel(vm: EditorViewModel) {
    val c = vm.selectedClip ?: return
    val es = vm.isEs
    var category by remember { mutableStateOf(EffectCatalog.CATEGORIES.first()) }
    if (c.effects.isNotEmpty()) {
        SectionTitle(stringResource(R.string.effects_applied))
        c.effects.forEach { fx ->
            val name = EffectCatalog.byId(fx.type)?.name?.get(es) ?: fx.type
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                IconButton(onClick = { vm.removeEffect(fx.type) }) { Icon(Icons.Filled.Close, stringResource(R.string.delete)) }
            }
            SliderRow(stringResource(R.string.intensity), fx.intensity, 0f..1f, { String.format("%.0f%%", it * 100) }, vm::endGesture) { v -> vm.setEffectValue(fx.type, intensity = v) }
            SliderRow(stringResource(R.string.fx_speed), fx.speed, 0.2f..3f, { String.format("%.1f×", it) }, vm::endGesture) { v -> vm.setEffectValue(fx.type, speed = v) }
        }
    }
    SectionTitle(stringResource(R.string.add_effect))
    ChipRow(EffectCatalog.CATEGORIES, category, { it.get(es) }) { category = it }
    FlowRow(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        EffectCatalog.ALL.filter { it.category == category }.forEach { e ->
            val on = c.effects.any { it.type == e.id }
            FilterChip(selected = on, onClick = { if (on) vm.removeEffect(e.id) else vm.addEffect(e.id) }, label = { Text(e.name.get(es)) })
        }
    }
    Text(stringResource(R.string.effects_note), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp))
}

// ------------------------------------------------------------------------------- transitions

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TransitionPanel(vm: EditorViewModel) {
    val c = vm.selectedClip ?: return
    val es = vm.isEs
    val current = c.transitionIn
    var duration by remember(c.id) { mutableStateOf((current?.durationUs ?: 600_000L) / 1e6f) }
    Text(stringResource(R.string.transition_hint), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
    FlowRow(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(selected = current == null, onClick = { vm.setTransition(null, 0) }, label = { Text(stringResource(R.string.none)) })
        TransitionCatalog.ALL.forEach { t ->
            FilterChip(selected = current?.type == t.id, onClick = { vm.setTransition(t.id, (duration * 1e6).toLong()) }, label = { Text(t.name.get(es)) })
        }
    }
    SliderRow(stringResource(R.string.duration), duration, 0.2f..2f, { String.format("%.1f s", it) }, onDone = {
        current?.let { vm.setTransition(it.type, (duration * 1e6).toLong()) }
    }) { v -> duration = v }
    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { vm.setTransitionAll(current?.type, (duration * 1e6).toLong()) }) {
            Icon(Icons.Filled.DoneAll, null, Modifier.size(18.dp))
            Text(" " + stringResource(R.string.apply_all))
        }
    }
}

// ------------------------------------------------------------------------------- stickers

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StickerLibraryPanel(vm: EditorViewModel) {
    val es = vm.isEs
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(vm::addImageSticker) }
    var tab by remember { mutableStateOf<VectorStickers.Category?>(VectorStickers.Category.SHAPES) }
    ToolRow {
        ToolButton(Icons.Filled.AddPhotoAlternate, stringResource(R.string.image_sticker)) { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        VectorStickers.Category.entries.forEach { cat -> FilterChip(selected = tab == cat, onClick = { tab = cat }, label = { Text(cat.title.get(es)) }) }
        FilterChip(selected = tab == null, onClick = { tab = null }, label = { Text("Emoji") })
    }
    val cat = tab
    if (cat != null) {
        FlowRow(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            VectorStickers.ALL.filter { it.category == cat }.forEach { item ->
                val label = item.label?.get(es)
                val bmp = remember(item.id, es) { stickerPreview(item.id, label) }
                PreviewTile(bmp, null, false, width = 72) { vm.addVectorSticker(item.id) }
            }
        }
        Text(stringResource(R.string.stickers_own), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp))
    } else {
        EMOJI_GROUPS.forEach { group ->
            FlowRow(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                group.forEach { e -> Text(e, fontSize = 28.sp, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { vm.addSticker(e) }.padding(5.dp)) }
            }
        }
        Text(stringResource(R.string.emoji_license), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp))
    }
}

private val EMOJI_GROUPS = listOf(
    listOf("😀", "😂", "🤣", "😍", "🥰", "😎", "🤩", "🥳", "😮", "😱", "🤯", "😭", "😡", "🤔", "🙄", "😴", "🤫", "🤭", "😇", "🤡", "👻", "💀", "🤖", "👽"),
    listOf("👍", "👎", "👏", "🙌", "🙏", "👌", "✌️", "🤞", "🤙", "💪", "👉", "👈", "👆", "👇", "✋", "🫶", "👀", "🧠", "🫡", "🤝"),
    listOf("❤️", "🧡", "💛", "💚", "💙", "💜", "🖤", "🤍", "💔", "💕", "💯", "💥", "💫", "✨", "⭐", "🌟", "🔥", "⚡", "🎉", "🎊"),
    listOf("🐶", "🐱", "🦊", "🐻", "🐼", "🐨", "🦁", "🐸", "🐵", "🦄", "🐝", "🦋", "🌸", "🌻", "🌈", "☀️", "🌙", "❄️", "🌊", "🍀"),
    listOf("🍔", "🍕", "🌮", "🍣", "🍩", "🍰", "🍦", "☕", "🧋", "🍹", "🍿", "🎂", "🍎", "🥑", "🌶️", "🍫"),
    listOf("⚽", "🏀", "🎮", "🎧", "🎵", "🎬", "📸", "🎤", "🎸", "🏆", "🥇", "🎯", "🚗", "✈️", "🚀", "🏖️", "🏔️", "🗺️", "📍", "🏠"),
    listOf("✅", "❌", "⚠️", "❓", "❗", "💡", "📌", "🔔", "⏰", "💰", "🛒", "🎁", "📢", "🔒", "🔑", "📱", "💻", "📈", "🆕", "🆗"),
)

@Composable
fun StickerStylePanel(vm: EditorViewModel) {
    val c = vm.selectedClip ?: return
    val id = VectorStickers.idOf(c.sticker) ?: return
    val item = VectorStickers.byId(id) ?: return
    SectionTitle(stringResource(R.string.color))
    ColorSwatches(listOf(item.color) + PALETTE.filter { it != item.color }, if (c.stickerColor == 0) item.color else c.stickerColor) { col ->
        vm.setStickerColor(if (col == item.color) 0 else col)
    }
    if (item.label != null) {
        SectionTitle(stringResource(R.string.sticker_text))
        var text by remember(c.id) { mutableStateOf(c.label ?: item.label.get(vm.isEs)) }
        OutlinedTextField(value = text, onValueChange = { text = it; vm.setStickerLabel(it) }, singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
    }
}

// ------------------------------------------------------------------------------- background

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BackgroundStylesPanel(vm: EditorViewModel) {
    val p = vm.project ?: return
    val bg = p.canvas.background
    val es = vm.isEs
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(vm::setBackgroundImage) }
    ChipRow(BackgroundMode.entries, bg.mode, { bgModeName(vm, it) }) { m ->
        when {
            m == BackgroundMode.IMAGE && bg.imageAssetId == null -> picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            m == BackgroundMode.GRADIENT -> BackgroundPresets.GRADIENTS.first().let { g -> vm.setBackgroundGradient(g.c1, g.c2, g.angle) }
            m == BackgroundMode.PATTERN -> vm.setBackgroundPattern(BackgroundPresets.PATTERNS.first().first, 0xFF1E1E2E.toInt(), 0xFFFF3D6E.toInt())
            else -> vm.edit("bgMode") { it.copy(canvas = it.canvas.copy(background = it.canvas.background.copy(mode = m))) }
        }
    }
    when (bg.mode) {
        BackgroundMode.COLOR -> ColorSwatches(PALETTE, bg.color) { col -> vm.edit("bgColor") { it.copy(canvas = it.canvas.copy(background = it.canvas.background.copy(color = col))) } }
        BackgroundMode.IMAGE -> OutlinedButton(onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, modifier = Modifier.padding(16.dp)) { Text(stringResource(R.string.choose_image)) }
        BackgroundMode.BLUR -> SliderRow(stringResource(R.string.blur), bg.blurSigma, 4f..80f, onDone = vm::endGesture) { v ->
            vm.edit("blur", "blur", rebuild = false) { it.copy(canvas = it.canvas.copy(background = it.canvas.background.copy(blurSigma = v))) }
        }
        BackgroundMode.GRADIENT -> {
            FlowRow(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                BackgroundPresets.GRADIENTS.forEach { g ->
                    val b = Background(BackgroundMode.GRADIENT, g.c1, color2 = g.c2, angle = g.angle)
                    val bmp = remember(g) { BackgroundArt.render(b, 72, 108) }
                    val sel = bg.color == g.c1 && bg.color2 == g.c2
                    PreviewTile(bmp, null, sel, width = 52) { vm.setBackgroundGradient(g.c1, g.c2, g.angle) }
                }
            }
            SliderRow(stringResource(R.string.angle), bg.angle, 0f..360f, { String.format("%.0f°", it) }) { v -> vm.setBackgroundGradient(bg.color, bg.color2, v) }
        }
        BackgroundMode.PATTERN -> {
            FlowRow(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                BackgroundPresets.PATTERNS.forEach { (id, name) ->
                    val b = Background(BackgroundMode.PATTERN, bg.color, color2 = bg.color2, pattern = id)
                    val bmp = remember(id, bg.color, bg.color2) { BackgroundArt.render(b, 96, 144) }
                    PreviewTile(bmp, name.get(es), bg.pattern == id, width = 64) { vm.setBackgroundPattern(id, bg.color, bg.color2) }
                }
            }
            SectionTitle(stringResource(R.string.color))
            ColorSwatches(PALETTE, bg.color) { col -> vm.setBackgroundPattern(bg.pattern ?: "dots", col, bg.color2) }
            SectionTitle(stringResource(R.string.pattern_color))
            ColorSwatches(PALETTE, bg.color2) { col -> vm.setBackgroundPattern(bg.pattern ?: "dots", bg.color, col) }
        }
    }
}

private fun bgModeName(vm: EditorViewModel, m: BackgroundMode) = vm.str(
    when (m) {
        BackgroundMode.COLOR -> R.string.bg_color
        BackgroundMode.IMAGE -> R.string.bg_image
        BackgroundMode.BLUR -> R.string.bg_blur
        BackgroundMode.GRADIENT -> R.string.bg_gradient
        BackgroundMode.PATTERN -> R.string.bg_pattern
    },
)

@Suppress("unused")
private fun nameOf(n: Name, es: Boolean) = n.get(es)
