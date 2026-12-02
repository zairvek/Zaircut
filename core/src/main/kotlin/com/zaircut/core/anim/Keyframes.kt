package com.zaircut.core.anim

import com.zaircut.core.model.Animation
import com.zaircut.core.model.Easing
import com.zaircut.core.model.Keyframe
import com.zaircut.core.model.LoopAnimType
import com.zaircut.core.model.TextAnimType
import com.zaircut.core.model.Transform
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin

/**
 * Keyframe evaluation shared by the editor preview, the timeline UI and the export engine, so the
 * animation is identical in preview and in the exported file.
 */
object Keyframes {

    fun ease(easing: Easing, f: Float): Float {
        val x = f.coerceIn(0f, 1f)
        return when (easing) {
            Easing.LINEAR -> x
            Easing.HOLD -> 0f
            Easing.EASE_IN -> x * x * x
            Easing.EASE_OUT -> 1f - (1f - x) * (1f - x) * (1f - x)
            Easing.EASE_IN_OUT -> if (x < 0.5f) 4f * x * x * x else 1f - ((-2f * x + 2f).let { it * it * it }) / 2f
        }
    }

    fun lerp(a: Float, b: Float, f: Float) = a + (b - a) * f

    fun lerp(a: Transform, b: Transform, f: Float) = Transform(
        x = lerp(a.x, b.x, f),
        y = lerp(a.y, b.y, f),
        scale = lerp(a.scale, b.scale, f),
        rotation = lerp(a.rotation, b.rotation, f),
        opacity = lerp(a.opacity, b.opacity, f),
    )

    /** Transform at [relUs] (time relative to clip start). Without keyframes returns [base]. */
    fun evaluate(keyframes: List<Keyframe>, relUs: Long, base: Transform): Transform {
        if (keyframes.isEmpty()) return base
        val k = keyframes.sortedBy { it.timeUs }
        if (relUs <= k.first().timeUs) return k.first().transform
        if (relUs >= k.last().timeUs) return k.last().transform
        for (i in 1 until k.size) {
            val a = k[i - 1]
            val b = k[i]
            if (relUs <= b.timeUs) {
                val span = (b.timeUs - a.timeUs).coerceAtLeast(1L)
                val f = (relUs - a.timeUs).toFloat() / span
                return lerp(a.transform, b.transform, ease(a.easing, f))
            }
        }
        return k.last().transform
    }

    /** Adds or replaces a keyframe at [relUs] (frames within [toleranceUs] are merged). */
    fun upsert(keyframes: List<Keyframe>, relUs: Long, transform: Transform, easing: Easing = Easing.LINEAR, toleranceUs: Long = 20_000L): List<Keyframe> {
        val rest = keyframes.filter { kotlin.math.abs(it.timeUs - relUs) > toleranceUs }
        return (rest + Keyframe(relUs, transform, easing)).sortedBy { it.timeUs }
    }

    fun remove(keyframes: List<Keyframe>, relUs: Long, toleranceUs: Long = 20_000L): List<Keyframe> =
        keyframes.filter { kotlin.math.abs(it.timeUs - relUs) > toleranceUs }

    fun move(keyframes: List<Keyframe>, fromUs: Long, toUs: Long, toleranceUs: Long = 20_000L): List<Keyframe> {
        val kf = keyframes.firstOrNull { kotlin.math.abs(it.timeUs - fromUs) <= toleranceUs } ?: return keyframes
        return upsert(remove(keyframes, fromUs, toleranceUs), toUs, kf.transform, kf.easing, toleranceUs)
    }

    /** In/out/loop animation state applied on top of the keyframed transform. */
    data class AnimState(
        val dx: Float = 0f,
        val dy: Float = 0f,
        val scaleMul: Float = 1f,
        /** Extra horizontal scale (flip). */
        val scaleXMul: Float = 1f,
        val alphaMul: Float = 1f,
        val rotationAdd: Float = 0f,
        /** Fraction of characters visible (typewriter). */
        val reveal: Float = 1f,
        /** Fraction of the width revealed from the left (wipe). */
        val wipe: Float = 1f,
        /** 0..1 blur amount. */
        val blur: Float = 0f,
        /** 0..1 glitch amount (color split and jitter). */
        val glitch: Float = 0f,
    ) {
        val isIdentity: Boolean
            get() = dx == 0f && dy == 0f && scaleMul == 1f && scaleXMul == 1f && alphaMul == 1f && rotationAdd == 0f &&
                reveal == 1f && wipe == 1f && blur == 0f && glitch == 0f
    }

    fun hasAnimation(anim: Animation): Boolean =
        anim.inType != TextAnimType.NONE || anim.outType != TextAnimType.NONE || anim.loop != LoopAnimType.NONE

