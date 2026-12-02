package com.zaircut.app.ui.editor

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Compare
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.zaircut.app.R
import com.zaircut.core.model.Clip
import com.zaircut.core.model.ClipKind
import com.zaircut.core.model.MarkerKind
import com.zaircut.core.model.MediaType
import com.zaircut.core.model.Project
import com.zaircut.core.model.Track
import com.zaircut.core.model.TrackKind
import com.zaircut.core.timeline.TimelineOps
import kotlin.math.ceil
import kotlin.math.roundToInt

private fun laneHeight(kind: TrackKind) = when (kind) {
    TrackKind.MAIN -> 62.dp
    TrackKind.OVERLAY -> 48.dp
    TrackKind.TEXT -> 36.dp
    TrackKind.AUDIO -> 40.dp
}

/**
 * Multi-track timeline. The playhead stays in the center; scrolling the timeline seeks.
 * Pinch with two fingers to zoom. Tap a clip to select it, drag the edge handles to trim, and
 * long-press + drag to move (main track: reorder; other tracks: change time and layer).
 */
@Composable
fun TimelineView(vm: EditorViewModel, onAddMedia: () -> Unit, modifier: Modifier = Modifier) {
    val p = vm.project ?: return
    val density = LocalDensity.current
    BoxWithConstraints(modifier.background(MaterialTheme.colorScheme.surface)) {
        val headerW = 40.dp
        val viewportPx = with(density) { (maxWidth - headerW).toPx() }
        val half = viewportPx / 2f
        val pxPerUs = vm.pxPerSecond / 1_000_000f
        val contentPx = p.durationUs * pxPerUs + viewportPx
        val scroll = rememberScrollState()

        // Follow playback / seeks when the user is not dragging the timeline.
        LaunchedEffect(vm.positionUs, vm.pxPerSecond) {
            if (!scroll.isScrollInProgress) scroll.scrollTo((vm.positionUs * pxPerUs).roundToInt())
        }
        // User scroll -> seek. Programmatic scrolls (following playback) land exactly on the playhead
        // position, so only a scroll that diverges from it is treated as the user's.
        LaunchedEffect(scroll, vm.pxPerSecond) {
            snapshotFlow { scroll.value }.collect { v ->
                val expected = (vm.positionUs * pxPerUs).roundToInt()
                if (scroll.isScrollInProgress && kotlin.math.abs(v - expected) > 2) {
                    if (vm.isPlaying) vm.player?.pause()
                    vm.seekTo((v / pxPerUs).toLong())
                }
            }
        }

        val vScroll = rememberScrollState()
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().height(36.dp)) {
                Box(Modifier.width(headerW))
                Box(Modifier.weight(1f).horizontalScroll(scroll, enabled = false)) {
                    Ruler(p, pxPerUs, half, contentPx, vm)
                }
            }
            Row(Modifier.fillMaxSize().verticalScroll(vScroll)) {
                Column(Modifier.width(headerW)) {
                    p.tracks.forEach { t -> TrackHeader(t, vm) }
                }
                Box(
                    Modifier.weight(1f).horizontalScroll(scroll).pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            do {
                                val event = awaitPointerEvent()
                                if (event.changes.size >= 2) {
                                    val zoom = event.calculateZoom()
                                    if (zoom != 1f) {
                                        vm.pxPerSecond = (vm.pxPerSecond * zoom).coerceIn(8f, 1500f)
                                        event.changes.forEach { it.consume() }
                                    }
                                }
                            } while (event.changes.any { it.pressed })
                        }
                    },
                ) {
                    Column(Modifier.width(with(density) { contentPx.toDp() })) {
                        p.tracks.forEach { t ->
                            TrackLane(p, t, vm, pxPerUs, half, onAddMedia)
                        }
                    }
                }
            }
        }
        // Playhead (fixed in the center of the scrolling area).
        Box(
            Modifier.offset(x = headerW + with(density) { half.toDp() } - 1.dp).width(2.dp).fillMaxHeight()
                .background(MaterialTheme.colorScheme.primary).zIndex(5f),
        )
    }
}

