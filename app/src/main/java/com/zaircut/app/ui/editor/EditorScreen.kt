package com.zaircut.app.ui.editor

import android.Manifest
import android.net.Uri
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.zaircut.app.R
import com.zaircut.app.ui.ToolButton
import com.zaircut.app.ui.ToolRow
import com.zaircut.app.ui.formatTime
import com.zaircut.core.model.ClipKind
import com.zaircut.core.model.TrackKind
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(projectId: String, onBack: () -> Unit, onExport: (String) -> Unit) {
    val vm: EditorViewModel = viewModel()
    LaunchedEffect(projectId) { vm.open(projectId) }
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(vm.message) {
        vm.message?.let {
            snackbar.showSnackbar(it)
            vm.message = null
        }
    }

    var importTarget by remember { mutableStateOf(TrackKind.MAIN) }
    val pickMedia = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(50)) { uris ->
        if (uris.isNotEmpty()) vm.importMedia(uris, importTarget)
    }
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.importMedia(uris, importTarget)
    }
    val pickReplace = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(vm::replaceSelected) }
    var cameraUri by remember { mutableStateOf<Uri?>(null) }
    val captureVideo = rememberLauncherForActivityResult(ActivityResultContracts.CaptureVideo()) { ok -> if (ok) cameraUri?.let { vm.importMedia(listOf(it), importTarget) } }
    val capturePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) cameraUri?.let { vm.importMedia(listOf(it), importTarget) } }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.startRecording() else vm.message = context.getString(R.string.msg_mic_denied)
    }

    fun cameraTarget(ext: String): Uri {
        val dir = File(context.filesDir, "camera").apply { mkdirs() }
        val f = File(dir, "cam_${System.currentTimeMillis()}.$ext")
        return FileProvider.getUriForFile(context, context.packageName + ".files", f).also { cameraUri = it }
    }

    val actions = EditorActions(
        addMedia = { target -> importTarget = target; pickMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) },
        addFiles = { target, mime -> importTarget = target; pickFiles.launch(arrayOf(mime)) },
        replace = { pickReplace.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) },
        recordVideo = { target -> importTarget = target; captureVideo.launch(cameraTarget("mp4")) },
        takePhoto = { target -> importTarget = target; capturePhoto.launch(cameraTarget("jpg")) },
        startRecording = { micPermission.launch(Manifest.permission.RECORD_AUDIO) },
    )

    var askTemplateName by remember { mutableStateOf(false) }
    if (askTemplateName) TextInputDialog(stringResource(R.string.save_as_template), vm.project?.name ?: "", { askTemplateName = false }) {
        askTemplateName = false
        vm.saveAsTemplate(it)
    }

    BackHandler {
        if (vm.panel != null) vm.panel = null
        else if (vm.selectedClipId != null) vm.selectedClipId = null
        else { vm.onLeave(); onBack() }
    }
    DisposableEffect(Unit) { onDispose { vm.onLeave() } }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(vm.project?.name ?: "", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = { vm.onLeave(); onBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
                actions = {
                    IconButton(onClick = vm::undo, enabled = vm.canUndo) { Icon(Icons.AutoMirrored.Filled.Undo, stringResource(R.string.undo)) }
                    IconButton(onClick = vm::redo, enabled = vm.canRedo) { Icon(Icons.AutoMirrored.Filled.Redo, stringResource(R.string.redo)) }
                    IconButton(onClick = { vm.saveNow() }) { Icon(Icons.Filled.Save, stringResource(R.string.save)) }
                    Box {
                        var more by remember { mutableStateOf(false) }
                        IconButton(onClick = { more = true }) { Icon(Icons.Filled.MoreVert, stringResource(R.string.more)) }
                        androidx.compose.material3.DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                            androidx.compose.material3.DropdownMenuItem(text = { Text(stringResource(R.string.save_as_template)) }, onClick = { more = false; askTemplateName = true })
                            androidx.compose.material3.DropdownMenuItem(text = { Text(stringResource(R.string.tool_cover)) }, onClick = { more = false; vm.setCoverHere() })
                        }
                    }
                    Button(onClick = { vm.saveNow(silent = true); vm.project?.let { onExport(it.id) } }, enabled = (vm.project?.durationUs ?: 0L) > 0L,
                        modifier = Modifier.padding(end = 8.dp)) {
                        Icon(Icons.Filled.Upload, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.export))
                    }
                },
            )
        },
    ) { pad ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(pad)) {
            val wide = maxWidth > maxHeight && maxWidth >= 600.dp
            if (wide) {
                Row(Modifier.fillMaxSize()) {
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        Preview(vm, Modifier.weight(1f).fillMaxWidth())
                        Transport(vm)
                    }
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        TimelineView(vm, onAddMedia = { actions.addMedia(TrackKind.MAIN) }, modifier = Modifier.weight(1f).fillMaxWidth())
                        BottomArea(vm, actions)
                    }
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    Preview(vm, Modifier.weight(if (vm.panel != null) 0.9f else 1.1f).fillMaxWidth())
                    Transport(vm)
                    TimelineView(vm, onAddMedia = { actions.addMedia(TrackKind.MAIN) }, modifier = Modifier.weight(1f).fillMaxWidth())
                    BottomArea(vm, actions)
                }
            }
            vm.busy?.let { label ->
                Surface(Modifier.align(Alignment.Center), shape = MaterialTheme.shapes.medium, tonalElevation = 6.dp) {
                    Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(24.dp))
                        Spacer(Modifier.width(12.dp))
                        Text(label)
                    }
                }
            }
        }
    }

    vm.recoveryCandidate?.let {
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.recovery_title)) },
            text = { Text(stringResource(R.string.recovery_body)) },
            confirmButton = { TextButton(onClick = { vm.acceptRecovery(true) }) { Text(stringResource(R.string.recover)) } },
            dismissButton = { TextButton(onClick = { vm.acceptRecovery(false) }) { Text(stringResource(R.string.discard)) } },
        )
    }
    if (vm.missingAssets.isNotEmpty() && vm.recoveryCandidate == null) MissingMediaDialog(vm)
}

