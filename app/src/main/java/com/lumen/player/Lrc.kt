package com.lumen.player

data class Line(val timeMs: Long, val text: String)

private val stamp = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")

/** Parses synced lyrics in LRC format. Lines without a timestamp are ignored. */
fun parseLrc(text: String): List<Line> = text.lineSequence().flatMap { row ->
    val stamps = stamp.findAll(row).toList()
    val words = stamp.replace(row, "").trim()
    stamps.asSequence().map {
        val (m, s, f) = it.destructured
        Line(m.toLong() * 60_000 + s.toLong() * 1000 + f.padEnd(3, '0').toLong(), words)
    }
}.sortedBy { it.timeMs }.toList()
