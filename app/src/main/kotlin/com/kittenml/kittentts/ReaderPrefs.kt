package com.kittenml.kittentts

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** User settings shared by the UI and the reading service. */
object ReaderPrefs {
    private lateinit var prefs: SharedPreferences

    private val _voice = MutableStateFlow<String?>(null)
    val voice: StateFlow<String?> = _voice.asStateFlow()

    private val _speed = MutableStateFlow(1.0f)
    val speed: StateFlow<Float> = _speed.asStateFlow()

    private val _fontScale = MutableStateFlow(1.0f)
    val fontScale: StateFlow<Float> = _fontScale.asStateFlow()

    private val _multiVoice = MutableStateFlow(false)
    val multiVoice: StateFlow<Boolean> = _multiVoice.asStateFlow()

    private val _emotion = MutableStateFlow(true)
    val emotion: StateFlow<Boolean> = _emotion.asStateFlow()

    private val _bass = MutableStateFlow(2.0f)
    val bass: StateFlow<Float> = _bass.asStateFlow()
    private val _treble = MutableStateFlow(-3.0f)
    val treble: StateFlow<Float> = _treble.asStateFlow()
    private val _smooth = MutableStateFlow(false)
    val smooth: StateFlow<Boolean> = _smooth.asStateFlow()

    private val _pauseScale = MutableStateFlow(1.0f)
    val pauseScale: StateFlow<Float> = _pauseScale.asStateFlow()

    fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        _voice.value = prefs.getString("voice", null)
        _speed.value = prefs.getFloat("speed", 1.0f)
        _fontScale.value = prefs.getFloat("font", 1.0f)
        _pauseScale.value = prefs.getFloat("pause", 1.0f)
        _multiVoice.value = prefs.getBoolean("multi", false)
        _emotion.value = prefs.getBoolean("emotion", true)
        _bass.value = prefs.getFloat("bass", 2.0f)
        _treble.value = prefs.getFloat("treble", -3.0f)
        _smooth.value = prefs.getBoolean("smooth", false)
    }

    fun setVoice(v: String) { _voice.value = v; prefs.edit().putString("voice", v).apply() }
    fun setSpeed(s: Float) { _speed.value = s; prefs.edit().putFloat("speed", s).apply() }
    fun setMultiVoice(on: Boolean) { _multiVoice.value = on; prefs.edit().putBoolean("multi", on).apply() }
    fun setEmotion(on: Boolean) { _emotion.value = on; prefs.edit().putBoolean("emotion", on).apply() }
    fun setBass(db: Float) { _bass.value = db; prefs.edit().putFloat("bass", db).apply() }
    fun setTreble(db: Float) { _treble.value = db; prefs.edit().putFloat("treble", db).apply() }
    fun setSmooth(on: Boolean) { _smooth.value = on; prefs.edit().putBoolean("smooth", on).apply() }
    fun resetTone() { setBass(2.0f); setTreble(-3.0f); setSmooth(false) }
    fun tone() = com.kittenml.kittentts.core.Tone(_bass.value, _treble.value, _smooth.value)
    fun setPauseScale(p: Float) { _pauseScale.value = p; prefs.edit().putFloat("pause", p).apply() }
    fun setFontScale(f: Float) { _fontScale.value = f; prefs.edit().putFloat("font", f).apply() }

    /** The saved voice if it still exists, otherwise the first available one. */
    fun effectiveVoice(available: List<String>): String? =
        _voice.value?.takeIf { it in available } ?: available.firstOrNull { it == "af_heart" } ?: available.firstOrNull()
}