    /** True when the animation can change opacity (needs alpha support when rendering video layers). */
    fun affectsAlpha(anim: Animation): Boolean {
        val alphaFree = setOf(TextAnimType.NONE, TextAnimType.TYPEWRITER, TextAnimType.WIPE)
        return anim.inType !in alphaFree || anim.outType !in alphaFree ||
            anim.loop == LoopAnimType.BLINK || anim.loop == LoopAnimType.FLICKER
    }

    fun animState(anim: Animation, relUs: Long, durationUs: Long): AnimState {
        var s = AnimState()
        val inDur = anim.inDurationUs.coerceAtMost(durationUs)
        if (anim.inType != TextAnimType.NONE && inDur > 0 && relUs < inDur) {
            val raw = (relUs.toFloat() / inDur).coerceIn(0f, 1f)
            s = applyEntry(s, anim.inType, ease(Easing.EASE_OUT, raw), raw, relUs)
        }
        val outDur = anim.outDurationUs.coerceAtMost(durationUs)
        val outStart = durationUs - outDur
        if (anim.outType != TextAnimType.NONE && outDur > 0 && relUs > outStart) {
            val raw = (1f - (relUs - outStart).toFloat() / outDur).coerceIn(0f, 1f)
            s = applyEntry(s, anim.outType, ease(Easing.EASE_IN, raw), raw, relUs)
        }
        return applyLoop(s, anim.loop, relUs, durationUs)
    }

    private const val TAU = (2.0 * PI).toFloat()

    /** Deterministic pseudo-random value in [0, 1) so preview and export match. */
    fun hash01(n: Long): Float {
        var z = n + -0x61c8864680b583ebL
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
        z = z xor (z ushr 31)
        return ((z ushr 40).toFloat() / (1L shl 24).toFloat())
    }

    private fun backOut(x: Float): Float {
        val c1 = 1.70158f
        val c3 = c1 + 1f
        val t = x - 1f
        return 1f + c3 * t * t * t + c1 * t * t
    }

    private fun elasticOut(x: Float): Float {
        if (x <= 0f) return 0f
        if (x >= 1f) return 1f
        return 2.0.pow(-10.0 * x).toFloat() * sin((x * 10f - 0.75f) * TAU / 3f) + 1f
    }

    private fun bounceOut(x0: Float): Float {
        val n1 = 7.5625f
        val d1 = 2.75f
        var x = x0
        return when {
            x < 1f / d1 -> n1 * x * x
            x < 2f / d1 -> { x -= 1.5f / d1; n1 * x * x + 0.75f }
            x < 2.5f / d1 -> { x -= 2.25f / d1; n1 * x * x + 0.9375f }
            else -> { x -= 2.625f / d1; n1 * x * x + 0.984375f }
        }
    }

    /**
     * f = eased progress, raw = linear progress; both 0 = fully "outside" (start of entry / end of
     * exit) and 1 = at rest.
     */
    private fun applyEntry(s: AnimState, type: TextAnimType, f: Float, raw: Float, relUs: Long): AnimState {
        val inv = 1f - f
        return when (type) {
            TextAnimType.NONE -> s
            TextAnimType.FADE -> s.copy(alphaMul = s.alphaMul * f)
            TextAnimType.SLIDE_UP -> s.copy(dy = s.dy - 0.25f * inv, alphaMul = s.alphaMul * f)
            TextAnimType.SLIDE_DOWN -> s.copy(dy = s.dy + 0.25f * inv, alphaMul = s.alphaMul * f)
            TextAnimType.SLIDE_LEFT -> s.copy(dx = s.dx + 0.4f * inv, alphaMul = s.alphaMul * f)
            TextAnimType.SLIDE_RIGHT -> s.copy(dx = s.dx - 0.4f * inv, alphaMul = s.alphaMul * f)
            TextAnimType.ZOOM -> s.copy(scaleMul = s.scaleMul * (0.3f + 0.7f * f), alphaMul = s.alphaMul * f)
            TextAnimType.TYPEWRITER -> s.copy(reveal = minOf(s.reveal, f))
            TextAnimType.POP -> s.copy(scaleMul = s.scaleMul * backOut(raw).coerceAtLeast(0f), alphaMul = s.alphaMul * (raw * 3f).coerceAtMost(1f))
            TextAnimType.BOUNCE -> s.copy(scaleMul = s.scaleMul * elasticOut(raw).coerceAtLeast(0f), alphaMul = s.alphaMul * (raw * 4f).coerceAtMost(1f))
            TextAnimType.DROP -> s.copy(dy = s.dy + 0.6f * (1f - bounceOut(raw)), alphaMul = s.alphaMul * (raw * 3f).coerceAtMost(1f))
            TextAnimType.SPIN -> s.copy(rotationAdd = s.rotationAdd - 360f * inv, scaleMul = s.scaleMul * (0.2f + 0.8f * f), alphaMul = s.alphaMul * f)
            TextAnimType.FLIP -> s.copy(scaleXMul = s.scaleXMul * f, alphaMul = s.alphaMul * (f * 2f).coerceAtMost(1f))
            TextAnimType.WIPE -> s.copy(wipe = minOf(s.wipe, f))
            TextAnimType.BLUR -> s.copy(blur = maxOf(s.blur, inv), alphaMul = s.alphaMul * f)
            TextAnimType.GLITCH -> {
                val bucket = relUs / 50_000L
                val on = raw > 0.65f || hash01(bucket) > 0.35f
                s.copy(glitch = maxOf(s.glitch, 1f - raw), dx = s.dx + (hash01(bucket * 7 + 3) - 0.5f) * 0.08f * (1f - raw),
                    alphaMul = s.alphaMul * if (on) 1f else 0f)
            }
            TextAnimType.FLICKER -> {
                val on = raw > 0.8f || hash01(relUs / 60_000L + 11) > 0.45f
                s.copy(alphaMul = s.alphaMul * if (on) 1f else 0.1f)
            }
            TextAnimType.ZOOM_OUT -> s.copy(scaleMul = s.scaleMul * (1f + 1.5f * inv), alphaMul = s.alphaMul * f)
            TextAnimType.ROLL -> s.copy(rotationAdd = s.rotationAdd - 120f * inv, dx = s.dx - 0.5f * inv, alphaMul = s.alphaMul * f)
        }
    }

