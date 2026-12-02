package com.zaircut.core.timeline

import com.zaircut.core.anim.Keyframes
import com.zaircut.core.model.Animation
import com.zaircut.core.model.CaptionWord
import com.zaircut.core.model.Clip
import com.zaircut.core.model.ClipKind
import com.zaircut.core.model.Keyframe
import com.zaircut.core.model.MediaAsset
import com.zaircut.core.model.MediaType
import com.zaircut.core.model.Project
import com.zaircut.core.model.TextAnimType
import com.zaircut.core.model.TextContent
import com.zaircut.core.model.Track
import com.zaircut.core.model.TrackKind
import com.zaircut.core.model.newId
import com.zaircut.core.speed.SpeedCurve

/**
 * Pure editing operations. Every function returns a new [Project]; nothing is mutated, so the
 * [History] can store snapshots and the original media is never altered.
 *
 * Track order in [Project.tracks] is the display order (top to bottom) and also the visual z-order:
 * TEXT tracks, then OVERLAY tracks (first = highest), then MAIN, then AUDIO tracks.
 *
 * The MAIN track is magnetic: clips are contiguous from time 0. Other tracks allow free placement
 * without overlaps inside one track.
 */
object TimelineOps {

    const val DEFAULT_IMAGE_US = 3_000_000L
    const val DEFAULT_TEXT_US = 3_000_000L
    const val MIN_CLIP_US = 100_000L

    // ---------------------------------------------------------------- structure helpers

    fun normalize(p: Project): Project {
        val ordered = orderTracks(p.tracks.map { t ->
            if (t.kind == TrackKind.MAIN) {
                // Only main-track clips after the first one can have an entry transition.
                val packed = pack(t)
                if (packed.clips.firstOrNull()?.transitionIn == null) packed
                else packed.copy(clips = packed.clips.mapIndexed { i, c -> if (i == 0) c.copy(transitionIn = null) else c })
            } else {
                val sorted = t.clips.sortedBy { it.startUs }
                t.copy(clips = if (sorted.any { it.transitionIn != null }) sorted.map { it.copy(transitionIn = null) } else sorted)
            }
        })
        return p.copy(tracks = ordered)
    }

    /** A transition between two consecutive main-track clips, with its duration clamped to fit both. */
    data class TransitionWindow(
        val type: String,
        val cutUs: Long,
        val durationUs: Long,
        val prevClipId: String,
        val nextClipId: String,
    ) {
        val startUs: Long get() = cutUs - durationUs / 2
        val endUs: Long get() = cutUs + durationUs / 2

        /** Progress 0..1 across the whole transition at timeline time [t]. */
        fun progress(t: Long): Float = ((t - startUs).toFloat() / durationUs.coerceAtLeast(1L)).coerceIn(0f, 1f)
    }

    fun transitionWindows(p: Project): List<TransitionWindow> {
        val clips = p.mainTrack.clips
        val out = ArrayList<TransitionWindow>()
        for (i in 1 until clips.size) {
            val tr = clips[i].transitionIn ?: continue
            val prev = clips[i - 1]
            val d = minOf(tr.durationUs, prev.durationUs, clips[i].durationUs)
            if (d >= 40_000L) out += TransitionWindow(tr.type, clips[i].startUs, d, prev.id, clips[i].id)
        }
        return out
    }

    /** Sets (or clears with null) the entry transition of a main-track clip. */
    fun setTransition(p: Project, clipId: String, transition: com.zaircut.core.model.Transition?): Project {
        val main = p.mainTrack
        val idx = main.clips.indexOfFirst { it.id == clipId }
        if (idx <= 0) return p
        return replaceTrack(p, main.copy(clips = main.clips.map { if (it.id == clipId) it.copy(transitionIn = transition) else it }))
    }

    /** Applies the same transition to every cut of the main track (null removes all). */
    fun setTransitionAll(p: Project, transition: com.zaircut.core.model.Transition?): Project {
        val main = p.mainTrack
        return replaceTrack(p, main.copy(clips = main.clips.mapIndexed { i, c -> if (i == 0) c else c.copy(transitionIn = transition) }))
    }

