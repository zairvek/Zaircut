package com.zaircut.app.ui.editor

import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import com.zaircut.app.engine.OverlayRenderer
import com.zaircut.core.model.Clip
import com.zaircut.core.model.ClipKind
import com.zaircut.core.model.Project
import com.zaircut.core.model.TrackKind
import com.zaircut.core.model.Transform
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Edits texts, stickers, overlays and the main clip by touching the preview: tap to select, drag to
 * move, pinch/twist (two fingers) or the corner handle to scale and rotate, side handle to change the
 * text width, corner buttons to delete, duplicate or edit. Positions snap to the canvas center and
 * angles to multiples of 45°, with a haptic tick. While a finger is down the element is drawn here
 * (same renderer as the export) and hidden in the video, so it follows the finger at full frame rate.
 */
@Composable
fun CanvasEditLayer(vm: EditorViewModel) {
    val project = vm.project ?: return
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    var size by remember { mutableStateOf(IntSize.Zero) }
    var drag by remember { mutableStateOf<DragState?>(null) }
    var lastTap by remember { mutableStateOf(0L to "") }
    val primary = MaterialTheme.colorScheme.primary
    val icClose = rememberVectorPainter(Icons.Filled.Close)
    val icCopy = rememberVectorPainter(Icons.Filled.ContentCopy)
    val icEdit = rememberVectorPainter(Icons.Filled.Edit)
    val icRotate = rememberVectorPainter(Icons.Filled.Autorenew)
    val handleR = with(density) { 14.dp.toPx() }
    val snapPx = with(density) { 8.dp.toPx() }
    val slopPx = with(density) { 10.dp.toPx() }

    Box(
        Modifier.fillMaxSize().onSizeChanged { size = it }.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val p = vm.project ?: return@awaitEachGesture
                val geo = Geo.of(size, p)
                if (!geo.valid) return@awaitEachGesture
                val t = vm.positionUs
                val boxes = elementBoxes(vm, p, t, geo)
                val selected = boxes.firstOrNull { it.clipId == vm.selectedClipId }
                val start = down.position

                var mode = Mode.EMPTY
                var target: ElementBox? = null
                if (selected != null) {
                    val h = geo.handles(selected)
                    mode = when {
                        dist(start, h.delete) < handleR * 1.5f -> Mode.TAP_DELETE
                        dist(start, h.duplicate) < handleR * 1.5f -> Mode.TAP_DUPLICATE
                        selected.kind == ClipKind.TEXT && dist(start, h.edit) < handleR * 1.5f -> Mode.TAP_EDIT
                        dist(start, h.rotate) < handleR * 1.6f -> Mode.ROTATE_SCALE
                        selected.kind == ClipKind.TEXT && dist(start, h.width) < handleR * 1.5f -> Mode.WIDTH
                        else -> Mode.EMPTY
                    }
                    if (mode == Mode.ROTATE_SCALE || mode == Mode.WIDTH) target = selected
                }
                if (mode == Mode.EMPTY) {
                    target = if (selected != null && geo.hit(selected, start, slopPx)) selected else boxes.firstOrNull { geo.hit(it, start, slopPx) }
                    if (target != null) mode = Mode.ELEMENT
                }

                var session: DragState? = null
                var moved = false
                var prev = start
                var lastSnapX = false
                var lastSnapY = false
                var lastSnapR = false

                fun begin(b: ElementBox): DragState? {
                    val clip = p.findClip(b.clipId)?.second ?: return null
                    if (vm.selectedClipId != b.clipId) vm.select(b.clipId)
                    vm.beginCanvasGesture(b.clipId)
                    val base = vm.baseTransformAtPlayhead(clip)
                    return DragState(b.clipId, base, base, clip.text?.style?.maxWidth, rawX = base.x, rawY = base.y, rawRot = base.rotation, rawScale = base.scale)
                        .also { session = it; drag = it }
                }

                fun publish(s: DragState) {
                    // Snapping: canvas center lines and 45° angles.
                    val snapX = abs(s.rawX) * geo.rect.width() / 2f < snapPx
                    val snapY = abs(s.rawY) * geo.rect.height() / 2f < snapPx
                    val nearest = (s.rawRot / 45f).roundToInt() * 45f
                    val snapR = abs(s.rawRot - nearest) < 4f
                    if ((snapX && !lastSnapX) || (snapY && !lastSnapY) || (snapR && !lastSnapR && s.rotating)) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    lastSnapX = snapX; lastSnapY = snapY; lastSnapR = snapR
                    val tr = s.transform.copy(
                        x = if (snapX) 0f else s.rawX, y = if (snapY) 0f else s.rawY,
                        rotation = if (snapR && s.rotating) nearest else s.rawRot, scale = s.rawScale.coerceIn(0.03f, 20f),
                    )
                    val next = s.copy(transform = tr, guideX = snapX, guideY = snapY, angleSnap = snapR && s.rotating)
                    session = next
                    drag = next
                }

                do {
                    val event = awaitPointerEvent()
                    val pressed = event.changes.filter { it.pressed }
                    if (pressed.size >= 2 && mode != Mode.TAP_DELETE && mode != Mode.TAP_DUPLICATE && mode != Mode.TAP_EDIT) {
                        if (session == null) {
                            val c = event.calculateCentroid()
                            val b = target ?: selected ?: boxes.firstOrNull { geo.hit(it, c, slopPx) }
                            if (b != null) begin(b)
                        }
                        val s = session
                        if (s != null) {
                            mode = Mode.PINCH
                            moved = true
                            val zoom = event.calculateZoom()
                            val rot = event.calculateRotation()
                            val pan = event.calculatePan()
                            publish(s.copy(
                                rawScale = s.rawScale * zoom, rawRot = s.rawRot + rot, rotating = true,
                                rawX = s.rawX + pan.x / geo.rect.width() * 2f, rawY = s.rawY - pan.y / geo.rect.height() * 2f,
                            ))
                            event.changes.forEach { it.consume() }
                        }
                    } else if (pressed.size == 1) {
                        val ch = pressed.first()
                        val pos = ch.position
                        if (!moved && dist(pos, start) > viewConfiguration.touchSlop) moved = true
                        if (moved) {
                            when (mode) {
                                Mode.ELEMENT, Mode.MOVE -> {
                                    val b = target
                                    if (session == null && b != null) begin(b)
                                    val s = session
                                    if (s != null) {
                                        mode = Mode.MOVE
                                        val d = ch.positionChange()
                                        publish(s.copy(rawX = s.rawX + d.x / geo.rect.width() * 2f, rawY = s.rawY - d.y / geo.rect.height() * 2f))
                                        ch.consume()
                                    }
                                }
                                Mode.ROTATE_SCALE -> {
                                    val b = target
                                    if (session == null && b != null) begin(b)
                                    val s = session
                                    if (s != null) {
                                        val c = geo.centerOnScreen(s.transform)
                                        val v0 = prev - c
                                        val v1 = pos - c
                                        val l0 = v0.getDistance().coerceAtLeast(1f)
                                        var dAng = Math.toDegrees((atan2(v1.y, v1.x) - atan2(v0.y, v0.x)).toDouble()).toFloat()
                                        if (dAng > 180f) dAng -= 360f
                                        if (dAng < -180f) dAng += 360f
                                        publish(s.copy(rawScale = s.rawScale * (v1.getDistance() / l0), rawRot = s.rawRot + dAng, rotating = true))
                                        ch.consume()
                                    }
                                }
                                Mode.WIDTH -> {
                                    val b = target
                                    if (session == null && b != null) begin(b)
                                    val s = session
                                    if (s != null) {
                                        val c = geo.centerOnScreen(s.transform)
                                        val th = Math.toRadians(-s.transform.rotation.toDouble())
                                        val dx = pos.x - c.x
                                        val dy = pos.y - c.y
                                        val lx = (dx * cos(th) - dy * sin(th)).toFloat() / (s.transform.scale * geo.k)
                                        val mw = (2f * abs(lx) / geo.w).coerceIn(0.15f, 1.6f)
                                        session = s.copy(maxWidth = mw)
                                        drag = session
                                        ch.consume()
                                    }
                                }
                                else -> Unit
                            }
                        }
                        prev = pos
                    }
                } while (event.changes.any { it.pressed })

                val s = session
                if (s != null) {
                    val clip = p.findClip(s.clipId)?.second
                    val widthChanged = s.maxWidth != null && s.maxWidth != clip?.text?.style?.maxWidth
                    vm.endCanvasGesture(s.clipId, if (s.transform != s.start) s.transform else null, if (widthChanged) s.maxWidth else null)
                    drag = s.copy(ended = true)
                } else if (!moved) {
                    when (mode) {
                        Mode.TAP_DELETE -> selected?.let { vm.deleteClip(it.clipId) }
                        Mode.TAP_DUPLICATE -> selected?.let { vm.duplicateClip(it.clipId) }
                        Mode.TAP_EDIT -> vm.panel = Panel.TEXT
                        Mode.ELEMENT -> {
                            val b = target!!
                            val now = System.currentTimeMillis()
                            val double = lastTap.second == b.clipId && now - lastTap.first < 350L
                            lastTap = now to b.clipId
                            if (double && b.kind == ClipKind.TEXT) {
                                vm.select(b.clipId)
                                vm.panel = Panel.TEXT
                            } else if (vm.selectedClipId == b.clipId && b.trackKind == TrackKind.MAIN && boxes.size == 1) {
                                vm.select(null)
                            } else {
                                vm.select(b.clipId)
                            }
                        }
                        else -> vm.select(null)
                    }
                }
            }
        },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val geo = Geo.of(size, project)
            if (!geo.valid) return@Canvas
            val t = vm.positionUs
            val d = drag?.takeIf { vm.draggingClipId == it.clipId }

            // Draggable copy of the element.
            if (d != null) {
                project.findClip(d.clipId)?.second?.let { clip -> drawGhost(vm, project, clip, d, geo, t) }
            }

            // Selection frame and handles.
            val sel = vm.selectedClipId ?: return@Canvas
            val clip = project.findClip(sel)?.second ?: return@Canvas
            if (clip.kind == ClipKind.AUDIO) return@Canvas
            if (d == null && !clip.contains(t)) return@Canvas
            val box = if (d != null) boxFor(vm, project, clip, t, geo, d.transform, d.maxWidth) else boxFor(vm, project, clip, t, geo, null, null)
            box ?: return@Canvas
            val corners = geo.corners(box)
            val path = Path().apply {
                moveTo(corners[0].x, corners[0].y)
                for (i in 1..3) lineTo(corners[i].x, corners[i].y)
                close()
            }
            drawPath(path, Color.Black.copy(alpha = 0.45f), style = Stroke(width = 3.dp.toPx()))
            drawPath(path, Color.White, style = Stroke(width = 1.5f.dp.toPx()))

            // Snap guides.
            if (d != null && d.guideX) {
                drawLine(GUIDE, Offset(geo.rect.centerX(), geo.rect.top), Offset(geo.rect.centerX(), geo.rect.bottom), 1.5f.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f)))
            }
            if (d != null && d.guideY) {
                drawLine(GUIDE, Offset(geo.rect.left, geo.rect.centerY()), Offset(geo.rect.right, geo.rect.centerY()), 1.5f.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f)))
            }
            if (d != null && !d.ended) {
                val label = "${(d.transform.scale * 100).roundToInt()}%   ${((d.transform.rotation % 360f + 360f) % 360f).roundToInt()}°"
                drawIntoCanvas { c ->
                    val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = android.graphics.Color.WHITE; textSize = 13f.dp.toPx(); textAlign = Paint.Align.CENTER
                        setShadowLayer(4f, 0f, 1f, android.graphics.Color.BLACK)
                    }
                    c.nativeCanvas.drawText(label, geo.rect.centerX(), geo.rect.top + 22f.dp.toPx(), tp)
                }
            }

            if (d == null || d.ended) {
                val h = geo.handles(box)
                fun handle(at: Offset, bg: Color, painter: androidx.compose.ui.graphics.painter.Painter) {
                    drawCircle(Color.Black.copy(alpha = 0.35f), handleR + 1.5f, at)
                    drawCircle(bg, handleR, at)
                    val ic = handleR * 1.2f
                    translate(at.x - ic / 2, at.y - ic / 2) {
                        with(painter) { draw(Size(ic, ic), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Color.White)) }
                    }
                }
                handle(h.delete, Color(0xFF30333A), icClose)
                handle(h.duplicate, Color(0xFF30333A), icCopy)
                handle(h.rotate, primary, icRotate)
                if (clip.kind == ClipKind.TEXT) {
                    handle(h.edit, Color(0xFF30333A), icEdit)
                    drawRoundRect(Color.White, topLeft = Offset(h.width.x - 4f.dp.toPx(), h.width.y - 12f.dp.toPx()),
                        size = Size(8f.dp.toPx(), 24f.dp.toPx()), cornerRadius = androidx.compose.ui.geometry.CornerRadius(4f.dp.toPx()))
                }
            }
        }
    }
}