    private fun applyLoop(s: AnimState, loop: LoopAnimType, relUs: Long, durationUs: Long): AnimState {
        val t = relUs / 1_000_000f
        val prog = if (durationUs > 0) (relUs.toFloat() / durationUs).coerceIn(0f, 1f) else 0f
        return when (loop) {
            LoopAnimType.NONE -> s
            LoopAnimType.PULSE -> s.copy(scaleMul = s.scaleMul * (1f + 0.06f * sin(TAU * t * 1.5f)))
            LoopAnimType.BOUNCE -> s.copy(dy = s.dy + 0.03f * abs(sin(PI.toFloat() * t * 2f)))
            LoopAnimType.WIGGLE -> s.copy(rotationAdd = s.rotationAdd + 4f * sin(TAU * t * 2f))
            LoopAnimType.SWING -> s.copy(rotationAdd = s.rotationAdd + 8f * sin(TAU * t * 0.8f))
            LoopAnimType.FLOAT -> s.copy(dy = s.dy + 0.02f * sin(TAU * t * 0.5f))
            LoopAnimType.SHAKE -> s.copy(
                dx = s.dx + 0.008f * sin(TAU * t * 13f), dy = s.dy + 0.008f * sin(TAU * t * 17f + 1f),
                rotationAdd = s.rotationAdd + 1.5f * sin(TAU * t * 11f),
            )
            LoopAnimType.SPIN -> s.copy(rotationAdd = s.rotationAdd + 90f * t)
            LoopAnimType.HEARTBEAT -> {
                val p = t - floor(t)
                val beat = exp(-((p - 0.1f) / 0.05f).let { it * it }) + 0.6f * exp(-((p - 0.3f) / 0.05f).let { it * it })
                s.copy(scaleMul = s.scaleMul * (1f + 0.09f * beat))
            }
            LoopAnimType.BLINK -> s.copy(alphaMul = s.alphaMul * if ((t * 1.5f) - floor(t * 1.5f) < 0.7f) 1f else 0.15f)
            LoopAnimType.FLICKER -> s.copy(alphaMul = s.alphaMul * if (hash01(relUs / 60_000L + 99) < 0.15f) 0.3f else 1f)
            LoopAnimType.GLITCH -> {
                val cycle = relUs % 1_200_000L
                if (cycle < 150_000L) {
                    val b = relUs / 40_000L
                    s.copy(glitch = maxOf(s.glitch, 1f), dx = s.dx + (hash01(b * 13 + 5) - 0.5f) * 0.05f)
                } else s
            }
            LoopAnimType.BREATHE -> s.copy(scaleMul = s.scaleMul * (1f + 0.03f * sin(TAU * t * 0.4f)))
            LoopAnimType.KEN_BURNS_IN -> {
                val e = ease(Easing.EASE_IN_OUT, prog)
                s.copy(scaleMul = s.scaleMul * (1f + 0.18f * e), dx = s.dx + 0.04f * e, dy = s.dy + 0.02f * e)
            }
            LoopAnimType.KEN_BURNS_OUT -> {
                val e = ease(Easing.EASE_IN_OUT, prog)
                s.copy(scaleMul = s.scaleMul * (1.18f - 0.18f * e), dx = s.dx - 0.04f * (1f - e))
            }
        }
    }
}