class EditorActions(
    val addMedia: (TrackKind) -> Unit,
    val addFiles: (TrackKind, String) -> Unit,
    val replace: () -> Unit,
    val recordVideo: (TrackKind) -> Unit,
    val takePhoto: (TrackKind) -> Unit,
    val startRecording: () -> Unit,
)

@Composable
private fun Preview(vm: EditorViewModel, modifier: Modifier) {
    val player = vm.player
    Box(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                }
            },
            update = { view -> if (view.player !== player) view.player = player },
            modifier = Modifier.fillMaxSize(),
        )
        // Direct manipulation of the selected visual clip: drag to move, pinch to scale, twist to rotate.
        val sel = vm.selectedClip
        if (sel != null && sel.kind != ClipKind.AUDIO) {
            Box(
                Modifier.fillMaxSize().pointerInput(sel.id) {
                    detectTransformGestures { _, pan, zoom, rotation ->
                        val w = size.width.toFloat()
                        val h = size.height.toFloat()
                        vm.updateTransform(coalesce = true) { t ->
                            t.copy(
                                x = (t.x + pan.x / w * 2f).coerceIn(-2f, 2f),
                                y = (t.y - pan.y / h * 2f).coerceIn(-2f, 2f),
                                scale = (t.scale * zoom).coerceIn(0.05f, 10f),
                                rotation = t.rotation + rotation,
                            )
                        }
                    }
                }.pointerInput(sel.id) {
                    awaitPointerEventScope {
                        while (true) {
                            val e = awaitPointerEvent()
                            if (e.changes.all { !it.pressed }) vm.endGesture()
                        }
                    }
                },
            )
        }
        Row(Modifier.align(Alignment.TopEnd).padding(6.dp)) {
            FilledIconButton(onClick = vm::toggleCompare, modifier = Modifier.size(36.dp)) {
                Icon(if (vm.showOriginal) Icons.Filled.CompareArrows else Icons.Filled.Compare, stringResource(R.string.compare))
            }
        }
        if (vm.showOriginal) {
            Text(stringResource(R.string.original), color = Color.White, modifier = Modifier.align(Alignment.TopStart).background(Color.Black.copy(alpha = 0.5f)).padding(6.dp))
        }
    }
}

