package com.zaircut.core.montage

import com.zaircut.core.model.Clip
import com.zaircut.core.model.ClipKind
import com.zaircut.core.model.MarkerKind
import com.zaircut.core.model.MediaAsset
import com.zaircut.core.model.MediaType
import com.zaircut.core.model.Project
import com.zaircut.core.model.Track
import com.zaircut.core.model.TrackKind
import com.zaircut.core.model.Marker
import com.zaircut.core.timeline.TimelineOps

/**
 * Local montage planner used by Instant Mode, the template editor and the local "auto cut".
 * It is deterministic and offline: it aligns cuts to beats and picks the most "interesting" part of
 * each clip from per-second scores computed on the device (motion + loudness).
 * It is NOT a generative AI model.
 */
object AutoMontage {

    data class Shot(
        val assetId: String,
        val type: MediaType,
        val sourceInUs: Long,
        val sourceOutUs: Long,
        val score: Float = 0f,
    ) {
        val durationUs: Long get() = sourceOutUs - sourceInUs
    }

    data class Options(
        val targetDurationUs: Long = 15_000_000L,
        val minShotUs: Long = 700_000L,
        val maxShotUs: Long = 3_000_000L,
        /** Group this many beats per shot when the music is fast. */
        val beatsPerShot: Int = 2,
    )

    /** Cut times (relative to montage start) aligned to beats, respecting min/max shot length. */
    fun cutPoints(beatsUs: List<Long>, o: Options): List<Long> {
        val cuts = ArrayList<Long>()
        cuts.add(0L)
        if (beatsUs.size >= 2) {
            var last = 0L
            var count = 0
            for (b in beatsUs.filter { it > 0 && it <= o.targetDurationUs }) {
                count++
                val len = b - last
                if ((count >= o.beatsPerShot && len >= o.minShotUs) || len >= o.maxShotUs) {
                    cuts.add(b)
                    last = b
                    count = 0
                }
            }
        }
        var t = cuts.last()
        val step = (o.minShotUs + o.maxShotUs) / 2
        while (t + step <= o.targetDurationUs) {
            t += step
            cuts.add(t)
        }
        if (o.targetDurationUs - cuts.last() >= o.minShotUs) cuts.add(o.targetDurationUs)
        else if (cuts.size > 1) cuts[cuts.size - 1] = o.targetDurationUs
        return cuts.distinct().sorted()
    }

    /**
     * Builds a storyboard. [scores] maps asset id -> per-second interest in [0, 1]; missing scores mean
     * the clip is walked sequentially.
     */
    fun plan(assets: List<MediaAsset>, beatsUs: List<Long>, o: Options, scores: Map<String, FloatArray> = emptyMap()): List<Shot> {
        val usable = assets.filter { it.type != MediaType.AUDIO }
        if (usable.isEmpty()) return emptyList()
        val cuts = cutPoints(beatsUs, o)
        val cursor = HashMap<String, Long>()
        val shots = ArrayList<Shot>()
        for (i in 0 until cuts.size - 1) {
            val d = cuts[i + 1] - cuts[i]
            val a = usable[i % usable.size]
            if (a.type == MediaType.IMAGE) {
                shots.add(Shot(a.id, a.type, 0L, d, 0.5f))
                continue
            }
            val len = minOf(d, a.durationUs)
            val s = scores[a.id]
            val start = if (s != null && s.isNotEmpty()) {
                bestWindow(s, len, a.durationUs, cursor[a.id] ?: 0L)
            } else {
                val c = cursor[a.id] ?: 0L
                if (c + len <= a.durationUs) c else 0L
            }
            cursor[a.id] = start + len
            val sc = s?.let { avg(it, start, start + len) } ?: 0.5f
            shots.add(Shot(a.id, a.type, start, start + len, sc))
        }
        return shots
    }

    private fun avg(s: FloatArray, fromUs: Long, toUs: Long): Float {
        val a = (fromUs / 1_000_000).toInt().coerceIn(0, s.size - 1)
        val b = ((toUs + 999_999) / 1_000_000).toInt().coerceIn(a + 1, s.size)
        var sum = 0f
        for (i in a until b) sum += s[i]
        return sum / (b - a)
    }

    /** Highest-scoring window of [lenUs], preferring positions after [notBeforeUs] to avoid repeats. */
    private fun bestWindow(s: FloatArray, lenUs: Long, totalUs: Long, notBeforeUs: Long): Long {
        val stepUs = 250_000L
        var best = 0L
        var bestScore = -1f
        var t = 0L
        while (t + lenUs <= totalUs) {
            val penalty = if (t < notBeforeUs) 0.35f else 0f
            val sc = avg(s, t, t + lenUs) - penalty
            if (sc > bestScore) {
                bestScore = sc
                best = t
            }
            t += stepUs
        }
        return best
    }