    private fun orderTracks(tracks: List<Track>): List<Track> {
        fun rank(k: TrackKind) = when (k) {
            TrackKind.TEXT -> 0
            TrackKind.OVERLAY -> 1
            TrackKind.MAIN -> 2
            TrackKind.AUDIO -> 3
        }
        // Stable sort keeps relative order inside a kind (layer order).
        return tracks.sortedBy { rank(it.kind) }
    }

    fun pack(main: Track): Track {
        var t = 0L
        val packed = main.clips.map { c -> c.copy(startUs = t).also { t += it.durationUs } }
        return main.copy(clips = packed)
    }

    private fun replaceTrack(p: Project, track: Track): Project =
        p.copy(tracks = p.tracks.map { if (it.id == track.id) track else it })

    private fun mapClip(p: Project, clipId: String, f: (Clip) -> Clip): Project =
        p.copy(tracks = p.tracks.map { t -> t.copy(clips = t.clips.map { if (it.id == clipId) f(it) else it }) })

    /** Shifts clips on non-main tracks that start at or after [fromUs] by [deltaUs]. */
    private fun ripple(p: Project, fromUs: Long, deltaUs: Long): Project {
        if (!p.rippleSync || deltaUs == 0L) return p
        return p.copy(
            tracks = p.tracks.map { t ->
                if (t.kind == TrackKind.MAIN) t
                else t.copy(clips = t.clips.map { c -> if (c.startUs >= fromUs) c.copy(startUs = (c.startUs + deltaUs).coerceAtLeast(0L)) else c })
            },
            markers = p.markers.map { m -> if (m.timeUs >= fromUs) m.copy(timeUs = (m.timeUs + deltaUs).coerceAtLeast(0L)) else m },
        )
    }

    private fun isFree(track: Track, startUs: Long, endUs: Long, ignoreId: String? = null): Boolean =
        track.clips.none { it.id != ignoreId && it.startUs < endUs && startUs < it.endUs }

    /** Places [clip] on the first track of [kind] where it fits, or creates a new track. */
    fun placeOnFreeTrack(p: Project, kind: TrackKind, clip: Clip, preferTrackId: String? = null): Project {
        require(kind != TrackKind.MAIN)
        val candidates = p.tracks.filter { it.kind == kind && !it.locked }
            .sortedBy { if (it.id == preferTrackId) 0 else 1 }
        for (t in candidates) {
            if (isFree(t, clip.startUs, clip.endUs, clip.id)) {
                return normalize(replaceTrack(p, t.copy(clips = t.clips.filter { it.id != clip.id } + clip)))
            }
        }
        val name = when (kind) {
            TrackKind.OVERLAY -> "Capa ${p.tracks.count { it.kind == kind } + 1}"
            TrackKind.AUDIO -> "Audio ${p.tracks.count { it.kind == kind } + 1}"
            TrackKind.TEXT -> "Texto ${p.tracks.count { it.kind == kind } + 1}"
            TrackKind.MAIN -> "Principal"
        }
        val newTrack = Track(kind = kind, name = name, clips = listOf(clip))
        // New overlay/text layers go on top of their group.
        val idx = p.tracks.indexOfFirst { it.kind == kind }.let { if (it < 0) p.tracks.size else it }
        val list = p.tracks.toMutableList().apply { add(idx, newTrack) }
        return normalize(p.copy(tracks = list))
    }

    // ---------------------------------------------------------------- creation

    fun addAssets(p: Project, assets: List<MediaAsset>): Project {
        val known = p.assets.map { it.id }.toSet()
        return p.copy(assets = p.assets + assets.filter { it.id !in known })
    }

    fun clipFor(asset: MediaAsset, startUs: Long = 0L, imageDurationUs: Long = DEFAULT_IMAGE_US): Clip = when (asset.type) {
        MediaType.VIDEO -> Clip(kind = ClipKind.VIDEO, assetId = asset.id, startUs = startUs, sourceInUs = 0L, sourceOutUs = asset.durationUs.coerceAtLeast(MIN_CLIP_US))
        MediaType.IMAGE -> Clip(kind = ClipKind.IMAGE, assetId = asset.id, startUs = startUs, sourceInUs = 0L, sourceOutUs = imageDurationUs)
        MediaType.AUDIO -> Clip(kind = ClipKind.AUDIO, assetId = asset.id, startUs = startUs, sourceInUs = 0L, sourceOutUs = asset.durationUs.coerceAtLeast(MIN_CLIP_US))
    }

