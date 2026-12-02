package com.zaircut.app.engine

import com.zaircut.core.model.Clip
import com.zaircut.core.model.Project

/**
 * Latest project as seen by the preview's render callbacks. Position, keyframes, animations, texts,
 * stickers, masks, chroma, mosaic and effect intensities are read from here on every frame, so
 * editing them only needs a frame refresh instead of rebuilding the composition. Export never uses
 * it: the exported composition reads a fixed snapshot.
 *
 * [hiddenClipId] hides one element while the editor shows a draggable copy of it.
 */
class LiveState(initial: Project) {
    @Volatile var project: Project = initial
        private set

    @Volatile private var clips: Map<String, Clip> = index(initial)

    @Volatile var hiddenClipId: String? = null
        private set

    @Volatile var version: Long = 0L
        private set

    fun update(p: Project) {
        if (p === project) return
        project = p
        clips = index(p)
        version++
    }

    fun setHidden(id: String?) {
        if (id == hiddenClipId) return
        hiddenClipId = id
        version++
    }

    fun clip(id: String): Clip? = clips[id]

    private fun index(p: Project): Map<String, Clip> {
        val m = HashMap<String, Clip>()
        for (t in p.tracks) for (c in t.clips) m[c.id] = c
        return m
    }
}