private val GUIDE = Color(0xFFFF3D6E)

private enum class Mode { EMPTY, ELEMENT, MOVE, PINCH, ROTATE_SCALE, WIDTH, TAP_DELETE, TAP_DUPLICATE, TAP_EDIT }

private data class DragState(
    val clipId: String,
    val start: Transform,
    val transform: Transform,
    val maxWidth: Float?,
    val rawX: Float,
    val rawY: Float,
    val rawRot: Float,
    val rawScale: Float,
    val rotating: Boolean = false,
    val guideX: Boolean = false,
    val guideY: Boolean = false,
    val angleSnap: Boolean = false,
    val ended: Boolean = false,
)

/** An element on the canvas: center, local bounds (scale 1) in canvas pixels, scale and rotation. */
private data class ElementBox(
    val clipId: String,
    val kind: ClipKind,
    val trackKind: TrackKind,
    val cx: Float,
    val cy: Float,
    val local: RectF,
    val scale: Float,
    val scaleX: Float,
    val rotation: Float,
)

private class Handles(val delete: Offset, val duplicate: Offset, val rotate: Offset, val edit: Offset, val width: Offset)

/** Canvas <-> screen mapping: the video is letterboxed (fit) inside the preview area. */
private class Geo(val w: Float, val h: Float, val rect: RectF) {
    val valid: Boolean get() = w > 0 && h > 0 && rect.width() > 1f
    val k: Float get() = rect.width() / w