    /** Inserts visual assets into the main track at [index] (default: end). Audio assets go to audio tracks at the insert time. */
    fun insertIntoMain(p: Project, assets: List<MediaAsset>, index: Int = Int.MAX_VALUE, imageDurationUs: Long = DEFAULT_IMAGE_US): Project {
        var proj = addAssets(p, assets)
        val main = proj.mainTrack
        val at = index.coerceIn(0, main.clips.size)
        val insertTimeUs = main.clips.take(at).sumOf { it.durationUs }
        val visual = assets.filter { it.type != MediaType.AUDIO }.map { clipFor(it, imageDurationUs = imageDurationUs) }
        val added = visual.sumOf { it.durationUs }
        val clips = main.clips.toMutableList().apply { addAll(at, visual) }
        proj = replaceTrack(proj, pack(main.copy(clips = clips)))
        proj = ripple(proj, insertTimeUs, added)
        var t = insertTimeUs
        for (a in assets.filter { it.type == MediaType.AUDIO }) {
            val c = clipFor(a, startUs = t)
            proj = placeOnFreeTrack(proj, TrackKind.AUDIO, c)
            t += c.durationUs
        }
        return normalize(proj)
    }

    fun addOverlay(p: Project, asset: MediaAsset, atUs: Long, imageDurationUs: Long = DEFAULT_IMAGE_US): Project {
        val proj = addAssets(p, listOf(asset))
        val clip = clipFor(asset, atUs, imageDurationUs).let {
            if (asset.type == MediaType.AUDIO) it else it.copy(transform = it.transform.copy(scale = 0.5f))
        }
        val kind = if (asset.type == MediaType.AUDIO) TrackKind.AUDIO else TrackKind.OVERLAY
        return placeOnFreeTrack(proj, kind, clip)
    }

    fun addAudio(p: Project, asset: MediaAsset, atUs: Long): Project =
        placeOnFreeTrack(addAssets(p, listOf(asset)), TrackKind.AUDIO, clipFor(asset, atUs))

    fun addText(p: Project, content: TextContent, atUs: Long, durationUs: Long = DEFAULT_TEXT_US): Project {
        val clip = Clip(
            kind = ClipKind.TEXT, startUs = atUs, sourceInUs = 0L, sourceOutUs = durationUs, text = content,
            animation = if (content.isSubtitle) Animation() else Animation(inType = TextAnimType.FADE, outType = TextAnimType.FADE),
        )
        return placeOnFreeTrack(p, TrackKind.TEXT, clip)
    }

    fun addSticker(p: Project, glyph: String?, imageAsset: MediaAsset?, atUs: Long, durationUs: Long = DEFAULT_TEXT_US): Project {
        val proj = if (imageAsset != null) addAssets(p, listOf(imageAsset)) else p
        val clip = Clip(kind = ClipKind.STICKER, assetId = imageAsset?.id, sticker = glyph, startUs = atUs, sourceOutUs = durationUs,
            transform = com.zaircut.core.model.Transform(scale = 0.25f))
        return placeOnFreeTrack(proj, TrackKind.TEXT, clip)
    }

    // ---------------------------------------------------------------- generic update with ripple

    /** Applies [f] to a clip; if it is on the main track, re-packs and ripples other tracks. */
    fun updateClip(p: Project, clipId: String, f: (Clip) -> Clip): Project {
        val (track, old) = p.findClip(clipId) ?: return p
        var proj = mapClip(p, clipId, f)
        if (track.kind == TrackKind.MAIN) {
            proj = replaceTrack(proj, pack(proj.track(track.id)!!))
            val updated = proj.findClip(clipId)!!.second
            proj = ripple(proj, old.endUs, updated.endUs - old.endUs)
        }
        return normalize(proj)
    }

    // ---------------------------------------------------------------- cutting

    fun split(p: Project, clipId: String, atUs: Long): Project {
        val (track, clip) = p.findClip(clipId) ?: return p
        if (atUs <= clip.startUs + MIN_CLIP_US / 2 || atUs >= clip.endUs - MIN_CLIP_US / 2) return p
        val (left, right) = splitClip(clip, atUs)
        val clips = track.clips.flatMap { if (it.id == clipId) listOf(left, right) else listOf(it) }
        return normalize(replaceTrack(p, track.copy(clips = clips)))
    }

