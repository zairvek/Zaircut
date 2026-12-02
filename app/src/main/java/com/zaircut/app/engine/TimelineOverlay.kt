@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package com.zaircut.app.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import androidx.media3.effect.BitmapOverlay
import com.zaircut.core.anim.Keyframes
import com.zaircut.core.model.BgShape
import com.zaircut.core.model.Clip
import com.zaircut.core.model.ClipKind
import com.zaircut.core.model.DynamicCaptionMode
import com.zaircut.core.model.MarkerKind
import com.zaircut.core.model.Project
import com.zaircut.core.model.ProgressPosition
import com.zaircut.core.model.ProgressStyle
import com.zaircut.core.model.TextAlign
import com.zaircut.core.model.TextContent
import com.zaircut.core.model.TrackKind
import com.zaircut.core.model.Transform
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Draws titles, subtitles (incl. word-by-word styles), stickers, the progress bar and the optional
 * watermark into one full-frame bitmap per frame. The same class is used in the preview
 * (CompositionPlayer) and the export (Transformer), so both are identical. In the preview the
 * project is read from [live] on every frame, so text edits show without rebuilding.
 *
 * The bitmap is only redrawn when what is visible changes; static titles cost one upload.
 */
class TimelineOverlay(
    context: Context,
    private val project: Project,
    private val width: Int,
    private val height: Int,
    private val showWatermark: Boolean,
    private val live: LiveState? = null,
) : BitmapOverlay() {

    private val renderer = OverlayRenderer(context)
    private val bitmap: Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(bitmap)
    private var lastKey: String? = null

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val p = live?.project ?: project
        val key = renderKey(p, presentationTimeUs)
        if (key != lastKey) {
            canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            renderer.drawFrame(canvas, p, width, height, presentationTimeUs, showWatermark, live?.hiddenClipId)
            lastKey = key
        }
        return bitmap
    }

    private fun renderKey(p: Project, t: Long): String {
        val sb = StringBuilder()
        if (live != null) sb.append('v').append(live.version).append(';')
        for (c in OverlayRenderer.activeElements(p, t)) {
            sb.append(c.id)
            if (OverlayRenderer.isAnimated(c)) sb.append('@').append((t - c.startUs) / 16_000L)
            sb.append(';')
        }
        if (p.progressBar.enabled) sb.append("pb").append(t * width / p.durationUs.coerceAtLeast(1L))
        return sb.toString()
    }
}

/**
 * Element placement on the canvas, in canvas pixels (y down): center, uniform scale, extra
 * horizontal scale (flip animation), rotation in degrees (clockwise) and opacity.
 */
data class Placement(val cx: Float, val cy: Float, val scale: Float, val scaleX: Float, val rotation: Float, val alpha: Float)

/** Renders text and sticker elements; also measures them for on-screen selection. */
class OverlayRenderer(private val context: Context) {

    companion object {
        private val EMPTY_PROJECT = Project.create("", 0L)
        private val fonts = ConcurrentHashMap<String, Typeface>()
        private val bitmaps = ConcurrentHashMap<String, Bitmap>()

        fun clearCaches() {
            fonts.clear()
            bitmaps.clear()
        }

        /** Text and sticker clips visible at [t], bottom first (drawing order). */
        fun activeElements(p: Project, t: Long): List<Clip> =
            p.tracks.filter { it.kind == TrackKind.TEXT && !it.hidden }.asReversed().mapNotNull { tr -> tr.clips.firstOrNull { it.contains(t) } }

        fun isAnimated(c: Clip): Boolean =
            c.keyframes.isNotEmpty() || Keyframes.hasAnimation(c.animation) ||
                (c.text?.dynamicMode ?: DynamicCaptionMode.NONE) != DynamicCaptionMode.NONE ||
                VectorStickers.idOf(c.sticker)?.let { VectorStickers.byId(it)?.animated } == true

        /** Placement at [t] from the clip's transform, keyframes and animation (or [override]). */
        fun placement(clip: Clip, t: Long, w: Int, h: Int, override: Transform? = null, withAnim: Boolean = true): Placement {
            val rel = t - clip.startUs
            val tr = override ?: Keyframes.evaluate(clip.keyframes, rel, clip.transform)
            val a = if (withAnim) Keyframes.animState(clip.animation, rel, clip.durationUs) else Keyframes.AnimState()
            return Placement(
                cx = (tr.x + a.dx + 1f) / 2f * w, cy = (1f - (tr.y + a.dy)) / 2f * h,
                scale = tr.scale * a.scaleMul, scaleX = a.scaleXMul, rotation = tr.rotation + a.rotationAdd,
                alpha = (tr.opacity * a.alphaMul).coerceIn(0f, 1f),
            )
        }
    }

