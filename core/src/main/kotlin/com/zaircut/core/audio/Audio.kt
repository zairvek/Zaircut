package com.zaircut.core.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Local (offline) audio analysis: beats, waveforms and gain envelopes. No network needed. */
object BeatDetector {

    data class Result(val bpm: Float, val beatsUs: List<Long>, val onsetsUs: List<Long>, val strongBeatsUs: List<Long>)

    private const val WINDOW = 1024
    private const val HOP = 512

    /**
     * Detects onsets with spectral flux and estimates tempo by autocorrelation of the onset envelope.
     * [samples] is mono PCM in [-1, 1].
     */
    fun detect(samples: FloatArray, sampleRate: Int, sensitivity: Float = 0.5f): Result {
        if (samples.size < WINDOW * 4 || sampleRate <= 0) return Result(0f, emptyList(), emptyList(), emptyList())
        val flux = spectralFlux(samples)
        val hopUs = HOP * 1_000_000.0 / sampleRate

        // Adaptive threshold: local mean + k * local std.
        val k = 1.6f - sensitivity.coerceIn(0f, 1f) * 1.2f
        val w = 16
        val onsets = ArrayList<Long>()
        var lastIdx = -1000
        val minGap = (0.12 * 1_000_000 / hopUs).toInt().coerceAtLeast(1)
        for (i in flux.indices) {
            val from = max(0, i - w)
            val to = min(flux.size - 1, i + w)
            var sum = 0f
            for (j in from..to) sum += flux[j]
            val mean = sum / (to - from + 1)
            var v = 0f
            for (j in from..to) v += (flux[j] - mean) * (flux[j] - mean)
            val std = sqrt(v / (to - from + 1))
            val isPeak = flux[i] > mean + k * std &&
                (i == 0 || flux[i] >= flux[i - 1]) && (i == flux.size - 1 || flux[i] >= flux[i + 1])
            if (isPeak && i - lastIdx >= minGap) {
                onsets.add((i * hopUs).toLong())
                lastIdx = i
            }
        }

        val bpm = estimateTempo(flux, hopUs)
        val beats = if (bpm > 0f) beatGrid(flux, hopUs, bpm, samples.size * 1_000_000L / sampleRate) else onsets
        val strong = beats.filterIndexed { i, _ -> i % 4 == 0 }
        return Result(bpm, beats, onsets, strong)
    }

    internal fun spectralFlux(samples: FloatArray): FloatArray {
        val frames = (samples.size - WINDOW) / HOP + 1
        val flux = FloatArray(frames)
        val window = FloatArray(WINDOW) { (0.5 - 0.5 * cos(2 * PI * it / (WINDOW - 1))).toFloat() }
        var prev = FloatArray(WINDOW / 2)
        val re = FloatArray(WINDOW)
        val im = FloatArray(WINDOW)
        for (f in 0 until frames) {
            val off = f * HOP
            for (i in 0 until WINDOW) {
                re[i] = samples[off + i] * window[i]
                im[i] = 0f
            }
            fft(re, im)
            val mag = FloatArray(WINDOW / 2)
            var sum = 0f
            for (i in 0 until WINDOW / 2) {
                mag[i] = kotlin.math.ln(1f + 10f * sqrt(re[i] * re[i] + im[i] * im[i]))
                val d = mag[i] - prev[i]
                if (d > 0) sum += d
            }
            flux[f] = sum
            prev = mag
        }
        return flux
    }

    /** In-place iterative radix-2 FFT. Size must be a power of two. */
    fun fft(re: FloatArray, im: FloatArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        var len = 2
        while (len <= n) {
            val ang = -2 * PI / len
            val wr = cos(ang).toFloat()
            val wi = sin(ang).toFloat()
            var i = 0
            while (i < n) {
                var cr = 1f
                var ci = 0f
                for (k in 0 until len / 2) {
                    val ur = re[i + k]
                    val ui = im[i + k]
                    val vr = re[i + k + len / 2] * cr - im[i + k + len / 2] * ci
                    val vi = re[i + k + len / 2] * ci + im[i + k + len / 2] * cr
                    re[i + k] = ur + vr
                    im[i + k] = ui + vi
                    re[i + k + len / 2] = ur - vr
                    im[i + k + len / 2] = ui - vi
                    val nr = cr * wr - ci * wi
                    ci = cr * wi + ci * wr
                    cr = nr
                }
                i += len
            }
            len = len shl 1
        }
    }