    /** Splits every unlocked track at [atUs] (or only the given clip ids). */
    fun splitAt(p: Project, atUs: Long, clipIds: Set<String>? = null): Project {
        var proj = p
        for (t in p.tracks) {
            if (t.locked) continue
            val c = t.clipAt(atUs) ?: continue
            if (clipIds == null || c.id in clipIds) proj = split(proj, c.id, atUs)
        }
        return proj
    }

    internal fun splitClip(clip: Clip, atUs: Long): Pair<Clip, Clip> {
        val rel = atUs - clip.startUs
        val static = clip.kind == ClipKind.IMAGE || clip.kind == ClipKind.TEXT || clip.kind == ClipKind.STICKER
        val leftKf = splitKeyframes(clip.keyframes, rel, clip).first
        val rightKf = splitKeyframes(clip.keyframes, rel, clip).second
        return if (static) {
            val left = clip.copy(sourceInUs = 0L, sourceOutUs = rel, keyframes = leftKf, fadeOutUs = 0L,
                animation = clip.animation.copy(outType = TextAnimType.NONE),
                text = clip.text?.let { it.copy(words = it.words.filter { w -> w.startUs < rel }.map { w -> w.copy(endUs = minOf(w.endUs, rel)) }) })
            val right = clip.copy(id = newId(), startUs = atUs, sourceInUs = 0L, sourceOutUs = clip.durationUs - rel, keyframes = rightKf,
                fadeInUs = 0L, animation = clip.animation.copy(inType = TextAnimType.NONE), transitionIn = null,
                text = clip.text?.let { it.copy(words = it.words.filter { w -> w.endUs > rel }.map { w -> w.copy(startUs = (w.startUs - rel).coerceAtLeast(0L), endUs = w.endUs - rel) }) })
            left to right
        } else {
            val srcSplit = clip.timelineToSourceUs(atUs)
            val frac = if (clip.sourceDurationUs > 0) (srcSplit - clip.sourceInUs).toFloat() / clip.sourceDurationUs else 0.5f
            val leftCurve = if (clip.speedCurve.size >= 2) SpeedCurve.slice(clip.speedCurve, 0f, frac) else emptyList()
            val rightCurve = if (clip.speedCurve.size >= 2) SpeedCurve.slice(clip.speedCurve, frac, 1f) else emptyList()
            val left = clip.copy(sourceOutUs = srcSplit, speedCurve = leftCurve, keyframes = leftKf, fadeOutUs = 0L)
            val right = clip.copy(id = newId(), startUs = atUs, sourceInUs = srcSplit, speedCurve = rightCurve, keyframes = rightKf, fadeInUs = 0L,
                transitionIn = null, animation = clip.animation.copy(inType = TextAnimType.NONE))
            left.copy(animation = clip.animation.copy(outType = TextAnimType.NONE)) to right
        }
    }

    private fun splitKeyframes(kfs: List<Keyframe>, rel: Long, clip: Clip): Pair<List<Keyframe>, List<Keyframe>> {
        if (kfs.isEmpty()) return emptyList<Keyframe>() to emptyList()
        val boundary = Keyframes.evaluate(kfs, rel, clip.transform)
        val left = kfs.filter { it.timeUs < rel } + Keyframe(rel, boundary)
        val right = listOf(Keyframe(0L, boundary)) + kfs.filter { it.timeUs > rel }.map { it.copy(timeUs = it.timeUs - rel) }
        return left to right
    }

    fun delete(p: Project, clipId: String): Project {
        val (track, clip) = p.findClip(clipId) ?: return p
        var proj = replaceTrack(p, track.copy(clips = track.clips.filter { it.id != clipId }))
        if (track.kind == TrackKind.MAIN) {
            proj = replaceTrack(proj, pack(proj.track(track.id)!!))
            proj = ripple(proj, clip.endUs, -clip.durationUs)
        } else if (proj.track(track.id)!!.clips.isEmpty() && track.kind != TrackKind.AUDIO) {
            proj = proj.copy(tracks = proj.tracks.filter { it.id != track.id })
        }
        return normalize(proj)
    }

