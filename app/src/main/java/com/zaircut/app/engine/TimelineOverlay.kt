@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package com.zaircut.app.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RectF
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
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Draws titles, subtitles (incl. word-by-word styles), stickers, the progress bar and the optional
 * watermark into one full-frame bitmap per frame. The same instance type is used in the preview
 * (CompositionPlayer) and the export (Transformer), so both are identical.
 *
 * The bitmap is only redrawn when what is visible changes; static titles cost one upload.
 */
class TimelineOverlay(
    private val context: Context,
    private val project: Project,
    private val width: Int,
    private val height: Int,
    private val showWatermark: Boolean,
) : BitmapOverlay() {

    private val bitmap: Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(bitmap)
    private var lastKey: String? = null
    private val textTracks = project.tracks.filter { it.kind == TrackKind.TEXT && !it.hidden }.asReversed()
    private val chapters = project.markers.filter { it.kind == MarkerKind.CHAPTER }.sortedBy { it.timeUs }
    private val totalUs = project.durationUs.coerceAtLeast(1L)

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val t = presentationTimeUs
        val key = renderKey(t)
        if (key != lastKey) {
            canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            draw(canvas, t)
            lastKey = key
        }
        return bitmap
    }

    private fun active(t: Long): List<Clip> = textTracks.mapNotNull { tr -> tr.clips.firstOrNull { it.contains(t) } }

    private fun renderKey(t: Long): String {
        val sb = StringBuilder()
        for (c in active(t)) {
            sb.append(c.id)
            val animated = c.keyframes.isNotEmpty() || c.animation.inType.ordinal != 0 || c.animation.outType.ordinal != 0 ||
                c.animation.loop.ordinal != 0 || (c.text?.dynamicMode ?: DynamicCaptionMode.NONE) != DynamicCaptionMode.NONE
            if (animated) sb.append('@').append((t - c.startUs) / 16_000L)
            sb.append(';')
        }
        if (project.progressBar.enabled) sb.append("pb").append(t * width / totalUs)
        return sb.toString()
    }

    fun draw(canvas: Canvas, t: Long) {
        for (clip in active(t)) {
            when (clip.kind) {
                ClipKind.TEXT -> clip.text?.let { drawText(canvas, clip, it, t) }
                ClipKind.STICKER -> drawSticker(canvas, clip, t)
                else -> Unit
            }
        }
        if (project.progressBar.enabled) drawProgress(canvas, t)
        if (showWatermark && project.watermark.enabled) drawWatermark(canvas)
    }

    // ------------------------------------------------------------------ text

    private fun typeface(content: TextContent): Typeface {
        val s = content.style
        val style = when {
            s.bold && s.italic -> Typeface.BOLD_ITALIC
            s.bold -> Typeface.BOLD
            s.italic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        val custom = s.fontAssetId?.let { id -> project.asset(id)?.uri }?.let { loadFont(it) }
        return Typeface.create(custom ?: Typeface.create(s.fontFamily, Typeface.NORMAL), style)
    }

    private fun loadFont(uri: String): Typeface? = fonts[uri] ?: try {
        val file = if (uri.startsWith("file:")) File(Uri.parse(uri).path!!) else null
        (if (file != null) Typeface.createFromFile(file) else null)?.also { fonts[uri] = it }
    } catch (e: Exception) {
        null
    }

    private fun drawText(canvas: Canvas, clip: Clip, content: TextContent, t: Long) {
        val rel = t - clip.startUs
        val tr = Keyframes.evaluate(clip.keyframes, rel, clip.transform)
        val anim = Keyframes.animState(clip.animation, rel, clip.durationUs)
        val alpha = (tr.opacity * anim.alphaMul).coerceIn(0f, 1f)
        if (alpha <= 0.003f) return
        val s = content.style
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = typeface(content)
            textSize = (s.size * height).coerceAtLeast(6f)
            color = s.color
            letterSpacing = s.letterSpacing
            if (s.shadowRadius > 0f) setShadowLayer(s.shadowRadius * height / 400f, 0f, s.shadowRadius * height / 800f, s.shadowColor)
        }
        val (text, spans) = buildText(content, rel, anim.reveal)
        if (text.isEmpty()) return
        val maxW = (s.maxWidth * width).toInt().coerceAtLeast(10)
        val align = when (s.align) {
            TextAlign.LEFT -> Layout.Alignment.ALIGN_NORMAL
            TextAlign.CENTER -> Layout.Alignment.ALIGN_CENTER
            TextAlign.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
        }
        val fill = StaticLayout.Builder.obtain(spans, 0, spans.length, paint, maxW).setAlignment(align)
            .setLineSpacing(0f, s.lineSpacing).setIncludePad(false).build()
        val layoutW = (0 until fill.lineCount).maxOfOrNull { fill.getLineWidth(it) }?.toInt()?.coerceAtLeast(1) ?: 1

        canvas.save()
        val cx = (tr.x + anim.dx + 1f) / 2f * width
        val cy = (1f - (tr.y + anim.dy)) / 2f * height
        canvas.translate(cx, cy)
        canvas.rotate(tr.rotation + anim.rotationAdd)
        val sc = tr.scale * anim.scaleMul
        canvas.scale(sc, sc)
        canvas.translate(-maxW / 2f, -fill.height / 2f)
        val layer = canvas.saveLayerAlpha(RectF(-maxW.toFloat(), -fill.height.toFloat(), maxW * 2f, fill.height * 2f), (alpha * 255).toInt())

        if (Color.alpha(s.backgroundColor) > 0) {
            val pad = paint.textSize * 0.3f
            val left = when (s.align) {
                TextAlign.LEFT -> 0f
                TextAlign.CENTER -> (maxW - layoutW) / 2f
                TextAlign.RIGHT -> (maxW - layoutW).toFloat()
            }
            val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = s.backgroundColor }
            canvas.drawRoundRect(RectF(left - pad, -pad * 0.6f, left + layoutW + pad, fill.height + pad * 0.6f), pad, pad, bg)
        }
        if (s.strokeWidth > 0f) {
            val strokePaint = TextPaint(paint).apply {
                style = Paint.Style.STROKE
                strokeWidth = s.strokeWidth * paint.textSize / 10f
                strokeJoin = Paint.Join.ROUND
                color = s.strokeColor
            }
            val strokeLayout = StaticLayout.Builder.obtain(text, 0, text.length, strokePaint, maxW).setAlignment(align)
                .setLineSpacing(0f, s.lineSpacing).setIncludePad(false).build()
            strokeLayout.draw(canvas)
        }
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

    private fun drawSticker(canvas: Canvas, clip: Clip, t: Long) {
        val rel = t - clip.startUs
        val tr = Keyframes.evaluate(clip.keyframes, rel, clip.transform)
        val anim = Keyframes.animState(clip.animation, rel, clip.durationUs)
        val alpha = (tr.opacity * anim.alphaMul).coerceIn(0f, 1f)
        if (alpha <= 0.003f) return
        val sizePx = height * tr.scale * anim.scaleMul
        canvas.save()
        canvas.translate((tr.x + anim.dx + 1f) / 2f * width, (1f - (tr.y + anim.dy)) / 2f * height)
        canvas.rotate(tr.rotation + anim.rotationAdd)
        val image = clip.assetId?.let { project.asset(it) }?.let { loadBitmap(it.uri) }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { this.alpha = (alpha * 255).toInt() }
        if (image != null) {
            val k = sizePx / maxOf(image.width, image.height)
            val w = image.width * k
            val h = image.height * k
            canvas.drawBitmap(image, null, RectF(-w / 2, -h / 2, w / 2, h / 2), paint)
        } else {
            val glyph = clip.sticker
            if (!glyph.isNullOrEmpty()) {
                paint.textSize = sizePx * 0.8f
                paint.textAlign = Paint.Align.CENTER
                val fm = paint.fontMetrics
                canvas.drawText(glyph, 0f, -(fm.ascent + fm.descent) / 2f, paint)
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

    private fun drawProgress(canvas: Canvas, t: Long) {
        val pb = project.progressBar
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
            }
            val ty = if (pb.position == ProgressPosition.TOP) y + th + tp.textSize * 1.2f else y - tp.textSize * 0.5f
            val bounds = chapters.map { it.timeUs } + listOf(totalUs)
            chapters.forEachIndexed { i, m ->
                if (m.label.isBlank()) return@forEachIndexed
                val mid = (m.timeUs + bounds[i + 1]) / 2f / totalUs
                val label = TextUtilsCompat.ellipsize(m.label, tp, usable * (bounds[i + 1] - m.timeUs) / totalUs)
                tp.textAlign = Paint.Align.CENTER
                canvas.drawText(label, side + usable * mid, ty, tp)
            }
        }
    }

    private fun drawWatermark(canvas: Canvas) {
        val w = project.watermark
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            alpha = (w.opacity * 255).toInt()
            textSize = height * 0.03f
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
            setShadowLayer(4f, 0f, 1f, 0x88000000.toInt())
        }
        val image = w.imageAssetId?.let { project.asset(it) }?.let { loadBitmap(it.uri) }
        val cx = (w.x + 1f) / 2f * width
        val cy = (1f - w.y) / 2f * height
        if (image != null) {
            val h = height * 0.06f
            val k = h / image.height
            val p = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = (w.opacity * 255).toInt() }
            canvas.drawBitmap(image, null, RectF(cx - image.width * k / 2, cy - h / 2, cx + image.width * k / 2, cy + h / 2), p)
        } else {
            canvas.drawText(w.text, cx, cy, tp)
        }
    }

    companion object {
        private val fonts = ConcurrentHashMap<String, Typeface>()
        private val bitmaps = ConcurrentHashMap<String, Bitmap>()

        fun clearCaches() {
            fonts.clear()
            bitmaps.clear()
        }
    }
}

private object TextUtilsCompat {
    fun ellipsize(text: String, paint: TextPaint, maxWidth: Float): String =
        android.text.TextUtils.ellipsize(text, paint, maxWidth.coerceAtLeast(1f), android.text.TextUtils.TruncateAt.END).toString()
}