@Composable
private fun Transport(vm: EditorViewModel) {
    val p = vm.project
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(formatTime(vm.positionUs) + " / " + formatTime(p?.durationUs ?: 0L), style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
        IconButton(onClick = { vm.seekTo(0L) }) { Icon(Icons.Filled.SkipPrevious, stringResource(R.string.to_start)) }
        FilledIconButton(onClick = vm::togglePlay, modifier = Modifier.size(48.dp)) {
            Icon(if (vm.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, stringResource(R.string.play))
        }
        IconButton(onClick = vm::splitAtPlayhead) { Icon(Icons.Filled.ContentCut, stringResource(R.string.split)) }
        val sel = vm.selectedClip
        if (sel != null && sel.kind != ClipKind.AUDIO) {
            val rel = vm.positionUs - sel.startUs
            val onKf = sel.keyframes.any { kotlin.math.abs(it.timeUs - rel) <= 60_000L }
            IconButton(onClick = { if (onKf) vm.removeKeyframeAtPlayhead() else vm.addKeyframeAtPlayhead() }) {
                Icon(if (onKf) Icons.Filled.Diamond else Icons.Filled.AddCircleOutline, stringResource(R.string.keyframe), tint = if (onKf) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
            }
        }
        IconButton(onClick = { vm.pxPerSecond = (vm.pxPerSecond / 1.5f).coerceAtLeast(8f) }) { Icon(Icons.Filled.ZoomOut, stringResource(R.string.zoom_out)) }
        IconButton(onClick = { vm.pxPerSecond = (vm.pxPerSecond * 1.5f).coerceAtMost(1500f) }) { Icon(Icons.Filled.ZoomIn, stringResource(R.string.zoom_in)) }
    }
}

@Composable
private fun BottomArea(vm: EditorViewModel, actions: EditorActions) {
    val panel = vm.panel
    Surface(tonalElevation = 3.dp) {
        if (panel != null) {
            Column(Modifier.fillMaxWidth().height(300.dp)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(panelTitle(panel)), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).padding(start = 12.dp))
                    IconButton(onClick = { vm.panel = null }) { Icon(Icons.Filled.Check, stringResource(R.string.done)) }
                }
                ToolPanel(panel, vm, actions)
            }
        } else {
            Toolbar(vm, actions)
        }
    }
}