    fun deleteMany(p: Project, clipIds: Collection<String>): Project = clipIds.fold(p) { acc, id -> delete(acc, id) }

    /** Removes the fragment [fromUs, toUs) from a clip (keeping both ends). */
    fun deleteRange(p: Project, clipId: String, fromUs: Long, toUs: Long): Project {
        val (_, clip) = p.findClip(clipId) ?: return p
        val a = fromUs.coerceIn(clip.startUs, clip.endUs)
        val b = toUs.coerceIn(clip.startUs, clip.endUs)
        if (b - a < MIN_CLIP_US / 2) return p
        var proj = p
        var target = clipId
        if (a > clip.startUs + MIN_CLIP_US / 2) {
            proj = split(proj, target, a)
            target = proj.findClip(clipId)!!.first.clips.first { it.startUs >= a - 1 && it.id != clipId }.id
        }
        val mid = proj.findClip(target)!!.second
        if (b < mid.endUs - MIN_CLIP_US / 2) proj = split(proj, target, b)
        return delete(proj, target)
    }

    fun duplicate(p: Project, clipId: String): Project {
        val (track, clip) = p.findClip(clipId) ?: return p
        val copy = clip.copy(id = newId(), startUs = clip.endUs)
        return if (track.kind == TrackKind.MAIN) {
            val idx = track.clips.indexOfFirst { it.id == clipId }
            val clips = track.clips.toMutableList().apply { add(idx + 1, copy) }
            normalize(ripple(replaceTrack(p, pack(track.copy(clips = clips))), clip.endUs, copy.durationUs))
        } else {
            placeOnFreeTrack(p, track.kind, copy, preferTrackId = track.id)
        }
    }

    /** Repeats a clip [times] extra times right after itself. */
    fun repeat(p: Project, clipId: String, times: Int): Project {
        var proj = p
        var last = clipId
        repeat(times.coerceIn(1, 20)) {
            proj = duplicate(proj, last)
            val (t, c) = proj.findClip(last)!!
            last = t.clips.firstOrNull { it.startUs == c.endUs && it.id != last }?.id ?: return proj
        }
        return proj
    }

    // ---------------------------------------------------------------- trimming

    /** Moves the left edge of the clip to [newStartUs] on the timeline. */
    fun trimStart(p: Project, clipId: String, newStartUs: Long, assetDurationUs: Long?): Project {
        val (track, clip) = p.findClip(clipId) ?: return p
        val static = clip.kind != ClipKind.VIDEO && clip.kind != ClipKind.AUDIO
        val deltaTimeline = (newStartUs - clip.startUs)
        return if (static) {
            val newDur = (clip.durationUs - deltaTimeline).coerceAtLeast(MIN_CLIP_US)
            val newStart = if (track.kind == TrackKind.MAIN) clip.startUs else (clip.endUs - newDur).coerceAtLeast(0L)
            updateClip(p, clipId) { it.copy(startUs = newStart, sourceInUs = 0L, sourceOutUs = newDur, keyframes = shiftKeyframes(it.keyframes, -(clip.durationUs - newDur))) }
        } else {
            val rawIn = if (deltaTimeline >= 0) clip.timelineToSourceUs(clip.startUs + deltaTimeline)
            else clip.sourceInUs + (deltaTimeline * clip.speed).toLong()
            val newIn = rawIn.coerceIn(0L, (clip.sourceOutUs - MIN_CLIP_US).coerceAtLeast(0L))
            val newCurve = if (clip.speedCurve.size >= 2 && newIn > clip.sourceInUs && clip.sourceDurationUs > 0) {
                SpeedCurve.slice(clip.speedCurve, (newIn - clip.sourceInUs).toFloat() / clip.sourceDurationUs, 1f)
            } else clip.speedCurve
            var proj = mapClip(p, clipId) { it.copy(sourceInUs = newIn, speedCurve = newCurve) }
            val newDur = proj.findClip(clipId)!!.second.durationUs
            val removedUs = clip.durationUs - newDur
            proj = mapClip(proj, clipId) { it.copy(keyframes = shiftKeyframes(it.keyframes, -removedUs)) }
            if (track.kind == TrackKind.MAIN) {
                proj = replaceTrack(proj, pack(proj.track(track.id)!!))
                proj = ripple(proj, clip.endUs, -removedUs)
            } else {
                proj = mapClip(proj, clipId) { it.copy(startUs = (clip.endUs - newDur).coerceAtLeast(0L)) }
            }
            normalize(proj).let { if (assetDurationUs != null) clampToAsset(it, clipId, assetDurationUs) else it }
        }
    }

