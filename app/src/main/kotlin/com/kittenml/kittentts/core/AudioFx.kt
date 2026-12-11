package com.kittenml.kittentts.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/** The listener's tone settings. Gains are in decibels; 0 leaves the sound untouched. */
data class Tone(val bassDb: Float = 2.0f, val trebleDb: Float = -3.0f, val smooth: Boolean = false)

/**
 * Cleans up and shapes the voice before it reaches the speaker:
 * proper 2x upsampling (so the phone's own, often poor, resampler is not used), rumble removal,
 * bass / treble balance, an optional smoothing filter for harsh or "metallic" voices, edge fades and a soft limiter.
 */
object AudioFx {

    // ─── Upsampling ──────────────────────────────────────────────────────────

    private const val HALF = 32                                  // filter reaches 32 output samples each way
    private val UP2: DoubleArray by lazy {
        // Windowed-sinc low-pass at the original Nyquist frequency (0.25 of the new rate), gain 2 to restore level.
        val h = DoubleArray(2 * HALF + 1)
        for (i in h.indices) {
            val n = (i - HALF).toDouble()
            val sinc = if (n == 0.0) 0.5 else sin(PI * n * 0.5) / (PI * n)
            val w = 0.42 - 0.5 * cos(2 * PI * i / (2 * HALF)) + 0.08 * cos(4 * PI * i / (2 * HALF))   // Blackman
            h[i] = 2.0 * sinc * w
        }
        h
    }

    /** Doubles the sample rate with a clean anti-imaging filter. */
    fun upsample2(x: FloatArray): FloatArray {
        if (x.isEmpty()) return x
        val h = UP2
        val out = FloatArray(x.size * 2)
        for (n in out.indices) {
            val mLo = ((n - HALF) + 1).floorDiv(2)                // smallest m with n - 2m <= HALF
            val mHi = (n + HALF).floorDiv(2)                      // largest m with n - 2m >= -HALF
            var acc = 0.0
            for (m in maxOf(mLo, 0)..minOf(mHi, x.size - 1)) acc += x[m] * h[n - 2 * m + HALF]
            out[n] = acc.toFloat()
        }
        return out
    }

    // ─── Filters (RBJ biquads) ───────────────────────────────────────────────

    private class Biquad(b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) {
        private val nb0 = b0 / a0; private val nb1 = b1 / a0; private val nb2 = b2 / a0
        private val na1 = a1 / a0; private val na2 = a2 / a0
        private var x1 = 0.0; private var x2 = 0.0; private var y1 = 0.0; private var y2 = 0.0
        fun run(x: FloatArray) {
            for (i in x.indices) {
                val v = x[i].toDouble()
                val y = nb0 * v + nb1 * x1 + nb2 * x2 - na1 * y1 - na2 * y2
                x2 = x1; x1 = v; y2 = y1; y1 = y
                x[i] = y.toFloat()
            }
        }
    }

    private fun highPass(fc: Double, fs: Double, q: Double = 0.7071): Biquad {
        val w = 2 * PI * fc / fs; val c = cos(w); val a = sin(w) / (2 * q)
        return Biquad((1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + a, -2 * c, 1 - a)
    }

    private fun lowPass(fc: Double, fs: Double, q: Double = 0.7071): Biquad {
        val w = 2 * PI * fc / fs; val c = cos(w); val a = sin(w) / (2 * q)
        return Biquad((1 - c) / 2, 1 - c, (1 - c) / 2, 1 + a, -2 * c, 1 - a)
    }

    private fun lowShelf(fc: Double, gainDb: Double, fs: Double): Biquad {
        val aa = 10.0.pow(gainDb / 40); val w = 2 * PI * fc / fs; val c = cos(w); val s = sin(w)
        val beta = 2 * sqrt(aa) * (s / 2 * sqrt(2.0))       // slope S = 1
        return Biquad(
            aa * ((aa + 1) - (aa - 1) * c + beta), 2 * aa * ((aa - 1) - (aa + 1) * c), aa * ((aa + 1) - (aa - 1) * c - beta),
            (aa + 1) + (aa - 1) * c + beta, -2 * ((aa - 1) + (aa + 1) * c), (aa + 1) + (aa - 1) * c - beta,
        )
    }

    private fun highShelf(fc: Double, gainDb: Double, fs: Double): Biquad {
        val aa = 10.0.pow(gainDb / 40); val w = 2 * PI * fc / fs; val c = cos(w); val s = sin(w)
        val beta = 2 * sqrt(aa) * (s / 2 * sqrt(2.0))
        return Biquad(
            aa * ((aa + 1) + (aa - 1) * c + beta), -2 * aa * ((aa - 1) + (aa + 1) * c), aa * ((aa + 1) + (aa - 1) * c - beta),
            (aa + 1) - (aa - 1) * c + beta, 2 * ((aa - 1) - (aa + 1) * c), (aa + 1) - (aa - 1) * c - beta,
        )
    }

    // ─── Whole chain ─────────────────────────────────────────────────────────

    /** Fades the first and last [ms] milliseconds so a clip never starts or ends with a click. */
    fun fadeEdges(x: FloatArray, sampleRate: Int, ms: Int = 8) {
        val n = minOf(sampleRate * ms / 1000, x.size / 2)
        for (i in 0 until n) {
            val g = (0.5 - 0.5 * cos(PI * i / n)).toFloat()
            x[i] *= g
            x[x.size - 1 - i] *= g
        }
    }

    /** Transparent below 0.9, then gently rounds peaks so loud syllables never clip. */
    fun softLimit(x: FloatArray) {
        for (i in x.indices) {
            val v = x[i]
            val a = abs(v)
            if (a > 0.9f) x[i] = Math.signum(v) * (0.9f + 0.1f * tanh((a - 0.9f) / 0.1f))
        }
    }

    /** The full chain. Returns audio at twice the input rate. */
    fun process(audio: DecodedAudio, tone: Tone): DecodedAudio {
        if (audio.samples.isEmpty()) return DecodedAudio(audio.samples, audio.sampleRate * 2)
        val x = upsample2(audio.samples)
        val fs = audio.sampleRate * 2.0
        highPass(70.0, fs).run(x)
        if (tone.bassDb != 0f) lowShelf(160.0, tone.bassDb.toDouble(), fs).run(x)
        if (tone.trebleDb != 0f) highShelf(4500.0, tone.trebleDb.toDouble(), fs).run(x)
        if (tone.smooth) { lowPass(9000.0, fs).run(x); highShelf(3000.0, -2.0, fs).run(x) }
        fadeEdges(x, audio.sampleRate * 2)
        softLimit(x)
        return DecodedAudio(x, audio.sampleRate * 2)
    }
}