@Composable
private fun Toolbar(vm: EditorViewModel, actions: EditorActions) {
    val sel = vm.selectedClip
    val trackKind = vm.selectedTrackKind
    Column {
        if (sel != null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(selectionLabel(sel.kind), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                TextButton(onClick = { vm.selectedClipId = null }) { Text(stringResource(R.string.deselect)) }
            }
        }
        ToolRow {
            when {
                sel == null -> {
                    ToolButton(Icons.Filled.AddPhotoAlternate, stringResource(R.string.tool_media)) { vm.panel = Panel.MEDIA }
                    ToolButton(Icons.Filled.MusicNote, stringResource(R.string.tool_audio)) { vm.panel = Panel.AUDIO }
                    ToolButton(Icons.Filled.TextFields, stringResource(R.string.tool_text)) { vm.addText(vm.str(R.string.default_text)) }
                    ToolButton(Icons.Filled.ClosedCaption, stringResource(R.string.tool_captions)) { vm.panel = Panel.CAPTIONS }
                    ToolButton(Icons.Filled.EmojiEmotions, stringResource(R.string.tool_stickers)) { vm.panel = Panel.STICKERS }
                    ToolButton(Icons.Filled.PictureInPicture, stringResource(R.string.tool_overlay)) { actions.addMedia(TrackKind.OVERLAY) }
                    ToolButton(Icons.Filled.AspectRatio, stringResource(R.string.tool_canvas)) { vm.panel = Panel.CANVAS }
                    ToolButton(Icons.Filled.Wallpaper, stringResource(R.string.tool_background)) { vm.panel = Panel.BACKGROUND }
                    ToolButton(Icons.Filled.GraphicEq, stringResource(R.string.tool_beats)) { vm.panel = Panel.BEATS }
                    ToolButton(Icons.Filled.LinearScale, stringResource(R.string.tool_progress)) { vm.panel = Panel.PROGRESS }
                    ToolButton(Icons.Filled.Bookmark, stringResource(R.string.tool_markers)) { vm.panel = Panel.MARKERS }
                    ToolButton(Icons.Filled.Image, stringResource(R.string.tool_cover)) { vm.setCoverHere() }
                }
                sel.kind == ClipKind.VIDEO || sel.kind == ClipKind.IMAGE -> {
                    ToolButton(Icons.Filled.ContentCut, stringResource(R.string.split)) { vm.splitAtPlayhead() }
                    ToolButton(Icons.Filled.Delete, stringResource(R.string.delete)) { vm.deleteSelected() }
                    ToolButton(Icons.Filled.ContentCopy, stringResource(R.string.duplicate)) { vm.duplicateSelected() }
                    if (sel.kind == ClipKind.VIDEO) ToolButton(Icons.Filled.Speed, stringResource(R.string.tool_speed)) { vm.panel = Panel.SPEED }
                    if (sel.kind == ClipKind.IMAGE) ToolButton(Icons.Filled.Timer, stringResource(R.string.tool_duration)) { vm.panel = Panel.DURATION }
                    if (sel.kind == ClipKind.VIDEO) ToolButton(Icons.Filled.VolumeUp, stringResource(R.string.tool_volume)) { vm.panel = Panel.VOLUME }
                    ToolButton(Icons.Filled.Palette, stringResource(R.string.tool_color)) { vm.panel = Panel.COLOR }
                    ToolButton(Icons.Filled.OpenWith, stringResource(R.string.tool_transform)) { vm.panel = Panel.TRANSFORM }
                    ToolButton(Icons.Filled.Crop, stringResource(R.string.tool_crop)) { vm.panel = Panel.CROP }
                    ToolButton(Icons.Filled.Gradient, stringResource(R.string.tool_mask)) { vm.panel = Panel.MASK }
                    ToolButton(Icons.Filled.FilterCenterFocus, stringResource(R.string.tool_chroma)) { vm.panel = Panel.CHROMA }
                    ToolButton(Icons.Filled.BlurOn, stringResource(R.string.tool_mosaic)) { vm.panel = Panel.MOSAIC }
                    if (sel.kind == ClipKind.VIDEO) ToolButton(Icons.Filled.AcUnit, stringResource(R.string.tool_freeze)) { vm.freezeFrame(2_000_000L) }
                    if (sel.kind == ClipKind.VIDEO) ToolButton(Icons.Filled.CallSplit, stringResource(R.string.tool_extract_audio)) { vm.extractAudio() }
                    ToolButton(Icons.Filled.FindReplace, stringResource(R.string.tool_replace)) { actions.replace() }
                    ToolButton(Icons.Filled.Repeat, stringResource(R.string.tool_repeat)) { vm.repeatSelected(1) }
                    ToolButton(Icons.Filled.Layers, if (trackKind == TrackKind.MAIN) stringResource(R.string.tool_to_overlay) else stringResource(R.string.tool_to_main)) { vm.toggleLayer() }
                    ToolButton(Icons.Filled.SwapHoriz, stringResource(R.string.tool_reverse), enabled = false) {}
                }
                sel.kind == ClipKind.AUDIO -> {
                    ToolButton(Icons.Filled.ContentCut, stringResource(R.string.split)) { vm.splitAtPlayhead() }
                    ToolButton(Icons.Filled.Delete, stringResource(R.string.delete)) { vm.deleteSelected() }
                    ToolButton(Icons.Filled.ContentCopy, stringResource(R.string.duplicate)) { vm.duplicateSelected() }
                    ToolButton(Icons.Filled.VolumeUp, stringResource(R.string.tool_volume)) { vm.panel = Panel.VOLUME }
                    ToolButton(Icons.Filled.Speed, stringResource(R.string.tool_speed)) { vm.panel = Panel.SPEED }
                    ToolButton(Icons.Filled.RecordVoiceOver, stringResource(R.string.tool_voice)) { vm.panel = Panel.VOICE }
                    ToolButton(Icons.Filled.GraphicEq, stringResource(R.string.tool_beats)) { vm.panel = Panel.BEATS }
                    ToolButton(Icons.Filled.Repeat, stringResource(R.string.tool_repeat)) { vm.repeatSelected(1) }
                }
                sel.kind == ClipKind.TEXT -> {
                    ToolButton(Icons.Filled.Edit, stringResource(R.string.tool_edit_text)) { vm.panel = Panel.TEXT }
                    ToolButton(Icons.Filled.FormatColorText, stringResource(R.string.tool_style)) { vm.panel = Panel.TEXT_STYLE }
                    ToolButton(Icons.Filled.Animation, stringResource(R.string.tool_animation)) { vm.panel = Panel.TEXT_ANIM }
                    ToolButton(Icons.Filled.OpenWith, stringResource(R.string.tool_transform)) { vm.panel = Panel.TRANSFORM }
                    ToolButton(Icons.Filled.Timer, stringResource(R.string.tool_duration)) { vm.panel = Panel.DURATION }
                    ToolButton(Icons.Filled.Highlight, stringResource(R.string.tool_highlight)) { vm.autoHighlight() }
                    ToolButton(Icons.Filled.EmojiEmotions, stringResource(R.string.tool_emoji)) { vm.suggestEmojis() }
                    ToolButton(Icons.Filled.ContentCut, stringResource(R.string.split)) { vm.splitAtPlayhead() }
                    ToolButton(Icons.Filled.ContentCopy, stringResource(R.string.duplicate)) { vm.duplicateSelected() }
                    ToolButton(Icons.Filled.Delete, stringResource(R.string.delete)) { vm.deleteSelected() }
                }
                else -> {
                    ToolButton(Icons.Filled.OpenWith, stringResource(R.string.tool_transform)) { vm.panel = Panel.TRANSFORM }
                    ToolButton(Icons.Filled.Animation, stringResource(R.string.tool_animation)) { vm.panel = Panel.TEXT_ANIM }
                    ToolButton(Icons.Filled.Timer, stringResource(R.string.tool_duration)) { vm.panel = Panel.DURATION }
                    ToolButton(Icons.Filled.ContentCopy, stringResource(R.string.duplicate)) { vm.duplicateSelected() }
                    ToolButton(Icons.Filled.Delete, stringResource(R.string.delete)) { vm.deleteSelected() }
                }
            }
        }
    }
}