    internal fun estimateTempo(flux: FloatArray, hopUs: Double): Float {
        val minLag = (60.0 / 200.0 * 1_000_000 / hopUs).toInt().coerceAtLeast(1)
        val maxLag = (60.0 / 60.0 * 1_000_000 / hopUs).toInt()
        if (flux.size <= maxLag * 2) return 0f
        val mean = flux.average().toFloat()
        val x = FloatArray(flux.size) { flux[it] - mean }
        val ac = DoubleArray(maxLag + 1)
        for (lag in 1..maxLag) {
            var s = 0.0
            for (i in 0 until x.size - lag) s += x[i] * x[i + lag]
            ac[lag] = s / (x.size - lag)
        }
        // Energy around a lag: the beat period rarely falls on an integer frame, so the correlation
        // peak is spread over neighbouring lags. Summing them makes all candidates comparable.
        fun acAround(lag: Int): Double {
            var m = 0.0
            for (l in (lag - 1).coerceAtLeast(1)..(lag + 1).coerceAtMost(maxLag)) m += max(0.0, ac[l])
            return m
        }
        var bestLag = 0
        var best = 0.0
        for (lag in minLag..maxLag) {
            // Mild preference for 90-140 BPM, where most music sits.
            val bpm = 60.0 * 1_000_000 / (lag * hopUs)
            val weight = if (bpm in 90.0..140.0) 1.1 else 1.0
            val v = acAround(lag) * weight
            if (v > best && ac[lag] >= ac[(lag - 1).coerceAtLeast(1)] && ac[lag] >= ac[(lag + 1).coerceAtMost(maxLag)]) {
                best = v
                bestLag = lag
            }
        }
        if (bestLag == 0 || best <= 0.0) return 0f
        // Octave correction: periodic signals correlate equally at 2x the period, so prefer the
        // shortest period that is almost as strong (avoids reporting half the real tempo).
        var lag = bestLag
        while (true) {
            val half = (lag + 1) / 2
            if (half < minLag) break
            val candidate = listOf(half - 1, half, half + 1).filter { it in minLag..maxLag }.maxByOrNull { ac[it] } ?: break
            if (acAround(candidate) >= 0.6 * acAround(lag)) lag = candidate else break
        }
        // Refine to sub-frame precision with a parabolic fit.
        val refined = if (lag in 2 until maxLag) {
            val a = ac[lag - 1]; val b = ac[lag]; val c = ac[lag + 1]
            val den = a - 2 * b + c
            if (den != 0.0) lag + 0.5 * (a - c) / den else lag.toDouble()
        } else lag.toDouble()
        return (60.0 * 1_000_000 / (refined * hopUs)).toFloat()
    }

    /** Places a beat grid at [bpm] with the phase that best matches the onset envelope. */
    internal fun beatGrid(flux: FloatArray, hopUs: Double, bpm: Float, totalUs: Long): List<Long> {
        val periodFrames = 60.0 * 1_000_000 / bpm / hopUs
        var bestPhase = 0.0
        var bestScore = -1.0
        val steps = periodFrames.toInt().coerceAtLeast(1)
        for (p in 0 until steps) {
            var score = 0.0
            var t = p.toDouble()
            while (t < flux.size) {
                score += flux[t.toInt()]
                t += periodFrames
            }
            if (score > bestScore) {
                bestScore = score
                bestPhase = p.toDouble()
            }
        }
        val beats = ArrayList<Long>()
        var t = bestPhase
        while (t * hopUs < totalUs) {
            beats.add((t * hopUs).toLong())
            t += periodFrames
        }
        return beats
    }
}

object Waveform {
    /** Downsamples PCM to [buckets] peak values in [0, 1]. */
    fun peaks(samples: FloatArray, buckets: Int): FloatArray {
        if (buckets <= 0 || samples.isEmpty()) return FloatArray(0)
        val out = FloatArray(buckets)
        val per = samples.size.toDouble() / buckets
        for (b in 0 until buckets) {
            val from = (b * per).toInt()
            val to = min(samples.size, ((b + 1) * per).toInt().coerceAtLeast(from + 1))
            var m = 0f
            for (i in from until to) m = max(m, abs(samples[i]))
            out[b] = m.coerceIn(0f, 1f)
        }
        return out
    }

    fun rms(samples: FloatArray, from: Int, to: Int): Float {
        var s = 0.0
        val a = from.coerceAtLeast(0)
        val b = to.coerceAtMost(samples.size)
        if (b <= a) return 0f
        for (i in a until b) s += samples[i] * samples[i]
        return sqrt(s / (b - a)).toFloat()
    }

