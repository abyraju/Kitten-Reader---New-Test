package com.kittenml.kittentts.core

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The 54 speaker names of sherpa-onnx's `kokoro-multi-lang-v1_0` package, by speaker id. */
object KokoroVoices {
    val NAMES: List<String> = (
        "af_alloy af_aoede af_bella af_heart af_jessica af_kore af_nicole af_nova af_river af_sarah af_sky " +
        "am_adam am_echo am_eric am_fenrir am_liam am_michael am_onyx am_puck am_santa " +
        "bf_alice bf_emma bf_isabella bf_lily bm_daniel bm_fable bm_george bm_lewis " +
        "ef_dora em_alex ff_siwis hf_alpha hf_beta hm_omega hm_psi if_sara im_nicola jf_alpha jf_gongitsune jf_nezumi " +
        "jf_tebukuro jm_kumo pf_dora pm_alex pm_santa zf_xiaobei zf_xiaoni zf_xiaoxiao zf_xiaoyi zm_yunjian zm_yunxi " +
        "zm_yunxia zm_yunyang em_santa"
        ).split(' ')

    /** English voices (American + British), the only ones the reader offers. */
    val ENGLISH: List<String> = NAMES.filter { it.startsWith("af_") || it.startsWith("am_") || it.startsWith("bf_") || it.startsWith("bm_") }

    fun idOf(name: String): Int = NAMES.indexOf(name)

    fun gender(name: String): Gender = when {
        name.length > 1 && name[1] == 'f' -> Gender.FEMALE
        name.length > 1 && name[1] == 'm' -> Gender.MALE
        else -> Gender.UNKNOWN
    }

    /** "af_heart" → "Heart (US, female)". */
    fun label(name: String): String {
        val who = name.substringAfter('_').replaceFirstChar { it.uppercase() }
        val accent = if (name.startsWith("b")) "UK" else "US"
        val g = when (gender(name)) { Gender.FEMALE -> "female"; Gender.MALE -> "male"; else -> "" }
        return "$who ($accent, $g)"
    }
}

/** One ingredient of a custom voice. */
data class VoicePart(val base: String, val weight: Float)

/** A voice the user designed: a weighted mix of built-in voices plus a pitch change. */
data class CustomVoice(
    val name: String,
    val gender: Gender,
    val parts: List<VoicePart>,
    val pitch: Float = 1.0f,
) {
    /** The id used everywhere a voice is chosen (settings, cast overrides). */
    val id: String get() = PREFIX + name

    companion object { const val PREFIX = "my:" }
}

/** Blends Kokoro voice style tables and writes them into a `voices.bin`. */
object VoiceMix {
    const val STYLES = 510          // style vectors per voice (one per input length)
    const val DIM = 256
    const val ROW = STYLES * DIM    // floats per voice
    const val ROW_BYTES = ROW * 4

    /** Number of voices stored in a voices.bin of [bytes] bytes, or -1 if the size is not a whole number of voices. */
    fun voiceCount(bytes: Long): Int = if (bytes > 0 && bytes % ROW_BYTES == 0L) (bytes / ROW_BYTES).toInt() else -1

    /** Weighted average of voices (weights are normalised to sum to 1). */
    fun blend(voices: ByteArray, parts: List<Pair<Int, Float>>): FloatArray {
        require(parts.isNotEmpty()) { "A voice needs at least one ingredient" }
        val n = voiceCount(voices.size.toLong())
        require(n > 0) { "voices.bin has an unexpected size" }
        val total = parts.sumOf { it.second.coerceAtLeast(0f).toDouble() }.toFloat()
        val src = ByteBuffer.wrap(voices).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        val out = FloatArray(ROW)
        for ((sid, w0) in parts) {
            require(sid in 0 until n) { "Voice id $sid is outside this model" }
            val w = if (total <= 0f) 1f / parts.size else w0.coerceAtLeast(0f) / total
            if (w == 0f) continue
            val base = sid * ROW
            for (i in 0 until ROW) out[i] += src.get(base + i) * w
        }
        return out
    }

    /**
     * Returns a copy of [base] where the voices at [slots] are replaced by custom blends.
     * Each entry is (slot id, ingredients as (voice id, weight)). Ingredients are always read from [base],
     * so a blend can never use another blend by accident.
     */
    fun withBlends(base: ByteArray, blends: List<Pair<Int, List<Pair<Int, Float>>>>): ByteArray {
        val out = base.copyOf()
        val dst = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        for ((slot, parts) in blends) {
            val n = voiceCount(base.size.toLong())
            require(slot in 0 until n) { "Slot $slot is outside this model" }
            dst.position(slot * ROW)
            dst.put(blend(base, parts))
        }
        return out
    }

    /**
     * Raises (>1) or lowers (<1) the pitch by resampling; this also changes the duration,
     * which the caller compensates for by asking the model for speed / pitch.
     */
    fun pitchShift(samples: FloatArray, pitch: Float): FloatArray {
        if (pitch == 1.0f || samples.size < 2) return samples
        val p = pitch.coerceIn(0.5f, 2.0f)
        val outLen = (samples.size / p).toInt().coerceAtLeast(1)
        val out = FloatArray(outLen)
        for (i in 0 until outLen) {
            val pos = i * p.toDouble()
            val i0 = pos.toInt().coerceAtMost(samples.size - 1)
            val i1 = (i0 + 1).coerceAtMost(samples.size - 1)
            val f = (pos - i0).toFloat()
            out[i] = samples[i0] * (1f - f) + samples[i1] * f
        }
        return out
    }

    /**
     * Cuts the near-silent start and end the model leaves around each clip, keeping [keepMs] of room,
     * so the app alone decides how long each pause is.
     */
    fun trimEdges(samples: FloatArray, sampleRate: Int, keepMs: Int = 50, threshold: Float = 0.002f): FloatArray {
        if (samples.isEmpty()) return samples
        var first = 0
        while (first < samples.size && Math.abs(samples[first]) < threshold) first++
        if (first == samples.size) return FloatArray(0)
        var last = samples.size - 1
        while (last > first && Math.abs(samples[last]) < threshold) last--
        val keep = sampleRate * keepMs / 1000
        val from = (first - keep).coerceAtLeast(0)
        val to = (last + keep + 1).coerceAtMost(samples.size)
        return if (from == 0 && to == samples.size) samples else samples.copyOfRange(from, to)
    }

    /** Free slots for custom voices: the highest non-English ids first, so English voices are never touched. */
    fun customSlots(count: Int): List<Int> {
        val firstSafe = KokoroVoices.NAMES.indexOfLast { it.startsWith("bm_") } + 1
        return (count - 1 downTo firstSafe).toList()
    }
}