@Composable
private fun Ruler(p: Project, pxPerUs: Float, half: Float, contentPx: Float, vm: EditorViewModel) {
    val measurer = rememberTextMeasurer()
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val density = LocalDensity.current
    val markerColor = MaterialTheme.colorScheme.primary
    Canvas(
        Modifier.width(with(density) { contentPx.toDp() }).fillMaxHeight().pointerInput(p.markers) {
            detectTapGestures { pos ->
                val t = ((pos.x - half) / pxPerUs).toLong()
                val hit = p.markers.minByOrNull { kotlin.math.abs(it.timeUs - t) }
                if (hit != null && kotlin.math.abs(hit.timeUs - t) * pxPerUs < 24f) {
                    vm.seekTo(hit.timeUs)
                    vm.panel = Panel.MARKERS
                }
            }
        },
    ) {
        val secondsPerTick = listOf(0.1f, 0.25f, 0.5f, 1f, 2f, 5f, 10f, 30f, 60f).first { it * vm.pxPerSecond >= 70f }
        val tickUs = (secondsPerTick * 1_000_000).toLong()
        var t = 0L
        while (t <= p.durationUs + tickUs) {
            val x = half + t * pxPerUs
            drawLine(color, Offset(x, size.height * 0.55f), Offset(x, size.height * 0.95f), strokeWidth = 2f)
            val label = if (secondsPerTick < 1f) String.format("%.1fs", t / 1e6) else String.format("%d:%02d", t / 60_000_000, (t / 1_000_000) % 60)
            drawText(measurer, label, Offset(x + 4f, 0f), style = TextStyle(fontSize = 10.sp, color = color))
            t += tickUs
        }
        for (m in p.markers) {
            val x = half + m.timeUs * pxPerUs
            val c = Color(m.color)
            when (m.kind) {
                MarkerKind.BEAT -> drawCircle(c, 4f, Offset(x, size.height * 0.8f))
                MarkerKind.CHAPTER, MarkerKind.USER -> {
                    drawLine(c, Offset(x, size.height * 0.35f), Offset(x, size.height), strokeWidth = 4f)
                    if (m.label.isNotBlank()) drawText(measurer, m.label, Offset(x + 4f, size.height * 0.35f), style = TextStyle(fontSize = 9.sp, color = markerColor))
                }
            }
        }
    }
}

@Composable
private fun TrackHeader(t: Track, vm: EditorViewModel) {
    Column(Modifier.height(laneHeight(t.kind)).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        val icon = when (t.kind) {
            TrackKind.AUDIO, TrackKind.MAIN -> if (t.muted) Icons.Filled.VolumeOff else Icons.Filled.VolumeUp
            else -> if (t.hidden) Icons.Filled.VisibilityOff else Icons.Filled.Visibility
        }
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp).clickable {
            vm.edit("track") { p ->
                if (t.kind == TrackKind.AUDIO || t.kind == TrackKind.MAIN) TimelineOps.setTrackFlag(p, t.id, muted = !t.muted)
                else TimelineOps.setTrackFlag(p, t.id, hidden = !t.hidden)
            }
        })
        if (t.kind != TrackKind.MAIN) {
            Icon(if (t.locked) Icons.Filled.Lock else Icons.Filled.LockOpen, contentDescription = null,
                modifier = Modifier.size(16.dp).clickable { vm.edit("lock") { TimelineOps.setTrackFlag(it, t.id, locked = !t.locked) } })
        }
    }
}