    fun drawFrame(canvas: Canvas, p: Project, w: Int, h: Int, t: Long, showWatermark: Boolean, hiddenId: String? = null) {
        for (clip in activeElements(p, t)) {
            if (clip.id == hiddenId) continue
            drawElement(canvas, p, clip, w, h, t, placement(clip, t, w, h))
        }
        if (p.progressBar.enabled) drawProgress(canvas, p, w, h, t)
        if (showWatermark && p.watermark.enabled) drawWatermark(canvas, p, w, h)
    }

    fun drawElement(canvas: Canvas, p: Project, clip: Clip, w: Int, h: Int, t: Long, pl: Placement, animate: Boolean = true) {
        when (clip.kind) {
            ClipKind.TEXT -> clip.text?.let { drawText(canvas, p, clip, it, w, h, t, pl, animate) }
            ClipKind.STICKER -> drawSticker(canvas, p, clip, w, h, t, pl, animate)
            else -> Unit
        }
    }

    // ------------------------------------------------------------------ fonts

    fun typeface(p: Project, content: TextContent): Typeface {
        val s = content.style
        val style = when {
            s.bold && s.italic -> Typeface.BOLD_ITALIC
            s.bold -> Typeface.BOLD
            s.italic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        s.fontAssetId?.let { id -> p.asset(id)?.uri }?.let { loadFontFile(it) }?.let { return Typeface.create(it, style) }
        val family = s.fontFamily
        if (family.startsWith("asset:")) {
            val font = FontCatalog.byFamily(family)
            val file = family.removePrefix("asset:")
            if (font?.variable == true) {
                val key = "$file|${s.bold}"
                val tf = fonts[key] ?: try {
                    Typeface.Builder(context.assets, "fonts/$file").setFontVariationSettings(if (s.bold) "'wght' 700" else "'wght' 400").build()
                } catch (e: Exception) {
                    null
                }?.also { fonts[key] = it }
                if (tf != null) return if (s.italic) Typeface.create(tf, Typeface.ITALIC) else tf
            } else {
                val tf = fonts[file] ?: try {
                    Typeface.createFromAsset(context.assets, "fonts/$file")
                } catch (e: Exception) {
                    null
                }?.also { fonts[file] = it }
                // Display fonts already are heavy; only apply italic synthetically.
                if (tf != null) return Typeface.create(tf, if (s.italic) Typeface.ITALIC else Typeface.NORMAL)
            }
        }
        return Typeface.create(Typeface.create(family, Typeface.NORMAL), style)
    }

    /** Typeface of a catalog font family (for previews in the UI). */
    fun familyTypeface(family: String, bold: Boolean = false): Typeface =
        typeface(EMPTY_PROJECT, TextContent("", com.zaircut.core.model.TextStyle(fontFamily = family, bold = bold)))

    private fun loadFontFile(uri: String): Typeface? = fonts[uri] ?: try {
        val file = if (uri.startsWith("file:")) File(Uri.parse(uri).path!!) else null
        (if (file != null) Typeface.createFromFile(file) else null)?.also { fonts[uri] = it }
    } catch (e: Exception) {
        null
    }

    // ------------------------------------------------------------------ text

    /** Text laid out at scale 1; local coordinates have the element center at (0, 0). */
    class TextLayout(
        val fill: StaticLayout,
        val plain: String,
        val paint: TextPaint,
        val maxW: Int,
        val align: Layout.Alignment,
        /** Bounds of the visible text block (with background padding) relative to the center. */
        val bounds: RectF,
        val pad: Float,
    )

    fun layoutText(p: Project, content: TextContent, w: Int, h: Int, rel: Long, reveal: Float): TextLayout? {
        val s = content.style
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = typeface(p, content)
            textSize = (s.size * h).coerceAtLeast(6f)
            color = s.color
            letterSpacing = s.letterSpacing
            isUnderlineText = s.underline
        }
        val src = if (s.uppercase) content.copy(
            text = content.text.uppercase(), secondaryText = content.secondaryText?.uppercase(),
            words = content.words.map { it.copy(text = it.text.uppercase()) },
        ) else content
        val (plain, spans) = buildText(src, rel, reveal)
        if (plain.isEmpty()) return null
        val maxW = (s.maxWidth * w).toInt().coerceAtLeast(10)
        val align = when (s.align) {
            TextAlign.LEFT -> Layout.Alignment.ALIGN_NORMAL
            TextAlign.CENTER -> Layout.Alignment.ALIGN_CENTER
            TextAlign.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
        }
        val fill = StaticLayout.Builder.obtain(spans, 0, spans.length, paint, maxW).setAlignment(align)
            .setLineSpacing(0f, s.lineSpacing).setIncludePad(false).build()
        var left = Float.MAX_VALUE
        var right = -Float.MAX_VALUE
        for (i in 0 until fill.lineCount) {
            left = minOf(left, fill.getLineLeft(i))
            right = maxOf(right, fill.getLineRight(i))
        }
        if (left > right) { left = 0f; right = 1f }
        val pad = if (Color.alpha(s.backgroundColor) > 0) paint.textSize * 0.3f else paint.textSize * 0.08f
        val extra = paint.textSize * s.shadowOffset
        val bounds = RectF(left - maxW / 2f - pad, -fill.height / 2f - pad * 0.6f, right - maxW / 2f + pad + extra, fill.height / 2f + pad * 0.6f + extra)
        return TextLayout(fill, plain, paint, maxW, align, bounds, pad)
    }