    fun toScreen(x: Float, y: Float) = Offset(rect.left + x * k, rect.top + y * k)

    fun centerOnScreen(tr: Transform) = Offset(rect.left + (tr.x + 1f) / 2f * rect.width(), rect.top + (1f - tr.y) / 2f * rect.height())

    private fun point(b: ElementBox, lx: Float, ly: Float): Offset {
        val x = lx * b.scale * b.scaleX * k
        val y = ly * b.scale * k
        val th = Math.toRadians(b.rotation.toDouble())
        val c = toScreen(b.cx, b.cy)
        return Offset((c.x + x * cos(th) - y * sin(th)).toFloat(), (c.y + x * sin(th) + y * cos(th)).toFloat())
    }

    fun corners(b: ElementBox): List<Offset> = listOf(
        point(b, b.local.left, b.local.top), point(b, b.local.right, b.local.top),
        point(b, b.local.right, b.local.bottom), point(b, b.local.left, b.local.bottom),
    )

    fun handles(b: ElementBox): Handles {
        val c = corners(b)
        return Handles(delete = c[0], duplicate = c[1], rotate = c[2], edit = c[3],
            width = point(b, b.local.right, (b.local.top + b.local.bottom) / 2f))
    }

    fun hit(b: ElementBox, pos: Offset, slopPx: Float): Boolean {
        val c = toScreen(b.cx, b.cy)
        val th = Math.toRadians(-b.rotation.toDouble())
        val dx = pos.x - c.x
        val dy = pos.y - c.y
        val sx = (abs(b.scale * b.scaleX) * k).coerceAtLeast(0.001f)
        val sy = (abs(b.scale) * k).coerceAtLeast(0.001f)
        val lx = (dx * cos(th) - dy * sin(th)).toFloat() / sx
        val ly = (dx * sin(th) + dy * cos(th)).toFloat() / sy
        val ex = slopPx / sx
        val ey = slopPx / sy
        return lx >= b.local.left - ex && lx <= b.local.right + ex && ly >= b.local.top - ey && ly <= b.local.bottom + ey
    }