    /** Peak normalization gain so the loudest sample reaches [targetPeak]. */
    fun normalizationGain(samples: FloatArray, targetPeak: Float = 0.95f): Float {
        var peak = 0f
        for (v in samples) peak = max(peak, abs(v))
        return if (peak <= 1e-6f) 1f else (targetPeak / peak)
    }
}

/**
 * Gain envelope for a clip: volume x fade-in x fade-out x ducking. Times are relative to the clip
 * start on the timeline. Used by the render engine (Media3 GainProcessor) and the waveform UI.
 */
class GainEnvelope(
    private val volume: Float,
    private val durationUs: Long,
    private val fadeInUs: Long,
    private val fadeOutUs: Long,
    /** Ducking intervals relative to clip start. */
    private val duckRanges: List<LongRange> = emptyList(),
    private val duckGain: Float = 1f,
    private val attackUs: Long = 250_000L,
    private val releaseUs: Long = 500_000L,
) {
    fun gainAt(relUs: Long): Float {
        var g = volume
        if (fadeInUs > 0 && relUs < fadeInUs) g *= (relUs.toFloat() / fadeInUs).coerceIn(0f, 1f)
        if (fadeOutUs > 0 && relUs > durationUs - fadeOutUs) g *= ((durationUs - relUs).toFloat() / fadeOutUs).coerceIn(0f, 1f)
        if (duckRanges.isNotEmpty() && duckGain < 1f) g *= duckFactor(relUs)
        return g.coerceAtLeast(0f)
    }

    private fun duckFactor(t: Long): Float {
        var f = 1f
        for (r in duckRanges) {
            val a = r.first
            val b = r.last
            val v = when {
                t in a..b -> duckGain
                t < a && t >= a - attackUs -> 1f - (1f - duckGain) * (1f - (a - t).toFloat() / attackUs)
                t > b && t <= b + releaseUs -> duckGain + (1f - duckGain) * ((t - b).toFloat() / releaseUs)
                else -> 1f
            }
            f = min(f, v)
        }
        return f
    }

    /**
     * If the gain is exactly 1 at [relUs], returns the exclusive end of that unity region
     * ([Long.MAX_VALUE] = until the end of the clip); otherwise null. Media3's GainProcessor
     * requires this boundary whenever the gain is 1.
     */
    fun unityUntilUs(relUs: Long): Long? {
        if (gainAt(relUs) != 1f) return null
        var end = Long.MAX_VALUE
        if (fadeInUs > 0 && relUs < fadeInUs) return null
        if (fadeOutUs > 0) end = minOf(end, durationUs - fadeOutUs)
        if (duckGain < 1f) {
            for (r in duckRanges) {
                val start = r.first - attackUs
                if (start > relUs) end = minOf(end, start)
            }
        }
        return if (end <= relUs) null else end
    }

    val isUnity: Boolean get() = volume == 1f && fadeInUs == 0L && fadeOutUs == 0L && (duckRanges.isEmpty() || duckGain >= 1f)

    companion object {
        /** Merges voice activity ranges that are closer than [gapUs]. */
        fun mergeRanges(ranges: List<LongRange>, gapUs: Long = 300_000L): List<LongRange> {
            val sorted = ranges.sortedBy { it.first }
            val out = ArrayList<LongRange>()
            for (r in sorted) {
                val last = out.lastOrNull()
                if (last != null && r.first <= last.last + gapUs) out[out.size - 1] = last.first..max(last.last, r.last)
                else out.add(r)
            }
            return out
        }
    }
}

/** Simple voice-activity detection by RMS energy, used to drive automatic ducking from a voice track. */
object VoiceActivity {
    fun detect(samples: FloatArray, sampleRate: Int, thresholdDb: Float = -38f, frameMs: Int = 30): List<LongRange> {
        val frame = (sampleRate * frameMs / 1000).coerceAtLeast(1)
        val thr = Math.pow(10.0, thresholdDb / 20.0).toFloat()
        val ranges = ArrayList<LongRange>()
        var start = -1L
        var i = 0
        while (i < samples.size) {
            val rms = Waveform.rms(samples, i, i + frame)
            val tUs = i * 1_000_000L / sampleRate
            if (rms >= thr && start < 0) start = tUs
            if (rms < thr && start >= 0) {
                ranges.add(start..tUs)
                start = -1
            }
            i += frame
        }
        if (start >= 0) ranges.add(start..(samples.size * 1_000_000L / sampleRate))
        return GainEnvelope.mergeRanges(ranges)
    }
}