    private fun drawText(canvas: Canvas, p: Project, clip: Clip, content: TextContent, w: Int, h: Int, t: Long, pl: Placement, animate: Boolean) {
        val rel = t - clip.startUs
        val anim = if (animate) Keyframes.animState(clip.animation, rel, clip.durationUs) else Keyframes.AnimState()
        if (pl.alpha <= 0.003f) return
        val s = content.style
        val tl = layoutText(p, content, w, h, rel, anim.reveal) ?: return
        val paint = tl.paint
        val fill = tl.fill
        val maxW = tl.maxW

        canvas.save()
        canvas.translate(pl.cx, pl.cy)
        canvas.rotate(pl.rotation)
        canvas.scale(pl.scale * pl.scaleX, pl.scale)
        if (anim.wipe < 1f) canvas.clipRect(tl.bounds.left, tl.bounds.top - h, tl.bounds.left + tl.bounds.width() * anim.wipe, tl.bounds.bottom + h)
        canvas.translate(-maxW / 2f, -fill.height / 2f)
        val layer = canvas.saveLayerAlpha(RectF(-maxW.toFloat(), -fill.height.toFloat() - h, maxW * 2f, fill.height * 2f + h), (pl.alpha * 255).toInt())
        val blur = if (anim.blur > 0.01f) BlurMaskFilter((anim.blur * paint.textSize * 0.4f).coerceAtLeast(0.5f), BlurMaskFilter.Blur.NORMAL) else null

        // Background: one box, square, pill, or one box per line.
        if (Color.alpha(s.backgroundColor) > 0) {
            val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = s.backgroundColor }
            val pad = tl.pad
            if (s.bgShape == BgShape.LINES) {
                for (i in 0 until fill.lineCount) {
                    val l = fill.getLineLeft(i)
                    val r = fill.getLineRight(i)
                    if (r - l < 1f) continue
                    canvas.drawRoundRect(RectF(l - pad, fill.getLineTop(i) - pad * 0.25f, r + pad, fill.getLineBottom(i) + pad * 0.25f), pad * 0.6f, pad * 0.6f, bg)
                }
            } else {
                val box = RectF(tl.bounds.left + maxW / 2f, -pad * 0.6f, tl.bounds.right - paint.textSize * s.shadowOffset + maxW / 2f, fill.height + pad * 0.6f)
                val radius = when (s.bgShape) {
                    BgShape.SQUARE -> pad * 0.15f
                    BgShape.PILL -> box.height() / 2f
                    else -> pad
                }
                canvas.drawRoundRect(box, radius, radius, bg)
            }
        }

        fun layoutWith(tp: TextPaint, text: CharSequence = tl.plain): StaticLayout =
            StaticLayout.Builder.obtain(text, 0, text.length, tp, maxW).setAlignment(tl.align)
                .setLineSpacing(0f, s.lineSpacing).setIncludePad(false).build()

