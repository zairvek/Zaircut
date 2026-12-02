package com.zaircut.core.subtitle

import com.zaircut.core.model.ClipKind
import com.zaircut.core.model.Project
import com.zaircut.core.model.TrackKind

/** SRT and WebVTT import/export. */
object Subtitles {

    data class Cue(val startUs: Long, val endUs: Long, val text: String)

    private val TIME = Regex("""(?:(\d+):)?(\d{1,2}):(\d{2})[.,](\d{1,3})""")

    fun parseTime(s: String): Long? {
        val m = TIME.find(s.trim()) ?: return null
        val h = m.groupValues[1].ifEmpty { "0" }.toLong()
        val min = m.groupValues[2].toLong()
        val sec = m.groupValues[3].toLong()
        val msStr = m.groupValues[4].padEnd(3, '0')
        val ms = msStr.toLong()
        return ((h * 3600 + min * 60 + sec) * 1000 + ms) * 1000
    }

    fun formatTime(us: Long, vtt: Boolean): String {
        val totalMs = (us / 1000).coerceAtLeast(0)
        val h = totalMs / 3_600_000
        val m = (totalMs / 60_000) % 60
        val s = (totalMs / 1000) % 60
        val ms = totalMs % 1000
        val sep = if (vtt) '.' else ','
        return String.format("%02d:%02d:%02d%c%03d", h, m, s, sep, ms)
    }

    /** Parses SRT or VTT (auto-detected). Styling tags are stripped. */
    fun parse(content: String): List<Cue> {
        val text = content.replace("﻿", "").replace("\r\n", "\n").replace('\r', '\n')
        val blocks = text.split(Regex("\n\\s*\n"))
        val cues = ArrayList<Cue>()
        for (block in blocks) {
            val lines = block.lines().filter { it.isNotBlank() }
            val timeIdx = lines.indexOfFirst { it.contains("-->") }
            if (timeIdx < 0) continue
            val parts = lines[timeIdx].split("-->")
            if (parts.size < 2) continue
            val start = parseTime(parts[0]) ?: continue
            val end = parseTime(parts[1].trim().split(Regex("\\s+"))[0]) ?: continue
            val body = lines.drop(timeIdx + 1).joinToString("\n") { stripTags(it) }.trim()
            if (body.isNotEmpty() && end > start) cues.add(Cue(start, end, body))
        }
        return cues.sortedBy { it.startUs }
    }

    private fun stripTags(s: String) = s.replace(Regex("<[^>]+>"), "").replace(Regex("\\{\\\\[^}]*\\}"), "")

    fun toSrt(cues: List<Cue>): String = buildString {
        cues.forEachIndexed { i, c ->
            append(i + 1).append('\n')
            append(formatTime(c.startUs, false)).append(" --> ").append(formatTime(c.endUs, false)).append('\n')
            append(c.text).append("\n\n")
        }
    }

    fun toVtt(cues: List<Cue>): String = buildString {
        append("WEBVTT\n\n")
        cues.forEach { c ->
            append(formatTime(c.startUs, true)).append(" --> ").append(formatTime(c.endUs, true)).append('\n')
            append(c.text).append("\n\n")
        }
    }

    /** Collects subtitle clips (and plain text clips if [includeTitles]) from the project. */
    fun fromProject(p: Project, includeTitles: Boolean = false): List<Cue> =
        p.tracks.filter { it.kind == TrackKind.TEXT }
            .flatMap { it.clips }
            .filter { it.kind == ClipKind.TEXT && it.text != null && (includeTitles || it.text.isSubtitle) }
            .map { c ->
                val t = c.text!!
                val body = if (t.secondaryText.isNullOrBlank()) t.text else t.text + "\n" + t.secondaryText
                Cue(c.startUs, c.endUs, body)
            }
            .sortedBy { it.startUs }
}
