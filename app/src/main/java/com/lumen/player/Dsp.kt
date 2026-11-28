package com.lumen.player

import kotlin.math.*

/** Settings shared between the UI and the audio thread. */
object EqSettings {
    val freqs = floatArrayOf(60f, 120f, 250f, 500f, 1000f, 2000f, 6000f, 12000f)
    @Volatile var gains = FloatArray(8)   // dB, replaced (never mutated) on change
    @Volatile var bass = 0f               // dB
}

/** 8 peaking filters plus a low shelf (RBJ cookbook). */
class Equalizer(private val rate: Int, private val channels: Int) {
    private class Biquad(channels: Int) {
        var b0 = 1.0; var b1 = 0.0; var b2 = 0.0; var a1 = 0.0; var a2 = 0.0
        private val z1 = DoubleArray(channels)
        private val z2 = DoubleArray(channels)
        fun set(n0: Double, n1: Double, n2: Double, d0: Double, d1: Double, d2: Double) {
            b0 = n0 / d0; b1 = n1 / d0; b2 = n2 / d0; a1 = d1 / d0; a2 = d2 / d0
        }
        fun run(x: Double, c: Int): Double {
            val y = b0 * x + z1[c]
            z1[c] = b1 * x - a1 * y + z2[c]
            z2[c] = b2 * x - a2 * y
            return y
        }
    }

    private val filters = Array(9) { Biquad(channels) }
    private var seenGains: FloatArray? = null
    private var seenBass = Float.NaN
    private var preamp = 1.0

    private fun update() {
        val g = EqSettings.gains
        val bass = EqSettings.bass
        if (g === seenGains && bass == seenBass) return
        seenGains = g; seenBass = bass
        for (i in 0 until 8) {
            val a = 10.0.pow(g[i] / 40.0)
            val w = 2 * PI * min(EqSettings.freqs[i].toDouble(), rate * 0.45) / rate
            val alpha = sin(w) / (2 * 1.1)
            filters[i].set(1 + alpha * a, -2 * cos(w), 1 - alpha * a, 1 + alpha / a, -2 * cos(w), 1 - alpha / a)
        }
        val a = 10.0.pow(bass / 40.0)
        val w = 2 * PI * 100.0 / rate
        val c = cos(w)
        val k = 2 * sqrt(a) * (sin(w) / 2 * sqrt(2.0))
        filters[8].set(
            a * ((a + 1) - (a - 1) * c + k), 2 * a * ((a - 1) - (a + 1) * c), a * ((a + 1) - (a - 1) * c - k),
            (a + 1) + (a - 1) * c + k, -2 * ((a - 1) + (a + 1) * c), (a + 1) + (a - 1) * c - k
        )
        // Leave headroom for the largest boost.
        val boost = max(0f, g.maxOrNull() ?: 0f) + bass
        preamp = 10.0.pow(-boost / 20.0)
    }

    fun process(samples: DoubleArray, count: Int) {
        update()
        for (i in 0 until count) {
            val c = i % channels
            var v = samples[i] * preamp
            for (f in filters) v = f.run(v, c)
            samples[i] = v.coerceIn(-1.0, 1.0)
        }
    }
}