    companion object {
        fun of(size: IntSize, p: Project): Geo {
            val w = p.canvas.width.toFloat()
            val h = p.canvas.height.toFloat()
            val bw = size.width.toFloat()
            val bh = size.height.toFloat()
            if (bw <= 0 || bh <= 0) return Geo(w, h, RectF())
            val a = w / h
            val rect = if (bw / bh > a) {
                val rw = bh * a
                RectF((bw - rw) / 2f, 0f, (bw + rw) / 2f, bh)
            } else {
                val rh = bw / a
                RectF(0f, (bh - rh) / 2f, bw, (bh + rh) / 2f)
            }
            return Geo(w, h, rect)
        }
    }
}

/** Visible elements at [t], topmost first: texts/stickers, overlay layers, then the main clip. */
private fun elementBoxes(vm: EditorViewModel, p: Project, t: Long, geo: Geo): List<ElementBox> {
    val out = ArrayList<ElementBox>()
    for (c in OverlayRenderer.activeElements(p, t).asReversed()) boxFor(vm, p, c, t, geo, null, null)?.let { out += it }
    for (tr in p.tracks.filter { it.kind == TrackKind.OVERLAY && !it.hidden }) tr.clipAt(t)?.let { c -> boxFor(vm, p, c, t, geo, null, null)?.let { out += it } }
    p.mainTrack.clipAt(t)?.let { c -> boxFor(vm, p, c, t, geo, null, null)?.let { out += it } }
    return out
}

