package com.zaircut.core.color

import com.zaircut.core.model.ColorAdjust
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Color pipeline evaluated on the CPU and baked into a 3D LUT. The render engine uploads the LUT once
 * per clip (Media3 SingleColorLut), so preview and export use exactly the same math and there is no
 * per-frame flicker between frames.
 */
object ColorPipeline {

    data class Rgb(val r: Float, val g: Float, val b: Float)

    fun luma(r: Float, g: Float, b: Float) = 0.2126f * r + 0.7152f * g + 0.0722f * b

    private fun smoothstep(e0: Float, e1: Float, x: Float): Float {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** Applies slider adjustments (all in [-100, 100]) to a linear-ish sRGB triple in [0, 1]. */
    fun adjust(c: Rgb, a: ColorAdjust): Rgb {
        var r = c.r
        var g = c.g
        var b = c.b
        if (a.exposure != 0f) {
            val m = 2f.pow(a.exposure / 100f * 2f)
            r *= m; g *= m; b *= m
        }
        if (a.temperature != 0f || a.tint != 0f) {
            val t = a.temperature / 100f
            r *= 1f + 0.18f * t
            b *= 1f - 0.18f * t
            g *= 1f - 0.12f * (a.tint / 100f)
        }
        if (a.brightness != 0f) {
            val d = a.brightness / 100f * 0.25f
            r += d; g += d; b += d
        }
        if (a.contrast != 0f) {
            val k = 1f + a.contrast / 100f
            r = (r - 0.5f) * k + 0.5f
            g = (g - 0.5f) * k + 0.5f
            b = (b - 0.5f) * k + 0.5f
        }
        if (a.highlights != 0f || a.shadows != 0f) {
            val l = luma(r, g, b).coerceIn(0f, 1f)
            val d = a.shadows / 100f * 0.3f * (1f - smoothstep(0f, 0.55f, l)) +
                a.highlights / 100f * 0.3f * smoothstep(0.45f, 1f, l)
            r += d; g += d; b += d
        }
        if (a.saturation != 0f || a.vibrance != 0f) {
            val l = luma(r, g, b)
            val sat = max(r, max(g, b)) - min(r, min(g, b))
            val k = 1f + a.saturation / 100f + a.vibrance / 100f * (1f - sat.coerceIn(0f, 1f))
            r = l + (r - l) * k
            g = l + (g - l) * k
            b = l + (b - l) * k
        }
        if (a.hue != 0f) {
            val rot = rotateHue(Rgb(r, g, b), a.hue / 100f * 180f)
            r = rot.r; g = rot.g; b = rot.b
        }
        return Rgb(r.coerceIn(0f, 1f), g.coerceIn(0f, 1f), b.coerceIn(0f, 1f))
    }

    /** Hue rotation in YIQ space. */
    fun rotateHue(c: Rgb, degrees: Float): Rgb {
        val y = 0.299f * c.r + 0.587f * c.g + 0.114f * c.b
        val i = 0.596f * c.r - 0.274f * c.g - 0.322f * c.b
        val q = 0.211f * c.r - 0.523f * c.g + 0.312f * c.b
        val h = degrees * PI.toFloat() / 180f
        val ci = i * cos(h) - q * sin(h)
        val cq = i * sin(h) + q * cos(h)
        return Rgb(y + 0.956f * ci + 0.621f * cq, y - 0.272f * ci - 0.647f * cq, y - 1.106f * ci + 1.703f * cq)
    }

    fun mix(a: Rgb, b: Rgb, f: Float) = Rgb(a.r + (b.r - a.r) * f, a.g + (b.g - a.g) * f, a.b + (b.b - a.b) * f)

    /**
     * Full per-color function: sliders -> filter preset (with intensity) -> external LUT (with intensity)
     * -> optional palette transfer.
     */
    fun function(a: ColorAdjust, external: CubeLut? = null, transfer: PaletteTransfer? = null): (Rgb) -> Rgb {
        val filter = a.filterId?.let { Filters.byId(it) }
        return { input ->
            var c = adjust(input, a.copy(filterId = null, lutAssetId = null))
            if (filter != null) c = mix(c, adjust(c, filter.adjust), a.filterIntensity.coerceIn(0f, 1f))
            if (external != null) c = mix(c, external.sample(c), a.lutIntensity.coerceIn(0f, 1f))
            if (transfer != null) c = transfer.apply(c)
            c
        }
    }

    /** Bakes [f] into a cube indexed [r][g][b] with ARGB_8888 colors, as expected by Media3 SingleColorLut. */
    fun bake(f: (Rgb) -> Rgb, size: Int = 33): Array<Array<IntArray>> {
        val n = size.coerceIn(2, 64)
        return Array(n) { ri ->
            Array(n) { gi ->
                IntArray(n) { bi ->
                    val out = f(Rgb(ri / (n - 1f), gi / (n - 1f), bi / (n - 1f)))
                    argb(out)
                }
            }
        }
    }

    fun argb(c: Rgb): Int {
        val r = (c.r.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        val g = (c.g.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        val b = (c.b.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun fromArgb(c: Int) = Rgb(((c shr 16) and 0xFF) / 255f, ((c shr 8) and 0xFF) / 255f, (c and 0xFF) / 255f)
}

/** A 3D LUT loaded from an Adobe/Resolve .cube file. Trilinear sampling. */
class CubeLut(val size: Int, private val data: FloatArray, val title: String = "") {

    private fun at(r: Int, g: Int, b: Int, ch: Int): Float = data[((b * size + g) * size + r) * 3 + ch]

    fun sample(c: ColorPipeline.Rgb): ColorPipeline.Rgb {
        val n1 = size - 1
        val fr = c.r.coerceIn(0f, 1f) * n1
        val fg = c.g.coerceIn(0f, 1f) * n1
        val fb = c.b.coerceIn(0f, 1f) * n1
        val r0 = fr.toInt().coerceAtMost(n1 - 1).coerceAtLeast(0)
        val g0 = fg.toInt().coerceAtMost(n1 - 1).coerceAtLeast(0)
        val b0 = fb.toInt().coerceAtMost(n1 - 1).coerceAtLeast(0)
        val dr = fr - r0
        val dg = fg - g0
        val db = fb - b0
        val out = FloatArray(3)
        for (ch in 0..2) {
            val c00 = at(r0, g0, b0, ch) * (1 - dr) + at(r0 + 1, g0, b0, ch) * dr
            val c10 = at(r0, g0 + 1, b0, ch) * (1 - dr) + at(r0 + 1, g0 + 1, b0, ch) * dr
            val c01 = at(r0, g0, b0 + 1, ch) * (1 - dr) + at(r0 + 1, g0, b0 + 1, ch) * dr
            val c11 = at(r0, g0 + 1, b0 + 1, ch) * (1 - dr) + at(r0 + 1, g0 + 1, b0 + 1, ch) * dr
            val c0 = c00 * (1 - dg) + c10 * dg
            val c1 = c01 * (1 - dg) + c11 * dg
            out[ch] = c0 * (1 - db) + c1 * db
        }
        return ColorPipeline.Rgb(out[0], out[1], out[2])
    }

    companion object {
        /** Parses a 3D .cube file (LUT_3D_SIZE). Domain other than [0,1] is rescaled. */
        fun parse(text: String): CubeLut {
            var size = 0
            var title = ""
            var dMin = floatArrayOf(0f, 0f, 0f)
            var dMax = floatArrayOf(1f, 1f, 1f)
            val values = ArrayList<Float>()
            for (raw in text.lineSequence()) {
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                val parts = line.split(Regex("\\s+"))
                when (parts[0].uppercase()) {
                    "TITLE" -> title = line.substringAfter("TITLE").trim().trim('"')
                    "LUT_3D_SIZE" -> size = parts[1].toInt()
                    "LUT_1D_SIZE" -> throw IllegalArgumentException("1D LUTs are not supported")
                    "DOMAIN_MIN" -> dMin = floatArrayOf(parts[1].toFloat(), parts[2].toFloat(), parts[3].toFloat())
                    "DOMAIN_MAX" -> dMax = floatArrayOf(parts[1].toFloat(), parts[2].toFloat(), parts[3].toFloat())
                    else -> if (parts.size >= 3 && parts[0].toFloatOrNull() != null) {
                        for (i in 0..2) values.add((parts[i].toFloat() - dMin[i]) / (dMax[i] - dMin[i]))
                    }
                }
            }
            require(size in 2..256) { "Missing or invalid LUT_3D_SIZE" }
            require(values.size == size * size * size * 3) { "Expected ${size * size * size} entries, found ${values.size / 3}" }
            return CubeLut(size, values.toFloatArray(), title)
        }

        fun identity(size: Int): CubeLut {
            val d = FloatArray(size * size * size * 3)
            var i = 0
            for (b in 0 until size) for (g in 0 until size) for (r in 0 until size) {
                d[i++] = r / (size - 1f); d[i++] = g / (size - 1f); d[i++] = b / (size - 1f)
            }
            return CubeLut(size, d, "identity")
        }
    }
}

/**
 * "Transfer a palette from an image": matches mean and standard deviation of each channel in a
 * luma/chroma space (Reinhard-style color transfer), blended by [strength].
 */
class PaletteTransfer(private val src: Stats, private val ref: Stats, private val strength: Float) {

    data class Stats(val mean: FloatArray, val std: FloatArray)

    fun apply(c: ColorPipeline.Rgb): ColorPipeline.Rgb {
        val v = toYcc(c)
        val out = FloatArray(3) { i ->
            val s = if (src.std[i] < 1e-4f) 1f else ref.std[i] / src.std[i]
            (v[i] - src.mean[i]) * s.coerceIn(0.25f, 4f) + ref.mean[i]
        }
        val mapped = fromYcc(out)
        return ColorPipeline.mix(c, mapped, strength.coerceIn(0f, 1f)).let {
            ColorPipeline.Rgb(it.r.coerceIn(0f, 1f), it.g.coerceIn(0f, 1f), it.b.coerceIn(0f, 1f))
        }
    }

    companion object {
        fun toYcc(c: ColorPipeline.Rgb) = floatArrayOf(
            0.299f * c.r + 0.587f * c.g + 0.114f * c.b,
            -0.168736f * c.r - 0.331264f * c.g + 0.5f * c.b,
            0.5f * c.r - 0.418688f * c.g - 0.081312f * c.b,
        )

        fun fromYcc(v: FloatArray) = ColorPipeline.Rgb(
            v[0] + 1.402f * v[2],
            v[0] - 0.344136f * v[1] - 0.714136f * v[2],
            v[0] + 1.772f * v[1],
        )

        /** Statistics over ARGB pixels (e.g. a downscaled frame). */
        fun stats(pixels: IntArray): Stats {
            val n = pixels.size.coerceAtLeast(1)
            val sum = DoubleArray(3)
            val sq = DoubleArray(3)
            for (p in pixels) {
                val v = toYcc(ColorPipeline.fromArgb(p))
                for (i in 0..2) {
                    sum[i] += v[i]
                    sq[i] += v[i] * v[i]
                }
            }
            val mean = FloatArray(3) { (sum[it] / n).toFloat() }
            val std = FloatArray(3) { sqrt(max(0.0, sq[it] / n - (sum[it] / n) * (sum[it] / n))).toFloat() }
            return Stats(mean, std)
        }

        /** Dominant colors by k-means (for showing the extracted palette). */
        fun dominantColors(pixels: IntArray, k: Int = 5, iterations: Int = 8): List<Int> {
            if (pixels.isEmpty()) return emptyList()
            val pts = pixels.map { ColorPipeline.fromArgb(it) }
            val centers = MutableList(k) { pts[(it * pts.size / k).coerceAtMost(pts.size - 1)] }
            repeat(iterations) {
                val sums = Array(k) { FloatArray(4) }
                for (p in pts) {
                    var best = 0
                    var bd = Float.MAX_VALUE
                    for (c in 0 until k) {
                        val d = (p.r - centers[c].r).let { it * it } + (p.g - centers[c].g).let { it * it } + (p.b - centers[c].b).let { it * it }
                        if (d < bd) { bd = d; best = c }
                    }
                    sums[best][0] += p.r; sums[best][1] += p.g; sums[best][2] += p.b; sums[best][3] += 1f
                }
                for (c in 0 until k) if (sums[c][3] > 0) centers[c] = ColorPipeline.Rgb(sums[c][0] / sums[c][3], sums[c][1] / sums[c][3], sums[c][2] / sums[c][3])
            }
            return centers.map { ColorPipeline.argb(it) }
        }
    }
}

/** Own filter presets grouped by category. Each is a set of slider values. */
object Filters {
    data class Filter(val id: String, val nameEs: String, val nameEn: String, val category: String, val adjust: ColorAdjust)

    val ALL: List<Filter> = listOf(
        Filter("warm_sun", "Sol cálido", "Warm sun", "Vida", ColorAdjust(temperature = 35f, saturation = 12f, contrast = 8f)),
        Filter("cool_air", "Aire frío", "Cool air", "Vida", ColorAdjust(temperature = -35f, tint = 5f, contrast = 6f)),
        Filter("vivid", "Vívido", "Vivid", "Vida", ColorAdjust(saturation = 25f, vibrance = 25f, contrast = 12f)),
        Filter("fade", "Desvaído", "Faded", "Cine", ColorAdjust(contrast = -25f, brightness = 6f, saturation = -15f, shadows = 20f)),
        Filter("teal_orange", "Cian y naranja", "Teal & orange", "Cine", ColorAdjust(temperature = 12f, contrast = 18f, saturation = 10f, hue = -3f, shadows = -8f)),
        Filter("noir", "Noir", "Noir", "Blanco y negro", ColorAdjust(saturation = -100f, contrast = 30f, shadows = -10f)),
        Filter("silver", "Plata", "Silver", "Blanco y negro", ColorAdjust(saturation = -100f, contrast = -5f, brightness = 8f)),
        Filter("retro", "Retro", "Retro", "Retro", ColorAdjust(temperature = 25f, tint = -10f, saturation = -20f, contrast = -10f, shadows = 15f)),
        Filter("polaroid", "Instantánea", "Instant", "Retro", ColorAdjust(temperature = 15f, contrast = -12f, highlights = -15f, saturation = -8f)),
        Filter("food", "Comida", "Food", "Comida", ColorAdjust(temperature = 18f, saturation = 20f, exposure = 6f)),
        Filter("night", "Noche neón", "Neon night", "Gaming", ColorAdjust(temperature = -20f, tint = 25f, saturation = 30f, contrast = 20f)),
        Filter("travel", "Viaje", "Travel", "Viajes", ColorAdjust(vibrance = 35f, contrast = 10f, highlights = -12f, shadows = 10f)),
    )

    val CATEGORIES: List<String> get() = ALL.map { it.category }.distinct()

    fun byId(id: String): Filter? = ALL.firstOrNull { it.id == id }

    /**
     * "Auto" correction: stretches luma range and neutralizes the average cast, from frame statistics,
     * scaled by [intensity] in [0, 1].
     */
    fun autoCorrect(pixels: IntArray, intensity: Float): ColorAdjust {
        if (pixels.isEmpty()) return ColorAdjust()
        val lumas = FloatArray(pixels.size)
        var rs = 0.0
        var gs = 0.0
        var bs = 0.0
        for (i in pixels.indices) {
            val c = ColorPipeline.fromArgb(pixels[i])
            lumas[i] = ColorPipeline.luma(c.r, c.g, c.b)
            rs += c.r; gs += c.g; bs += c.b
        }
        lumas.sort()
        val lo = lumas[(lumas.size * 0.02).toInt()]
        val hi = lumas[(lumas.size * 0.98).toInt().coerceAtMost(lumas.size - 1)]
        val mid = lumas[lumas.size / 2]
        val n = pixels.size
        val warmth = ((bs - rs) / n).toFloat()
        val k = intensity.coerceIn(0f, 1f)
        val range = (hi - lo).coerceAtLeast(0.05f)
        return ColorAdjust(
            contrast = ((1f / range - 1f) * 40f).coerceIn(-30f, 50f) * k,
            exposure = ((0.5f - mid) * 120f).coerceIn(-50f, 50f) * k,
            temperature = (warmth * 150f).coerceIn(-40f, 40f) * k,
        )
    }
}

/** Writes any color function as a standard 3D .cube file (R fastest, then G, then B). */
object CubeWriter {
    fun write(f: (ColorPipeline.Rgb) -> ColorPipeline.Rgb, size: Int = 33, title: String = "ZairCut"): String {
        val sb = StringBuilder()
        sb.append("TITLE \"").append(title.replace("\"", "")).append("\"\n")
        sb.append("LUT_3D_SIZE ").append(size).append('\n')
        for (b in 0 until size) for (g in 0 until size) for (r in 0 until size) {
            val o = f(ColorPipeline.Rgb(r / (size - 1f), g / (size - 1f), b / (size - 1f)))
            sb.append(String.format(java.util.Locale.US, "%.6f %.6f %.6f\n", o.r.coerceIn(0f, 1f), o.g.coerceIn(0f, 1f), o.b.coerceIn(0f, 1f)))
        }
        return sb.toString()
    }
}
