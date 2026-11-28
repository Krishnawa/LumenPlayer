package com.lumen.player

import java.io.DataInputStream
import java.io.InputStream

/** Reads the true source bit depth from a FLAC or WAV header. Returns 0 if unknown. */
fun readBitDepth(input: InputStream): Int = try {
    val d = DataInputStream(input)
    val head = ByteArray(12).also { d.readFully(it) }
    when (String(head, 0, 4, Charsets.US_ASCII)) {
        "fLaC" -> {
            // 12 bytes read; STREAMINFO data starts at byte 8, bit depth sits in data bytes 12-13.
            val rest = ByteArray(10).also { d.readFully(it) }
            val b20 = rest[8].toInt() and 0xff
            val b21 = rest[9].toInt() and 0xff
            (((b20 and 1) shl 4) or (b21 shr 4)) + 1
        }
        "RIFF" -> wavDepth(d)
        else -> 0
    }
} catch (e: Exception) { 0 }

private fun wavDepth(d: DataInputStream): Int {
    while (true) {
        val id = ByteArray(4).also { d.readFully(it) }
        val size = Integer.reverseBytes(d.readInt())
        if (String(id, Charsets.US_ASCII) == "fmt ") {
            val fmt = ByteArray(16).also { d.readFully(it) }
            return (fmt[14].toInt() and 0xff) or ((fmt[15].toInt() and 0xff) shl 8)
        }
        var left = size + (size and 1)
        if (left < 0) return 0
        val skip = ByteArray(4096)
        while (left > 0) { val n = minOf(left, skip.size); d.readFully(skip, 0, n); left -= n }
    }
}