private fun boxFor(vm: EditorViewModel, p: Project, clip: Clip, t: Long, geo: Geo, override: Transform?, maxWidth: Float?): ElementBox? {
    val track = p.findClip(clip.id)?.first ?: return null
    val w = geo.w.toInt()
    val h = geo.h.toInt()
    val local: RectF = when (clip.kind) {
        ClipKind.TEXT -> {
            val content = clip.text ?: return null
            val c2 = if (maxWidth != null) content.copy(style = content.style.copy(maxWidth = maxWidth)) else content
            vm.renderer.layoutText(p, c2, w, h, t - clip.startUs, 1f)?.bounds ?: return null
        }
        ClipKind.STICKER -> vm.renderer.stickerBounds(p, clip, h)
        ClipKind.VIDEO, ClipKind.IMAGE -> mediaLocal(p, clip, geo.w, geo.h) ?: return null
        ClipKind.AUDIO -> return null
    }
    val pl = OverlayRenderer.placement(clip, t, w, h, override, withAnim = override == null)
    return ElementBox(clip.id, clip.kind, track.kind, pl.cx, pl.cy, local, pl.scale, pl.scaleX, pl.rotation)
}

/** Fit rectangle of a (cropped) video/image inside the canvas, centered, at scale 1. */
private fun mediaLocal(p: Project, clip: Clip, w: Float, h: Float): RectF? {
    val a = p.asset(clip.assetId) ?: return null
    val sw = a.displayWidth * (clip.crop.right - clip.crop.left)
    val sh = a.displayHeight * (clip.crop.bottom - clip.crop.top)
    if (sw <= 0f || sh <= 0f) return RectF(-w / 2, -h / 2, w / 2, h / 2)
    val f = minOf(w / sw, h / sh)
    return RectF(-sw * f / 2, -sh * f / 2, sw * f / 2, sh * f / 2)
}

/** Draws the element being dragged with the same renderer used for export (texts/stickers). */
private fun DrawScope.drawGhost(vm: EditorViewModel, p: Project, clip: Clip, d: DragState, geo: Geo, t: Long) {
    val rw = geo.rect.width()
    val rh = geo.rect.height()
    clipRect(geo.rect.left, geo.rect.top, geo.rect.right, geo.rect.bottom) {
        when (clip.kind) {
            ClipKind.TEXT, ClipKind.STICKER -> {
                val c = if (d.maxWidth != null && clip.text != null) clip.copy(text = clip.text!!.copy(style = clip.text!!.style.copy(maxWidth = d.maxWidth))) else clip
                val pl = OverlayRenderer.placement(c, t, rw.toInt(), rh.toInt(), d.transform, withAnim = false)
                drawIntoCanvas { canvas ->
                    val nc = canvas.nativeCanvas
                    nc.save()
                    nc.translate(geo.rect.left, geo.rect.top)
                    vm.renderer.drawElement(nc, p, c, rw.toInt(), rh.toInt(), t, pl, animate = false)
                    nc.restore()
                }
            }
            ClipKind.VIDEO, ClipKind.IMAGE -> {
                val local = mediaLocal(p, clip, geo.w, geo.h) ?: return@clipRect
                val center = geo.centerOnScreen(d.transform)
                val sc = d.transform.scale * geo.k
                withTransform({
                    translate(center.x, center.y)
                    rotate(d.transform.rotation, Offset.Zero)
                    scale(sc, sc, Offset.Zero)
                }) {
                    val frame = vm.ghostFrame
                    if (frame != null) {
                        drawIntoCanvas { canvas ->
                            val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = (d.transform.opacity.coerceIn(0f, 1f) * 255).toInt() }
                            canvas.nativeCanvas.drawBitmap(frame, null, local, paint)
                        }
                    } else {
                        drawRect(Color.White.copy(alpha = 0.25f), Offset(local.left, local.top), Size(local.width(), local.height()))
                    }
                }
            }
            ClipKind.AUDIO -> Unit
        }
    }
}

private fun dist(a: Offset, b: Offset): Float = hypot(a.x - b.x, a.y - b.y)