    /** Creates the main track from [shots] and adds [music] (trimmed) plus beat markers. */
    fun apply(p: Project, shots: List<Shot>, music: MediaAsset?, beatsUs: List<Long>): Project {
        val clips = shots.map {
            Clip(kind = if (it.type == MediaType.IMAGE) ClipKind.IMAGE else ClipKind.VIDEO, assetId = it.assetId,
                sourceInUs = it.sourceInUs, sourceOutUs = it.sourceOutUs, volume = if (music != null) 0f else 1f)
        }
        val main = TimelineOps.pack(Track(kind = TrackKind.MAIN, name = "Principal", clips = clips))
        var proj = p.copy(tracks = listOf(main) + p.tracks.filter { it.kind != TrackKind.MAIN })
        val total = main.endUs
        if (music != null) {
            proj = TimelineOps.addAssets(proj, listOf(music))
            val clip = Clip(kind = ClipKind.AUDIO, assetId = music.id, startUs = 0L, sourceInUs = 0L,
                sourceOutUs = minOf(music.durationUs, total), fadeOutUs = 800_000L)
            proj = TimelineOps.placeOnFreeTrack(proj, TrackKind.AUDIO, clip)
            proj = proj.copy(markers = proj.markers.filter { it.kind != MarkerKind.BEAT } +
                beatsUs.filter { it < total }.map { Marker(timeUs = it, kind = MarkerKind.BEAT, color = 0xFF00E5FF.toInt()) })
        }
        return TimelineOps.normalize(proj)
    }

    /** Snaps main-track cuts to the nearest beat within [toleranceUs] (AI Beats "sync cuts"). */
    fun snapCutsToBeats(p: Project, beatsUs: List<Long>, toleranceUs: Long = 400_000L): Project {
        if (beatsUs.isEmpty()) return p
        var proj = p
        val main = proj.mainTrack
        for (i in 0 until main.clips.size - 1) {
            val c = proj.mainTrack.clips[i]
            val end = c.endUs
            val nearest = beatsUs.minByOrNull { kotlin.math.abs(it - end) } ?: continue
            if (kotlin.math.abs(nearest - end) <= toleranceUs && nearest - c.startUs >= TimelineOps.MIN_CLIP_US) {
                proj = TimelineOps.trimEnd(proj, c.id, nearest, null)
            }
        }
        return proj
    }
}

/**
 * Local, dictionary-based helpers for captions. They are heuristics, labeled as such in the UI,
 * and do not replace the cloud "AI Highlight" / "AI Emoji" models of other products.
 */
object CaptionHeuristics {
    private val STOP = setOf(
        "el", "la", "los", "las", "un", "una", "unos", "unas", "de", "del", "y", "o", "a", "en", "que", "por", "para", "con", "se", "su",
        "lo", "al", "es", "mi", "tu", "me", "te", "le", "no", "si", "muy", "más", "pero", "como", "este", "esta", "eso", "esa",
        "the", "a", "an", "and", "or", "of", "to", "in", "on", "for", "with", "is", "are", "was", "it", "this", "that", "my", "your", "i", "you", "we", "be",
    )

    /** Indices of words to emphasize in a caption line. */
    fun highlightWords(words: List<String>, maxFraction: Float = 0.25f): Set<Int> {
        if (words.isEmpty()) return emptySet()
        val scored = words.mapIndexed { i, raw ->
            val w = raw.trim { !it.isLetterOrDigit() }
            val lower = w.lowercase()
            var s = 0f
            if (w.any { it.isDigit() }) s += 3f
            if (w.length >= 3 && w == w.uppercase() && w.any { it.isLetter() }) s += 3f
            if (raw.endsWith("!")) s += 2f
            if (lower !in STOP) s += (w.length / 4f).coerceAtMost(2.5f)
            if (lower in STOP) s -= 5f
            i to s
        }
        val n = (words.size * maxFraction).toInt().coerceAtLeast(1)
        return scored.filter { it.second > 1.5f }.sortedByDescending { it.second }.take(n).map { it.first }.toSet()
    }

    private val EMOJI = mapOf(
        "amor" to "❤️", "love" to "❤️", "corazón" to "❤️", "fuego" to "🔥", "fire" to "🔥", "increíble" to "🤩", "amazing" to "🤩",
        "dinero" to "💰", "money" to "💰", "risa" to "😂", "jaja" to "😂", "haha" to "😂", "lol" to "😂", "triste" to "😢", "sad" to "😢",
        "comida" to "🍔", "food" to "🍔", "viaje" to "✈️", "travel" to "✈️", "playa" to "🏖️", "beach" to "🏖️", "música" to "🎵", "music" to "🎵",
        "juego" to "🎮", "game" to "🎮", "gaming" to "🎮", "gol" to "⚽", "fútbol" to "⚽", "soccer" to "⚽", "idea" to "💡", "tiempo" to "⏰",
        "time" to "⏰", "feliz" to "😄", "happy" to "😄", "gracias" to "🙏", "thanks" to "🙏", "nuevo" to "✨", "new" to "✨", "top" to "🏆",
        "ganar" to "🏆", "win" to "🏆", "perro" to "🐶", "dog" to "🐶", "gato" to "🐱", "cat" to "🐱", "sol" to "☀️", "sun" to "☀️",
        "noche" to "🌙", "night" to "🌙", "café" to "☕", "coffee" to "☕", "foto" to "📸", "photo" to "📸", "video" to "🎬", "cine" to "🎬",
        "trabajo" to "💼", "work" to "💼", "coche" to "🚗", "carro" to "🚗", "car" to "🚗", "casa" to "🏠", "home" to "🏠", "ojo" to "👀",
        "mira" to "👀", "look" to "👀", "wow" to "😮", "fiesta" to "🎉", "party" to "🎉", "cumpleaños" to "🎂", "birthday" to "🎂",
    )

    /** Suggests up to [max] emojis for a caption, with the index of the word that triggered each. */
    fun suggestEmojis(words: List<String>, max: Int = 2): List<Pair<Int, String>> =
        words.mapIndexedNotNull { i, raw -> EMOJI[raw.trim { !it.isLetterOrDigit() }.lowercase()]?.let { i to it } }
            .distinctBy { it.second }.take(max)
}
