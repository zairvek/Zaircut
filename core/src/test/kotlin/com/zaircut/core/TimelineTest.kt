package com.zaircut.core

import com.zaircut.core.model.ClipKind
import com.zaircut.core.model.Keyframe
import com.zaircut.core.model.MediaAsset
import com.zaircut.core.model.MediaType
import com.zaircut.core.model.Project
import com.zaircut.core.model.TextContent
import com.zaircut.core.model.TrackKind
import com.zaircut.core.model.Transform
import com.zaircut.core.speed.SpeedCurve
import com.zaircut.core.timeline.History
import com.zaircut.core.timeline.TimelineOps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

internal fun video(id: String, seconds: Long) = MediaAsset(id = id, uri = "content://test/$id", type = MediaType.VIDEO, displayName = "$id.mp4",
    durationUs = seconds * 1_000_000L, width = 1920, height = 1080, hasAudio = true)

internal fun image(id: String) = MediaAsset(id = id, uri = "content://test/$id", type = MediaType.IMAGE, displayName = "$id.jpg", width = 1000, height = 1000)
internal fun audio(id: String, seconds: Long) = MediaAsset(id = id, uri = "content://test/$id", type = MediaType.AUDIO, displayName = "$id.m4a",
    durationUs = seconds * 1_000_000L, hasAudio = true)

internal fun baseProject(): Project =
    TimelineOps.insertIntoMain(Project.create("Test", 0L), listOf(video("a", 10), video("b", 5), image("c")))

class TimelineTest {

    @Test
    fun insertPacksMainTrackContiguously() {
        val p = baseProject()
        val clips = p.mainTrack.clips
        assertEquals(3, clips.size)
        assertEquals(0L, clips[0].startUs)
        assertEquals(10_000_000L, clips[1].startUs)
        assertEquals(15_000_000L, clips[2].startUs)
        assertEquals(18_000_000L, p.durationUs)
    }

    @Test
    fun splitPreservesTotalDurationAndSourceRanges() {
        val p = baseProject()
        val a = p.mainTrack.clips[0]
        val s = TimelineOps.split(p, a.id, 4_000_000L)
        val clips = s.mainTrack.clips
        assertEquals(4, clips.size)
        assertEquals(4_000_000L, clips[0].sourceOutUs)
        assertEquals(4_000_000L, clips[1].sourceInUs)
        assertEquals(10_000_000L, clips[1].sourceOutUs)
        assertEquals(p.durationUs, s.durationUs)
    }

    @Test
    fun splitWithSpeedMapsSourceCorrectly() {
        var p = baseProject()
        val a = p.mainTrack.clips[0]
        p = TimelineOps.setSpeed(p, a.id, 2f)
        assertEquals(5_000_000L, p.mainTrack.clips[0].durationUs)
        p = TimelineOps.split(p, a.id, 1_000_000L)
        assertEquals(2_000_000L, p.mainTrack.clips[0].sourceOutUs)
        assertEquals(2_000_000L, p.mainTrack.clips[1].sourceInUs)
    }

    @Test
    fun deleteOnMainRipplesOtherTracks() {
        var p = baseProject()
        p = TimelineOps.addText(p, TextContent("Hola"), 12_000_000L)
        val text = p.tracks.first { it.kind == TrackKind.TEXT }.clips.first()
        p = TimelineOps.delete(p, p.mainTrack.clips[0].id)
        assertEquals(2, p.mainTrack.clips.size)
        assertEquals(0L, p.mainTrack.clips[0].startUs)
        val moved = p.findClip(text.id)!!.second
        assertEquals(2_000_000L, moved.startUs)
    }

    @Test
    fun rippleDisabledKeepsOtherTracks() {
        var p = baseProject().copy(rippleSync = false)
        p = TimelineOps.addText(p, TextContent("Hola"), 12_000_000L)
        val text = p.tracks.first { it.kind == TrackKind.TEXT }.clips.first()
        p = TimelineOps.delete(p, p.mainTrack.clips[0].id)
        assertEquals(12_000_000L, p.findClip(text.id)!!.second.startUs)
    }

    @Test
    fun deleteRangeRemovesMiddleFragment() {
        val p = baseProject()
        val a = p.mainTrack.clips[0]
        val r = TimelineOps.deleteRange(p, a.id, 3_000_000L, 6_000_000L)
        assertEquals(p.durationUs - 3_000_000L, r.durationUs)
        val first = r.mainTrack.clips[0]
        val second = r.mainTrack.clips[1]
        assertEquals(3_000_000L, first.sourceOutUs)
        assertEquals(6_000_000L, second.sourceInUs)
    }

    @Test
    fun duplicateInsertsAfterOriginal() {
        val p = baseProject()
        val b = p.mainTrack.clips[1]
        val d = TimelineOps.duplicate(p, b.id)
        assertEquals(4, d.mainTrack.clips.size)
        assertEquals(b.assetId, d.mainTrack.clips[2].assetId)
        assertEquals(p.durationUs + b.durationUs, d.durationUs)
    }

    @Test
    fun trimStartAndEnd() {
        val p = baseProject()
        val a = p.mainTrack.clips[0]
        val t1 = TimelineOps.trimStart(p, a.id, 2_000_000L, 10_000_000L)
        assertEquals(2_000_000L, t1.mainTrack.clips[0].sourceInUs)
        assertEquals(8_000_000L, t1.mainTrack.clips[0].durationUs)
        val t2 = TimelineOps.trimEnd(t1, a.id, 5_000_000L, 10_000_000L)
        assertEquals(7_000_000L, t2.mainTrack.clips[0].sourceOutUs)
        // Cannot extend beyond the asset.
        val t3 = TimelineOps.trimEnd(t2, a.id, 60_000_000L, 10_000_000L)
        assertEquals(10_000_000L, t3.mainTrack.clips[0].sourceOutUs)
    }