    /** Moves the right edge of the clip to [newEndUs] on the timeline. */
    fun trimEnd(p: Project, clipId: String, newEndUs: Long, assetDurationUs: Long?): Project {
        val (_, clip) = p.findClip(clipId) ?: return p
        val static = clip.kind != ClipKind.VIDEO && clip.kind != ClipKind.AUDIO
        return if (static) {
            val newDur = (newEndUs - clip.startUs).coerceAtLeast(MIN_CLIP_US)
            updateClip(p, clipId) { it.copy(sourceInUs = 0L, sourceOutUs = newDur) }
        } else {
            val wantedDur = (newEndUs - clip.startUs).coerceAtLeast(MIN_CLIP_US)
            val limit = assetDurationUs ?: Long.MAX_VALUE
            if (clip.speedCurve.size >= 2) {
                if (wantedDur <= clip.durationUs) {
                    val srcLen = SpeedCurve.outputToSourceUs(wantedDur, clip.sourceDurationUs, clip.speedCurve)
                    val frac = srcLen.toFloat() / clip.sourceDurationUs.coerceAtLeast(1L)
                    updateClip(p, clipId) {
                        it.copy(sourceOutUs = (it.sourceInUs + srcLen).coerceIn(it.sourceInUs + MIN_CLIP_US, limit),
                            speedCurve = SpeedCurve.slice(it.speedCurve, 0f, frac))
                    }
                } else {
                    // Extending a curved clip: keep the curve shape, stretch the source range.
                    val extra = ((wantedDur - clip.durationUs) * SpeedCurve.speedAt(1f, clip.speedCurve)).toLong()
                    updateClip(p, clipId) { it.copy(sourceOutUs = (it.sourceOutUs + extra).coerceIn(it.sourceInUs + MIN_CLIP_US, limit)) }
                }
            } else {
                val newOut = clip.sourceInUs + (wantedDur * clip.speed).toLong()
                updateClip(p, clipId) { it.copy(sourceOutUs = newOut.coerceIn(it.sourceInUs + MIN_CLIP_US, limit)) }
            }
        }
    }

    private fun clampToAsset(p: Project, clipId: String, assetDurationUs: Long): Project =
        updateClip(p, clipId) { it.copy(sourceOutUs = it.sourceOutUs.coerceAtMost(assetDurationUs)) }

    private fun shiftKeyframes(k: List<Keyframe>, deltaUs: Long) =
        k.map { it.copy(timeUs = (it.timeUs + deltaUs).coerceAtLeast(0L)) }

    /** Sets the timeline duration of static clips (images, text, stickers), individually or in batch. */
    fun setDuration(p: Project, clipIds: Collection<String>, durationUs: Long): Project =
        clipIds.fold(p) { acc, id ->
            val c = acc.findClip(id)?.second ?: return@fold acc
            if (c.kind == ClipKind.VIDEO || c.kind == ClipKind.AUDIO) {
                trimEnd(acc, id, c.startUs + durationUs, null)
            } else {
                updateClip(acc, id) { it.copy(sourceInUs = 0L, sourceOutUs = durationUs.coerceAtLeast(MIN_CLIP_US)) }
            }
        }

    // ---------------------------------------------------------------- moving

    /** Moves a clip on a non-main track (or between non-main tracks of the same family). */
    fun move(p: Project, clipId: String, toTrackId: String?, toStartUs: Long): Project {
        val (track, clip) = p.findClip(clipId) ?: return p
        if (track.kind == TrackKind.MAIN) return p
        val target = toTrackId?.let { p.track(it) } ?: track
        val compatible = target.kind == track.kind ||
            (track.kind == TrackKind.OVERLAY && target.kind == TrackKind.TEXT && clip.kind == ClipKind.STICKER) ||
            (track.kind == TrackKind.TEXT && target.kind == TrackKind.OVERLAY && clip.kind == ClipKind.STICKER)
        if (!compatible) return p
        val moved = clip.copy(startUs = toStartUs.coerceAtLeast(0L))
        val without = replaceTrack(p, track.copy(clips = track.clips.filter { it.id != clipId }))
        val tgt = without.track(target.id)!!
        return if (isFree(tgt, moved.startUs, moved.endUs, clipId)) {
            normalize(replaceTrack(without, tgt.copy(clips = tgt.clips + moved)))
        } else {
            placeOnFreeTrack(without, target.kind, moved)
        }.let { cleanupEmptyTracks(it) }
    }