@Composable
private fun TrackLane(p: Project, t: Track, vm: EditorViewModel, pxPerUs: Float, half: Float, onAddMedia: () -> Unit) {
    val density = LocalDensity.current
    val h = laneHeight(t.kind)
    Box(Modifier.fillMaxWidth().height(h).padding(vertical = 2.dp)) {
        if (t.kind == TrackKind.MAIN && t.clips.isEmpty()) {
            Row(
                Modifier.offset { IntOffset(half.roundToInt(), 0) }.width(180.dp).fillMaxHeight().clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant).clickable(onClick = onAddMedia),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.padding(8.dp))
                Text(stringResource(R.string.add_media))
            }
        }
        t.clips.forEach { c -> ClipBlock(p, t, c, vm, pxPerUs, half, with(density) { h.toPx() }) }
        if (t.kind == TrackKind.MAIN) {
            // Transition buttons on every cut of the main track.
            t.clips.forEachIndexed { i, c ->
                if (i == 0) return@forEachIndexed
                val has = c.transitionIn != null
                val sizePx = with(density) { 24.dp.toPx() }
                Box(
                    Modifier.zIndex(3f)
                        .offset { IntOffset((half + c.startUs * pxPerUs - sizePx / 2f).roundToInt(), ((with(density) { h.toPx() } - sizePx) / 2f).roundToInt()) }
                        .size(24.dp).clip(RoundedCornerShape(6.dp))
                        .background(if (has) MaterialTheme.colorScheme.primary else Color.White)
                        .border(1.dp, Color.Black.copy(alpha = 0.4f), RoundedCornerShape(6.dp))
                        .clickable { vm.openTransitionAt(c.id) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(if (has) Icons.Filled.Compare else Icons.Filled.Add, contentDescription = stringResource(R.string.tool_transition),
                        tint = if (has) Color.White else Color.Black, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

@Composable
private fun ClipBlock(p: Project, track: Track, clip: Clip, vm: EditorViewModel, pxPerUs: Float, half: Float, laneHeightPx: Float) {
    val density = LocalDensity.current
    val selected = vm.selectedClipId == clip.id
    val current by rememberUpdatedState(clip)
    val currentTrack by rememberUpdatedState(track)
    var dragX by remember(clip.id) { mutableFloatStateOf(0f) }
    var dragY by remember(clip.id) { mutableFloatStateOf(0f) }
    var dragging by remember(clip.id) { mutableStateOf(false) }
    val widthPx = (clip.durationUs * pxPerUs).coerceAtLeast(6f)
    val bg = when (clip.kind) {
        ClipKind.VIDEO, ClipKind.IMAGE -> if (track.kind == TrackKind.MAIN) Color(0xFF2B3A55) else Color(0xFF3B2F5E)
        ClipKind.AUDIO -> Color(0xFF14524E)
        ClipKind.TEXT -> Color(0xFF6B3A12)
        ClipKind.STICKER -> Color(0xFF5E1F47)
    }
    Box(
        Modifier
            .offset { IntOffset((half + clip.startUs * pxPerUs + dragX).roundToInt(), dragY.roundToInt()) }
            .zIndex(if (dragging) 10f else if (selected) 2f else 1f)
            .width(with(density) { widthPx.toDp() })
            .fillMaxHeight()
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .border(if (selected) 2.dp else 0.5.dp, if (selected) MaterialTheme.colorScheme.primary else Color.Black.copy(alpha = 0.3f), RoundedCornerShape(6.dp))
            .pointerInput(clip.id) { detectTapGestures(onTap = { vm.selectedClipId = clip.id }) }
            .pointerInput(clip.id, track.locked) {
                if (track.locked) return@pointerInput
                detectDragGesturesAfterLongPress(
                    onDragStart = { dragging = true; vm.selectedClipId = clip.id },
                    onDragEnd = {
                        dragging = false
                        val clip = current
                        val track = currentTrack
                        val newStart = (clip.startUs + dragX / pxPerUs).toLong().coerceAtLeast(0L)
                        if (track.kind == TrackKind.MAIN) {
                            val center = newStart + clip.durationUs / 2
                            val others = track.clips.filter { it.id != clip.id }
                            val idx = others.indexOfFirst { it.startUs + it.durationUs / 2 > center }.let { if (it < 0) others.size else it }
                            vm.reorderMain(clip.id, idx)
                        } else {
                            val lanes = vm.project?.tracks ?: emptyList()
                            val curIdx = lanes.indexOfFirst { it.id == track.id }
                            val delta = (dragY / laneHeightPx).roundToInt()
                            val target = lanes.getOrNull(curIdx + delta)?.takeIf { it.kind == track.kind }?.id
                            vm.moveClip(clip.id, target ?: track.id, snapToMarker(vm, newStart, pxPerUs))
                        }
                        dragX = 0f
                        dragY = 0f
                    },
                    onDragCancel = { dragging = false; dragX = 0f; dragY = 0f },
                ) { change, amount ->
                    change.consume()
                    dragX += amount.x
                    if (currentTrack.kind != TrackKind.MAIN) dragY += amount.y
                }
            },
    ) {
        ClipContent(p, clip, widthPx, laneHeightPx, vm)
        if (selected && !track.locked) {
            TrimHandle(Modifier.align(Alignment.CenterStart)) { dx, end ->
                if (end) vm.endGesture() else vm.trimStart(clip.id, (vm.selectedClip?.startUs ?: clip.startUs) + (dx / pxPerUs).toLong(), coalesce = true)
            }
            TrimHandle(Modifier.align(Alignment.CenterEnd)) { dx, end ->
                if (end) vm.endGesture() else vm.trimEnd(clip.id, (vm.selectedClip?.endUs ?: clip.endUs) + (dx / pxPerUs).toLong(), coalesce = true)
            }
        }
    }
}

/** Snap to beat/chapter markers within ~12 px. */
private fun snapToMarker(vm: EditorViewModel, us: Long, pxPerUs: Float): Long {
    val m = vm.project?.markers?.minByOrNull { kotlin.math.abs(it.timeUs - us) } ?: return us
    return if (kotlin.math.abs(m.timeUs - us) * pxPerUs <= 12f) m.timeUs else us
}

@Composable
private fun TrimHandle(modifier: Modifier, onDrag: (Float, Boolean) -> Unit) {
    Box(
        modifier.width(16.dp).fillMaxHeight().background(MaterialTheme.colorScheme.primary.copy(alpha = 0.9f))
            .pointerInput(Unit) {
                detectHorizontalDragGestures(onDragEnd = { onDrag(0f, true) }, onDragCancel = { onDrag(0f, true) }) { change, dx ->
                    change.consume()
                    onDrag(dx, false)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.width(3.dp).height(18.dp).background(Color.White, RoundedCornerShape(2.dp)))
    }
}

@Composable
private fun ClipContent(p: Project, clip: Clip, widthPx: Float, heightPx: Float, vm: EditorViewModel) {
    val asset = p.asset(clip.assetId)
    val density = LocalDensity.current
    when (clip.kind) {
        ClipKind.VIDEO, ClipKind.IMAGE -> if (asset != null) {
            val tile = maxOf(heightPx, widthPx / 60f)
            val count = ceil(widthPx / tile).toInt().coerceAtLeast(1)
            Row(Modifier.fillMaxSize()) {
                for (i in 0 until count) {
                    val tUs = if (asset.type == MediaType.IMAGE) 0L else clip.timelineToSourceUs(clip.startUs + (i * tile / widthPx * clip.durationUs).toLong())
                    val bmp by produceState<Bitmap?>(null, asset.id, tUs / 250_000) { value = vm.thumbnails.frame(asset, tUs) }
                    Box(Modifier.width(with(density) { tile.toDp() }).fillMaxHeight()) {
                        bmp?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                    }
                }
            }
            if (clip.speed != 1f || clip.speedCurve.isNotEmpty() || clip.keyframes.isNotEmpty()) {
                val info = buildString {
                    if (clip.speedCurve.isNotEmpty()) append("〜 ") else if (clip.speed != 1f) append(String.format("%.2gx ", clip.speed))
                    if (clip.keyframes.isNotEmpty()) append("◆${clip.keyframes.size}")
                }
                Text(info, color = Color.White, fontSize = 10.sp, modifier = Modifier.background(Color.Black.copy(alpha = 0.5f)).padding(horizontal = 3.dp))
            }
        }
        ClipKind.AUDIO -> {
            val peaks = asset?.let { vm.waveforms[it.id] }
            val wave = MaterialTheme.colorScheme.secondary
            Canvas(Modifier.fillMaxSize()) {
                if (peaks != null && asset.durationUs > 0) {
                    val step = 3f
                    var x = 0f
                    while (x < size.width) {
                        val src = clip.timelineToSourceUs(clip.startUs + (x / size.width * clip.durationUs).toLong())
                        val idx = (src.toDouble() / asset.durationUs * peaks.size).toInt().coerceIn(0, peaks.size - 1)
                        val a = peaks[idx] * clip.volume.coerceAtMost(1.5f) * size.height * 0.45f
                        drawLine(wave, Offset(x, size.height / 2 - a), Offset(x, size.height / 2 + a), strokeWidth = 2f)
                        x += step
                    }
                }
            }
            Text(asset?.displayName ?: "", color = Color.White, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 20.dp, top = 1.dp))
        }
        ClipKind.TEXT -> Text(clip.text?.text ?: "", color = Color.White, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp))
        ClipKind.STICKER -> Text(clip.sticker ?: "🖼", fontSize = 16.sp, modifier = Modifier.padding(horizontal = 20.dp))
    }
}