    @Test
    fun overlayCollisionCreatesNewLayer() {
        var p = baseProject()
        p = TimelineOps.addOverlay(p, video("o1", 4), 1_000_000L)
        p = TimelineOps.addOverlay(p, video("o2", 4), 2_000_000L)
        val overlays = p.tracks.filter { it.kind == TrackKind.OVERLAY }
        assertEquals(2, overlays.size)
        p = TimelineOps.addOverlay(p, video("o3", 2), 6_000_000L)
        assertEquals(2, p.tracks.count { it.kind == TrackKind.OVERLAY })
    }

    @Test
    fun moveBetweenMainAndOverlay() {
        var p = baseProject()
        val b = p.mainTrack.clips[1]
        p = TimelineOps.moveToOverlay(p, b.id)
        assertEquals(2, p.mainTrack.clips.size)
        assertEquals(TrackKind.OVERLAY, p.findClip(b.id)!!.first.kind)
        p = TimelineOps.moveToMain(p, b.id)
        assertEquals(3, p.mainTrack.clips.size)
        assertEquals(TrackKind.MAIN, p.findClip(b.id)!!.first.kind)
    }

    @Test
    fun reorderMain() {
        val p = baseProject()
        val c = p.mainTrack.clips[2]
        val r = TimelineOps.reorderMain(p, c.id, 0)
        assertEquals(c.id, r.mainTrack.clips[0].id)
        assertEquals(0L, r.mainTrack.clips[0].startUs)
        assertEquals(3_000_000L, r.mainTrack.clips[1].startUs)
    }

    @Test
    fun freezeFrameInsertsStill() {
        val p = baseProject()
        val a = p.mainTrack.clips[0]
        val f = TimelineOps.insertFreezeFrame(p, a.id, 4_000_000L, image("frame"), 2_000_000L)
        assertEquals(5, f.mainTrack.clips.size)
        assertEquals(ClipKind.IMAGE, f.mainTrack.clips[1].kind)
        assertEquals(4_000_000L, f.mainTrack.clips[1].startUs)
        assertEquals(p.durationUs + 2_000_000L, f.durationUs)
    }

    @Test
    fun extractAudioMutesVideoAndCreatesAudioClip() {
        val p = baseProject()
        val a = p.mainTrack.clips[0]
        val e = TimelineOps.extractAudio(p, a.id)
        assertTrue(e.findClip(a.id)!!.second.muted)
        val audioTrack = e.tracks.first { it.kind == TrackKind.AUDIO }
        assertEquals(1, audioTrack.clips.size)
        assertEquals(a.durationUs, audioTrack.clips[0].durationUs)
    }

    @Test
    fun batchDurationForImages() {
        var p = TimelineOps.insertIntoMain(Project.create("x", 0), listOf(image("i1"), image("i2")))
        p = TimelineOps.setDuration(p, p.mainTrack.clips.map { it.id }, 1_500_000L)
        assertEquals(3_000_000L, p.durationUs)
    }

    @Test
    fun splitKeepsKeyframeContinuity() {
        var p = baseProject()
        val a = p.mainTrack.clips[0]
        p = TimelineOps.updateClip(p, a.id) {
            it.copy(keyframes = listOf(Keyframe(0, Transform(scale = 1f)), Keyframe(10_000_000, Transform(scale = 2f))))
        }
        p = TimelineOps.split(p, a.id, 5_000_000L)
        val right = p.mainTrack.clips[1]
        assertEquals(1.5f, right.keyframes.first().transform.scale, 0.001f)
        assertEquals(5_000_000L, right.keyframes.last().timeUs)
    }

    @Test
    fun speedCurveChangesClipLength() {
        var p = baseProject()
        val a = p.mainTrack.clips[0]
        p = TimelineOps.setSpeedCurve(p, a.id, "flat2", listOf(SpeedCurve.Point(0f, 2f), SpeedCurve.Point(1f, 2f)))
        assertEquals(5_000_000.0, p.mainTrack.clips[0].durationUs.toDouble(), 2_000.0)
        assertEquals(p.mainTrack.clips[0].endUs, p.mainTrack.clips[1].startUs)
    }

    @Test
    fun historyUndoRedoAndCoalesce() {
        val p0 = baseProject()
        val h = History(p0)
        val a = p0.mainTrack.clips[0].id
        h.commit(TimelineOps.updateClip(h.current, a) { it.copy(volume = 0.5f) }, "vol", "vol:$a")
        h.commit(TimelineOps.updateClip(h.current, a) { it.copy(volume = 0.2f) }, "vol", "vol:$a")
        h.endCoalescing()
        h.commit(TimelineOps.delete(h.current, a), "del")
        assertEquals(2, h.current.mainTrack.clips.size)
        h.undo()
        assertEquals(0.2f, h.current.findClip(a)!!.second.volume, 0.0001f)
        h.undo()
        assertEquals(1f, h.current.findClip(a)!!.second.volume, 0.0001f)
        assertFalse(h.canUndo)
        h.redo()
        h.redo()
        assertEquals(2, h.current.mainTrack.clips.size)
    }

    @Test
    fun audioAssetsGoToAudioTracks() {
        val p = TimelineOps.insertIntoMain(Project.create("x", 0), listOf(video("v", 3), audio("m", 30)))
        assertEquals(1, p.mainTrack.clips.size)
        assertEquals(1, p.tracks.first { it.kind == TrackKind.AUDIO }.clips.size)
    }
}
