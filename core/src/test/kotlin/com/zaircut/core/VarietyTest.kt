package com.zaircut.core

import com.zaircut.core.anim.Keyframes
import com.zaircut.core.model.Animation
import com.zaircut.core.model.Background
import com.zaircut.core.model.BackgroundMode
import com.zaircut.core.model.BgShape
import com.zaircut.core.model.Clip
import com.zaircut.core.model.ClipEffect
import com.zaircut.core.model.ClipKind
import com.zaircut.core.model.LoopAnimType
import com.zaircut.core.model.MediaAsset
import com.zaircut.core.model.MediaType
import com.zaircut.core.model.Project
import com.zaircut.core.model.ProjectCodec
import com.zaircut.core.model.TextAnimType
import com.zaircut.core.model.TextContent
import com.zaircut.core.model.TextStyle
import com.zaircut.core.model.TrackKind
import com.zaircut.core.model.Transition
import com.zaircut.core.timeline.TimelineOps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VarietyTest {

    private fun video(id: String, us: Long) = MediaAsset(id, "content://v/$id", MediaType.VIDEO, "$id.mp4", durationUs = us, width = 1920, height = 1080, hasAudio = true)

    private fun threeClips(): Project {
        var p = Project.create("t", 0L)
        p = TimelineOps.insertIntoMain(p, listOf(video("a", 2_000_000), video("b", 3_000_000), video("c", 1_000_000)), 0)
        return p
    }

    @Test
    fun newFieldsRoundTrip() {
        var p = threeClips()
        val second = p.mainTrack.clips[1].id
        p = TimelineOps.updateClip(p, second) {
            it.copy(effects = listOf(ClipEffect("vhs", 0.8f, 1.5f), ClipEffect("future_effect")), stickerColor = 0xFF112233.toInt())
        }
        p = TimelineOps.setTransition(p, second, Transition("zoom_in", 800_000))
        p = TimelineOps.addText(p, TextContent("Hola", TextStyle(gradientColor = 0xFFFF0000.toInt(), glowColor = -1, glowRadius = 0.3f,
            bgShape = BgShape.LINES, shadowOffset = 0.08f, uppercase = true, underline = true, presetId = "neon")), 0)
        p = p.copy(canvas = p.canvas.copy(background = Background(BackgroundMode.GRADIENT, color = 1, color2 = 2, angle = 45f, pattern = "dots")))
        val text = TimelineOps.normalize(p).tracks.first { it.kind == TrackKind.TEXT }.clips.first()
        p = TimelineOps.updateClip(p, text.id) { it.copy(animation = Animation(TextAnimType.POP, 300_000, TextAnimType.GLITCH, 500_000, LoopAnimType.HEARTBEAT)) }

        val back = ProjectCodec.decode(ProjectCodec.encode(p))
        assertEquals(p, back)
        val c = back.mainTrack.clips[1]
        assertEquals("zoom_in", c.transitionIn?.type)
        assertEquals(2, c.effects.size)
        assertEquals(BgShape.LINES, back.tracks.first { it.kind == TrackKind.TEXT }.clips.first().text?.style?.bgShape)
    }

    @Test
    fun oldFilesGetDefaults() {
        val old = """{"formatVersion":1,"id":"x","name":"n","createdAt":0,"updatedAt":0,
            "canvas":{"aspectW":9,"aspectH":16,"background":{"mode":"COLOR","color":-16777216}},
            "tracks":[{"id":"m","kind":"MAIN","clips":[{"id":"c","kind":"IMAGE","sourceOutUs":1000000,
            "text":{"text":"a","style":{"size":0.05}},"animation":{"in":"UNKNOWN_FUTURE","loop":"PULSE"}}]}]}"""
        val p = ProjectCodec.decode(old)
        val c = p.mainTrack.clips.first()
        assertTrue(c.effects.isEmpty())
        assertNull(c.transitionIn)
        assertEquals(0, c.stickerColor)
        assertEquals(TextAnimType.NONE, c.animation.inType)
        assertEquals(LoopAnimType.PULSE, c.animation.loop)
        assertEquals(BgShape.ROUNDED, c.text?.style?.bgShape)
        assertEquals(0, c.text?.style?.gradientColor)
        assertEquals(BackgroundMode.COLOR, p.canvas.background.mode)
    }

    @Test
    fun transitionsAreClampedAndCleanedUp() {
        var p = threeClips()
        val (a, b, c) = p.mainTrack.clips
        // A transition on the first clip is meaningless and is removed by normalize.
        p = TimelineOps.normalize(TimelineOps.updateClip(p, a.id) { it.copy(transitionIn = Transition("flash")) })
        assertNull(p.mainTrack.clips[0].transitionIn)

        p = TimelineOps.setTransitionAll(p, Transition("spin", 3_000_000))
        val w = TimelineOps.transitionWindows(p)
        assertEquals(2, w.size)
        // a=2s, b=3s -> clamp to 2s; b=3s, c=1s -> clamp to 1s
        assertEquals(2_000_000L, w[0].durationUs)
        assertEquals(1_000_000L, w[1].durationUs)
        assertEquals(b.id, w[0].nextClipId)
        assertEquals(c.id, w[1].nextClipId)
        assertEquals(2_000_000L, w[0].cutUs)
        assertEquals(0f, w[0].progress(w[0].startUs), 1e-4f)
        assertEquals(0.5f, w[0].progress(w[0].cutUs), 1e-4f)
        assertEquals(1f, w[0].progress(w[0].endUs), 1e-4f)

        // Splitting keeps the transition on the left part only.
        val split = TimelineOps.split(p, b.id, 3_000_000L)
        val parts = split.mainTrack.clips
        assertEquals(4, parts.size)
        assertEquals("spin", parts[1].transitionIn?.type)
        assertNull(parts[2].transitionIn)

        // Moving a clip to an overlay drops its transition.
        val moved = TimelineOps.moveToOverlay(p, b.id)
        val ov = moved.tracks.first { it.kind == TrackKind.OVERLAY }.clips.first()
        assertNull(ov.transitionIn)
        assertTrue(TimelineOps.transitionWindows(moved).all { it.nextClipId != b.id })
    }

    @Test
    fun everyAnimationStaysInRangeAndIsDeterministic() {
        val dur = 3_000_000L
        for (inType in TextAnimType.values()) for (loop in LoopAnimType.values()) {
            val anim = Animation(inType, 600_000, inType, 600_000, loop)
            var t = 0L
            while (t <= dur) {
                val s = Keyframes.animState(anim, t, dur)
                assertEquals(s, Keyframes.animState(anim, t, dur))
                assertTrue("$inType/$loop alpha ${s.alphaMul}", s.alphaMul in 0f..1f)
                assertTrue("$inType/$loop scale ${s.scaleMul}", s.scaleMul in 0f..3f)
                assertTrue(s.reveal in 0f..1f && s.wipe in 0f..1f && s.blur in 0f..1f && s.glitch in 0f..1f)
                assertTrue(s.dx.isFinite() && s.dy.isFinite() && s.rotationAdd.isFinite())
                t += 33_333L
            }
            // At rest (middle of the clip) entry/exit animations have no effect.
            if (loop == LoopAnimType.NONE) assertTrue("$inType", Keyframes.animState(anim, 1_500_000, dur).isIdentity)
        }
    }

    @Test
    fun entryAnimationsEndAtRest() {
        for (type in TextAnimType.values()) {
            val s = Keyframes.animState(Animation(inType = type, inDurationUs = 500_000), 499_999, 2_000_000)
            assertEquals("$type alpha", 1f, s.alphaMul, 0.05f)
            assertEquals("$type scale", 1f, s.scaleMul, 0.05f)
        }
        // POP overshoots before settling.
        val peak = (0..50).maxOf { Keyframes.animState(Animation(inType = TextAnimType.POP, inDurationUs = 500_000), it * 10_000L, 2_000_000).scaleMul }
        assertTrue(peak > 1.05f)
    }

    @Test
    fun kenBurnsZoomsAcrossTheClip() {
        val a = Animation(loop = LoopAnimType.KEN_BURNS_IN)
        val start = Keyframes.animState(a, 0, 4_000_000).scaleMul
        val end = Keyframes.animState(a, 4_000_000, 4_000_000).scaleMul
        assertEquals(1f, start, 1e-4f)
        assertEquals(1.18f, end, 1e-3f)
        assertTrue(Keyframes.affectsAlpha(Animation(inType = TextAnimType.FADE)))
        assertTrue(!Keyframes.affectsAlpha(a))
    }

    @Test
    fun hashIsUniformEnough() {
        val values = (0L until 10_000L).map { Keyframes.hash01(it) }
        assertTrue(values.all { it >= 0f && it < 1f })
        val mean = values.average()
        assertTrue("mean $mean", mean in 0.47..0.53)
    }

    @Test
    fun duplicateKeepsEffectsAndNewClipHasNoTransitionWhenFirst() {
        var p = threeClips()
        val b = p.mainTrack.clips[1].id
        p = TimelineOps.updateClip(p, b) { it.copy(effects = listOf(ClipEffect("grain"))) }
        p = TimelineOps.duplicate(p, b)
        assertEquals(4, p.mainTrack.clips.size)
        assertEquals("grain", p.mainTrack.clips[2].effects.first().type)
        // Reordering a clip with a transition to position 0 clears it.
        p = TimelineOps.setTransition(p, b, Transition("flash"))
        p = TimelineOps.reorderMain(p, b, 0)
        assertNull(p.mainTrack.clips[0].transitionIn)
        assertEquals(ClipKind.VIDEO, p.mainTrack.clips[0].kind)
    }
}
