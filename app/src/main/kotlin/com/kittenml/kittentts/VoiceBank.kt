package com.kittenml.kittentts

import android.content.Context
import com.kittenml.kittentts.core.CustomVoice
import com.kittenml.kittentts.core.Gender
import com.kittenml.kittentts.core.VoicePart
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Saves the user's custom voices (blends of built-in voices) as a small JSON file. */
object VoiceBank {

    private fun file(ctx: Context) = File(ctx.filesDir, "custom_voices.json")

    fun load(ctx: Context): List<CustomVoice> {
        val f = file(ctx)
        if (!f.exists()) return emptyList()
        return try {
            val arr = JSONArray(f.readText())
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.getJSONObject(i)
                val parts = o.getJSONArray("parts")
                val list = (0 until parts.length()).map { k ->
                    val p = parts.getJSONObject(k)
                    VoicePart(p.getString("base"), p.getDouble("weight").toFloat())
                }
                if (list.isEmpty()) null else CustomVoice(
                    name = o.getString("name"),
                    gender = runCatching { Gender.valueOf(o.getString("gender")) }.getOrDefault(Gender.UNKNOWN),
                    parts = list,
                    pitch = o.optDouble("pitch", 1.0).toFloat().coerceIn(0.75f, 1.3f),
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun save(ctx: Context, voices: List<CustomVoice>) {
        val arr = JSONArray()
        for (v in voices) {
            arr.put(JSONObject().apply {
                put("name", v.name)
                put("gender", v.gender.name)
                put("pitch", v.pitch.toDouble())
                put("parts", JSONArray().apply {
                    v.parts.forEach { p -> put(JSONObject().put("base", p.base).put("weight", p.weight.toDouble())) }
                })
            })
        }
        val tmp = File(ctx.filesDir, "custom_voices.json.tmp")
        tmp.writeText(arr.toString())
        tmp.renameTo(file(ctx))
    }
}
