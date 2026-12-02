package com.zaircut.core.anim

import com.zaircut.core.model.Animation
import com.zaircut.core.model.Easing
import com.zaircut.core.model.Keyframe
import com.zaircut.core.model.LoopAnimType
import com.zaircut.core.model.TextAnimType
import com.zaircut.core.model.Transform
import kotlin.math.PI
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
        val alphaMul: Float = 1f,
        val rotationAdd: Float = 0f,
        /** Fraction of characters visible (typewriter). */
        val reveal: Float = 1f,
    )

    fun animState(anim: Animation, relUs: Long, durationUs: Long): AnimState {
        var s = AnimState()
        if (anim.inType != TextAnimType.NONE && anim.inDurationUs > 0 && relUs < anim.inDurationUs) {
            val f = ease(Easing.EASE_OUT, relUs.toFloat() / anim.inDurationUs)
            s = applyEntry(s, anim.inType, f)
        }
        val outStart = durationUs - anim.outDurationUs
        if (anim.outType != TextAnimType.NONE && anim.outDurationUs > 0 && relUs > outStart) {
            val f = ease(Easing.EASE_IN, 1f - (relUs - outStart).toFloat() / anim.outDurationUs)
            s = applyEntry(s, anim.outType, f)
        }
        val tSec = relUs / 1_000_000f
        s = when (anim.loop) {
            LoopAnimType.NONE -> s
            LoopAnimType.PULSE -> s.copy(scaleMul = s.scaleMul * (1f + 0.06f * sin(2f * PI.toFloat() * tSec * 1.5f)))
            LoopAnimType.BOUNCE -> s.copy(dy = s.dy + 0.03f * kotlin.math.abs(sin(PI.toFloat() * tSec * 2f)))
            LoopAnimType.WIGGLE -> s.copy(rotationAdd = s.rotationAdd + 4f * sin(2f * PI.toFloat() * tSec * 2f))
        }
        return s
    }

    /** f = 0 means fully "outside" (start of entry / end of exit), f = 1 means at rest. */
    private fun applyEntry(s: AnimState, type: TextAnimType, f: Float): AnimState {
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
        }
    }
}