        // Hard shadow (offset copy).
        if (s.shadowOffset > 0f) {
            val sp = TextPaint(paint).apply { color = s.shadowColor; shader = null; maskFilter = blur; clearShadowLayer() }
            val off = paint.textSize * s.shadowOffset
            canvas.save(); canvas.translate(off, off)
            if (s.strokeWidth > 0f) layoutWith(TextPaint(sp).apply {
                style = Paint.Style.STROKE; strokeWidth = s.strokeWidth * paint.textSize / 10f; strokeJoin = Paint.Join.ROUND
            }).draw(canvas)
            layoutWith(sp).draw(canvas)
            canvas.restore()
        }
        // Glow.
        if (s.glowRadius > 0f && s.glowColor != 0) {
            val gp = TextPaint(paint).apply {
                color = s.glowColor; shader = null; clearShadowLayer()
                maskFilter = BlurMaskFilter((s.glowRadius * paint.textSize).coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
            }
            val gl = layoutWith(gp)
            gl.draw(canvas)
            gl.draw(canvas)
        }
        // Glitch: offset red / cyan copies.
        if (anim.glitch > 0.01f) {
            val d = paint.textSize * 0.08f * anim.glitch
            for ((dx, col) in listOf(-d to 0xFFFF1744.toInt(), d to 0xFF00E5FF.toInt())) {
                val cp = TextPaint(paint).apply { color = col; alpha = 200; shader = null; clearShadowLayer() }
                canvas.save(); canvas.translate(dx, 0f); layoutWith(cp).draw(canvas); canvas.restore()
            }
        }
        // Blurred drop shadow (classic).
        if (s.shadowRadius > 0f) {
            paint.setShadowLayer(s.shadowRadius * h / 400f, 0f, s.shadowRadius * h / 800f, s.shadowColor)
        }
        if (s.strokeWidth > 0f) {
            val strokePaint = TextPaint(paint).apply {
                style = Paint.Style.STROKE
                strokeWidth = s.strokeWidth * paint.textSize / 10f
                strokeJoin = Paint.Join.ROUND
                color = s.strokeColor
                shader = null
                maskFilter = blur
            }
            layoutWith(strokePaint).draw(canvas)
            paint.clearShadowLayer()
        }
        if (s.gradientColor != 0) {
            paint.shader = LinearGradient(0f, 0f, 0f, fill.height.toFloat(), s.color, s.gradientColor, Shader.TileMode.CLAMP)
        }
        paint.maskFilter = blur
        fill.draw(canvas)
        canvas.restoreToCount(layer)
        canvas.restore()
    }