@Composable
private fun selectionLabel(kind: ClipKind): String = stringResource(
    when (kind) {
        ClipKind.VIDEO -> R.string.sel_video
        ClipKind.IMAGE -> R.string.sel_image
        ClipKind.AUDIO -> R.string.sel_audio
        ClipKind.TEXT -> R.string.sel_text
        ClipKind.STICKER -> R.string.sel_sticker
    },
)

fun panelTitle(p: Panel): Int = when (p) {
    Panel.MEDIA -> R.string.tool_media
    Panel.AUDIO -> R.string.tool_audio
    Panel.TEXT -> R.string.tool_edit_text
    Panel.TEXT_STYLE -> R.string.tool_style
    Panel.TEXT_ANIM -> R.string.tool_animation
    Panel.CAPTIONS -> R.string.tool_captions
    Panel.STICKERS -> R.string.tool_stickers
    Panel.CANVAS -> R.string.tool_canvas
    Panel.BACKGROUND -> R.string.tool_background
    Panel.SPEED -> R.string.tool_speed
    Panel.VOLUME -> R.string.tool_volume
    Panel.COLOR -> R.string.tool_color
    Panel.TRANSFORM -> R.string.tool_transform
    Panel.CROP -> R.string.tool_crop
    Panel.MASK -> R.string.tool_mask
    Panel.CHROMA -> R.string.tool_chroma
    Panel.MOSAIC -> R.string.tool_mosaic
    Panel.DURATION -> R.string.tool_duration
    Panel.BEATS -> R.string.tool_beats
    Panel.PROGRESS -> R.string.tool_progress
    Panel.MARKERS -> R.string.tool_markers
    Panel.VOICE -> R.string.tool_voice
    Panel.TTS -> R.string.tool_tts
    Panel.RECORD -> R.string.tool_record
}

@Composable
private fun MissingMediaDialog(vm: EditorViewModel) {
    var current by remember { mutableStateOf(vm.missingAssets.firstOrNull()) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val a = current
        if (uri != null && a != null) vm.relink(a.id, uri)
    }
    val a = current ?: return
    AlertDialog(
        onDismissRequest = { vm.missingAssets = emptyList() },
        title = { Text(stringResource(R.string.missing_title)) },
        text = { Text(stringResource(R.string.missing_body, vm.missingAssets.size, a.displayName)) },
        confirmButton = { TextButton(onClick = { pick.launch(arrayOf("*/*")) }) { Text(stringResource(R.string.relink)) } },
        dismissButton = { TextButton(onClick = { vm.missingAssets = emptyList() }) { Text(stringResource(R.string.later)) } },
    )
}

@Composable
fun TextInputDialog(title: String, initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = false, modifier = Modifier.fillMaxWidth()) },
        confirmButton = { TextButton(onClick = { onConfirm(text) }) { Text(stringResource(R.string.ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