    fun reorderMain(p: Project, clipId: String, toIndex: Int): Project {
        val main = p.mainTrack
        val from = main.clips.indexOfFirst { it.id == clipId }
        if (from < 0) return p
        val list = main.clips.toMutableList()
        val c = list.removeAt(from)
        list.add(toIndex.coerceIn(0, list.size), c)
        return normalize(replaceTrack(p, pack(main.copy(clips = list))))
    }

    /** Main track -> overlay layer (keeps its time position). */
    fun moveToOverlay(p: Project, clipId: String): Project {
        val (track, clip) = p.findClip(clipId) ?: return p
        if (track.kind != TrackKind.MAIN || clip.kind == ClipKind.AUDIO) return p
        val removed = delete(p, clipId)
        return placeOnFreeTrack(removed, TrackKind.OVERLAY, clip.copy(transform = clip.transform.copy(scale = 0.6f)))
    }

    /** Overlay layer -> main track at the position closest to its start time. */
    fun moveToMain(p: Project, clipId: String): Project {
        val (track, clip) = p.findClip(clipId) ?: return p
        if (track.kind != TrackKind.OVERLAY) return p
        val without = cleanupEmptyTracks(replaceTrack(p, track.copy(clips = track.clips.filter { it.id != clipId })))
        val main = without.mainTrack
        val idx = main.clips.indexOfFirst { it.startUs + it.durationUs / 2 > clip.startUs }.let { if (it < 0) main.clips.size else it }
        val insertTime = main.clips.take(idx).sumOf { it.durationUs }
        val clips = main.clips.toMutableList().apply { add(idx, clip.copy(transform = com.zaircut.core.model.Transform(), keyframes = emptyList())) }
        return normalize(ripple(replaceTrack(without, pack(main.copy(clips = clips))), insertTime, clip.durationUs))
    }

    private fun cleanupEmptyTracks(p: Project): Project =
        p.copy(tracks = p.tracks.filter { it.kind == TrackKind.MAIN || it.kind == TrackKind.AUDIO || it.clips.isNotEmpty() })

    // ---------------------------------------------------------------- media operations

    fun replaceAsset(p: Project, clipId: String, asset: MediaAsset): Project {
        val proj = addAssets(p, listOf(asset))
        return updateClip(proj, clipId) { c ->
            when (asset.type) {
                MediaType.IMAGE -> c.copy(kind = ClipKind.IMAGE, assetId = asset.id, sourceInUs = 0L, sourceOutUs = c.durationUs, speed = 1f, speedCurve = emptyList())
                MediaType.VIDEO, MediaType.AUDIO -> {
                    val wanted = (c.durationUs * c.speed).toLong()
                    val out = minOf(asset.durationUs, wanted).coerceAtLeast(MIN_CLIP_US)
                    c.copy(kind = if (asset.type == MediaType.VIDEO) ClipKind.VIDEO else ClipKind.AUDIO, assetId = asset.id, sourceInUs = 0L, sourceOutUs = out)
                }
            }
        }
    }

    fun setSpeed(p: Project, clipId: String, speed: Float): Project =
        updateClip(p, clipId) { it.copy(speed = speed.coerceIn(SpeedCurve.MIN_SPEED, SpeedCurve.MAX_SPEED), speedCurve = emptyList(), speedCurveName = null) }

    fun setSpeedCurve(p: Project, clipId: String, name: String?, points: List<SpeedCurve.Point>): Project =
        updateClip(p, clipId) { it.copy(speedCurve = if (points.size >= 2) SpeedCurve.normalize(points) else emptyList(), speedCurveName = name, speed = 1f) }