    /** Returns plain text (for the stroke pass) and styled text (fill pass) for the current time. */
    private fun buildText(c: TextContent, rel: Long, reveal: Float): Pair<String, SpannableStringBuilder> {
        val base = if (c.secondaryText.isNullOrBlank()) c.text else c.text + "\n" + c.secondaryText
        if (c.words.isEmpty() || c.dynamicMode == DynamicCaptionMode.NONE && c.words.none { it.highlighted }) {
            val visible = if (reveal < 1f) base.take((base.length * reveal).toInt()) else base
            return visible to SpannableStringBuilder(visible)
        }
        val current = c.words.indexOfFirst { rel >= it.startUs && rel < it.endUs }
        if (c.dynamicMode == DynamicCaptionMode.ONE_WORD) {
            val w = c.words.getOrNull(if (current >= 0) current else c.words.indexOfLast { it.startUs <= rel })?.text ?: ""
            val sb = SpannableStringBuilder(w)
            if (w.isNotEmpty()) sb.setSpan(ForegroundColorSpan(c.highlightColor), 0, w.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            return w to sb
        }
        val sb = SpannableStringBuilder()
        c.words.forEachIndexed { i, w ->
            if (i > 0) sb.append(' ')
            val start = sb.length
            sb.append(w.text)
            val end = sb.length
            val spoken = rel >= w.startUs
            val isCurrent = i == current
            when {
                w.highlighted -> {
                    sb.setSpan(ForegroundColorSpan(c.highlightColor), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                c.dynamicMode == DynamicCaptionMode.KARAOKE && spoken ->
                    sb.setSpan(ForegroundColorSpan(c.highlightColor), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                c.dynamicMode == DynamicCaptionMode.WORD_POP && isCurrent ->
                    sb.setSpan(ForegroundColorSpan(c.highlightColor), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (c.dynamicMode == DynamicCaptionMode.WORD_POP && isCurrent) {
                sb.setSpan(RelativeSizeSpan(1.18f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        if (!c.secondaryText.isNullOrBlank()) sb.append('\n').append(c.secondaryText)
        return sb.toString() to sb
    }

    // ------------------------------------------------------------------ stickers

    /** Sticker bounds relative to its center at scale 1. */
    fun stickerBounds(p: Project, clip: Clip, h: Int): RectF {
        val size = h.toFloat()
        val image = clip.assetId?.let { p.asset(it) }
        if (image != null) {
            val iw = image.displayWidth.takeIf { it > 0 } ?: 1
            val ih = image.displayHeight.takeIf { it > 0 } ?: 1
            val k = size / maxOf(iw, ih)
            return RectF(-iw * k / 2, -ih * k / 2, iw * k / 2, ih * k / 2)
        }
        VectorStickers.idOf(clip.sticker)?.let { id ->
            val (bw, bh) = VectorStickers.box(id, size)
            return RectF(-bw / 2, -bh / 2, bw / 2, bh / 2)
        }
        val half = size * 0.48f
        return RectF(-half, -half, half, half)
    }

    private fun drawSticker(canvas: Canvas, p: Project, clip: Clip, w: Int, h: Int, t: Long, pl: Placement, animate: Boolean) {
        if (pl.alpha <= 0.003f) return
        val rel = t - clip.startUs
        val anim = if (animate) Keyframes.animState(clip.animation, rel, clip.durationUs) else Keyframes.AnimState()
        val sizePx = h.toFloat()
        canvas.save()
        canvas.translate(pl.cx, pl.cy)
        canvas.rotate(pl.rotation)
        canvas.scale(pl.scale * pl.scaleX, pl.scale)
        if (anim.wipe < 1f) {
            val b = stickerBounds(p, clip, h)
            canvas.clipRect(b.left, b.top, b.left + b.width() * anim.wipe, b.bottom)
        }
        val alpha = (pl.alpha * 255).toInt()
        val image = clip.assetId?.let { p.asset(it) }?.let { loadBitmap(it.uri) }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { this.alpha = alpha }
        val vec = VectorStickers.idOf(clip.sticker)
        when {
            image != null -> {
                val k = sizePx / maxOf(image.width, image.height)
                val iw = image.width * k
                val ih = image.height * k
                canvas.drawBitmap(image, null, RectF(-iw / 2, -ih / 2, iw / 2, ih / 2), paint)
            }
            vec != null -> {
                val (bw, bh) = VectorStickers.box(vec, sizePx)
                if (anim.glitch > 0.01f) {
                    for ((dx, col) in listOf(-bw * 0.03f * anim.glitch to 0xFFFF1744.toInt(), bw * 0.03f * anim.glitch to 0xFF00E5FF.toInt())) {
                        canvas.save(); canvas.translate(dx, 0f)
                        VectorStickers.draw(canvas, vec, bw, bh, col, rel / 1_000_000f, clip.label, alpha * 3 / 4)
                        canvas.restore()
                    }
                }
                VectorStickers.draw(canvas, vec, bw, bh, clip.stickerColor, rel / 1_000_000f, clip.label, alpha)
            }
            else -> {
                val glyph = clip.sticker
                if (!glyph.isNullOrEmpty()) {
                    paint.textSize = sizePx * 0.8f
                    paint.textAlign = Paint.Align.CENTER
                    if (anim.blur > 0.01f) paint.maskFilter = BlurMaskFilter(anim.blur * sizePx * 0.1f + 0.5f, BlurMaskFilter.Blur.NORMAL)
                    val fm = paint.fontMetrics
                    canvas.drawText(glyph, 0f, -(fm.ascent + fm.descent) / 2f, paint)
                }
            }
        }
        canvas.restore()
    }

    private fun loadBitmap(uri: String): Bitmap? = bitmaps[uri] ?: try {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(Uri.parse(uri))?.use { BitmapFactory.decodeStream(it, null, opts) }
        var sample = 1
        while (maxOf(opts.outWidth, opts.outHeight) / sample > 1024) sample *= 2
        context.contentResolver.openInputStream(Uri.parse(uri))?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        }?.also { bitmaps[uri] = it }
    } catch (e: Exception) {
        null
    }

    // ------------------------------------------------------------------ progress bar & watermark

    private fun drawProgress(canvas: Canvas, p: Project, width: Int, height: Int, t: Long) {
        val pb = p.progressBar
        val totalUs = p.durationUs.coerceAtLeast(1L)
        val chapters = p.markers.filter { it.kind == MarkerKind.CHAPTER }.sortedBy { it.timeUs }
        val th = (pb.thickness * height).coerceAtLeast(3f)
        val margin = th * 1.5f
        val y = if (pb.position == ProgressPosition.TOP) margin else height - margin - th
        val progress = (t.toFloat() / totalUs).coerceIn(0f, 1f)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pb.background }
        val fg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pb.foreground }
        val side = width * 0.04f
        val usable = width - 2 * side
        when (pb.style) {
            ProgressStyle.BAR -> {
                canvas.drawRoundRect(RectF(side, y, side + usable, y + th), th / 2, th / 2, bg)
                canvas.drawRoundRect(RectF(side, y, side + usable * progress, y + th), th / 2, th / 2, fg)
            }
            ProgressStyle.LINE -> {
                canvas.drawRect(RectF(side, y + th * 0.35f, side + usable, y + th * 0.65f), bg)
                canvas.drawRect(RectF(side, y + th * 0.35f, side + usable * progress, y + th * 0.65f), fg)
                canvas.drawCircle(side + usable * progress, y + th / 2, th, fg)
            }
            ProgressStyle.SEGMENTS -> {
                val bounds = listOf(0L) + chapters.map { it.timeUs }.filter { it in 1 until totalUs } + listOf(totalUs)
                val gap = th
                for (i in 0 until bounds.size - 1) {
                    val x0 = side + usable * bounds[i] / totalUs + if (i > 0) gap / 2 else 0f
                    val x1 = side + usable * bounds[i + 1] / totalUs - if (i < bounds.size - 2) gap / 2 else 0f
                    canvas.drawRoundRect(RectF(x0, y, x1, y + th), th / 2, th / 2, bg)
                    val px = (side + usable * progress).coerceIn(x0, x1)
                    if (px > x0) canvas.drawRoundRect(RectF(x0, y, px, y + th), th / 2, th / 2, fg)
                }
            }
        }
        if (pb.showLabels && chapters.isNotEmpty()) {
            val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = pb.labelColor
                textSize = (height * 0.022f).coerceAtLeast(10f)
                typeface = Typeface.DEFAULT_BOLD
                setShadowLayer(3f, 0f, 1f, 0x99000000.toInt())
                textAlign = Paint.Align.CENTER
            }
            val ty = if (pb.position == ProgressPosition.TOP) y + th + tp.textSize * 1.2f else y - tp.textSize * 0.5f
            val bounds = chapters.map { it.timeUs } + listOf(totalUs)
            chapters.forEachIndexed { i, m ->
                if (m.label.isBlank()) return@forEachIndexed
                val mid = (m.timeUs + bounds[i + 1]) / 2f / totalUs
                val label = android.text.TextUtils.ellipsize(m.label, tp, (usable * (bounds[i + 1] - m.timeUs) / totalUs).coerceAtLeast(1f),
                    android.text.TextUtils.TruncateAt.END).toString()
                canvas.drawText(label, side + usable * mid, ty, tp)
            }
        }
    }

    private fun drawWatermark(canvas: Canvas, p: Project, width: Int, height: Int) {
        val w = p.watermark
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            alpha = (w.opacity * 255).toInt()
            textSize = height * 0.03f
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
            setShadowLayer(4f, 0f, 1f, 0x88000000.toInt())
        }
        val image = w.imageAssetId?.let { p.asset(it) }?.let { loadBitmap(it.uri) }
        val cx = (w.x + 1f) / 2f * width
        val cy = (1f - w.y) / 2f * height
        if (image != null) {
            val h = height * 0.06f
            val k = h / image.height
            val pp = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = (w.opacity * 255).toInt() }
            canvas.drawBitmap(image, null, RectF(cx - image.width * k / 2, cy - h / 2, cx + image.width * k / 2, cy + h / 2), pp)
        } else {
            canvas.drawText(w.text, cx, cy, tp)
        }
    }
}