    /** Splits at [atUs] and inserts a still image (already extracted frame) of [durationUs]. */
    fun insertFreezeFrame(p: Project, clipId: String, atUs: Long, frame: MediaAsset, durationUs: Long): Project {
        val (track, clip) = p.findClip(clipId) ?: return p
        var proj = addAssets(p, listOf(frame))
        val freeze = Clip(kind = ClipKind.IMAGE, assetId = frame.id, startUs = atUs, sourceOutUs = durationUs,
            transform = clip.transform, color = clip.color, crop = clip.crop, label = "Congelado")
        if (track.kind == TrackKind.MAIN) {
            proj = if (atUs > clip.startUs + MIN_CLIP_US / 2 && atUs < clip.endUs - MIN_CLIP_US / 2) split(proj, clipId, atUs) else proj
            val main = proj.mainTrack
            val idx = main.clips.indexOfFirst { it.startUs >= atUs - 1 }.let { if (it < 0) main.clips.size else it }
            val clips = main.clips.toMutableList().apply { add(idx, freeze) }
            proj = ripple(replaceTrack(proj, pack(main.copy(clips = clips))), atUs, durationUs)
            return normalize(proj)
        }
        return placeOnFreeTrack(proj, track.kind, freeze)
    }

    /** "Extract audio": copies the audio of a video clip to an audio track and mutes the video clip. */
    fun extractAudio(p: Project, clipId: String): Project {
        val (_, clip) = p.findClip(clipId) ?: return p
        if (clip.kind != ClipKind.VIDEO) return p
        val audio = clip.copy(id = newId(), kind = ClipKind.AUDIO, keyframes = emptyList(), label = "Audio extraído")
        val proj = updateClip(p, clipId) { it.copy(muted = true) }
        return placeOnFreeTrack(proj, TrackKind.AUDIO, audio)
    }

    fun setTrackFlag(p: Project, trackId: String, muted: Boolean? = null, hidden: Boolean? = null, locked: Boolean? = null): Project {
        val t = p.track(trackId) ?: return p
        return replaceTrack(p, t.copy(muted = muted ?: t.muted, hidden = hidden ?: t.hidden, locked = locked ?: t.locked))
    }

    /** Moves an overlay/text layer up (toward the top of the stack) or down. */
    fun moveLayer(p: Project, trackId: String, up: Boolean): Project {
        val t = p.track(trackId) ?: return p
        val same = p.tracks.filter { it.kind == t.kind }
        val i = same.indexOfFirst { it.id == trackId }
        val j = if (up) i - 1 else i + 1
        if (j !in same.indices) return p
        val swapped = same.toMutableList().apply { val tmp = this[i]; this[i] = this[j]; this[j] = tmp }
        val others = p.tracks.filter { it.kind != t.kind }
        return normalize(p.copy(tracks = others + swapped))
    }

    /** Converts timed words into separate caption clips (used by subtitles import / transcription). */
    fun captionClips(cues: List<Pair<Pair<Long, Long>, String>>, style: com.zaircut.core.model.TextStyle): List<Clip> =
        cues.map { (range, text) ->
            val (s, e) = range
            val dur = (e - s).coerceAtLeast(MIN_CLIP_US)
            Clip(kind = ClipKind.TEXT, startUs = s, sourceOutUs = dur,
                text = TextContent(text = text, style = style, isSubtitle = true, words = distributeWords(text, dur)),
                transform = com.zaircut.core.model.Transform(y = -0.7f))
        }

    /** Estimates per-word timing proportional to word length (used when the engine gives no word timings). */
    fun distributeWords(text: String, durationUs: Long): List<CaptionWord> {
        val words = text.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return emptyList()
        val weights = words.map { it.length.coerceAtLeast(1) + 1 }
        val total = weights.sum().toDouble()
        var t = 0L
        return words.mapIndexed { i, w ->
            val len = (durationUs * weights[i] / total).toLong()
            val word = CaptionWord(w, t, if (i == words.lastIndex) durationUs else t + len)
            t += len
            word
        }
    }

    fun addSubtitleTrack(p: Project, clips: List<Clip>): Project {
        if (clips.isEmpty()) return p
        val track = Track(kind = TrackKind.TEXT, name = "Subtítulos", clips = clips.sortedBy { it.startUs })
        return normalize(p.copy(tracks = listOf(track) + p.tracks))
    }
}
