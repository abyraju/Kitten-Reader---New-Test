package com.kittenml.kittentts

import android.content.Context
import android.util.Log
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.kittenml.kittentts.core.AudioFx
import com.kittenml.kittentts.core.CastVoices
import com.kittenml.kittentts.core.CustomVoice
import com.kittenml.kittentts.core.DecodedAudio
import com.kittenml.kittentts.core.Gender
import com.kittenml.kittentts.core.KokoroVoices
import com.kittenml.kittentts.core.VoiceMix
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

sealed interface EngineState {
    data class Downloading(val fraction: Float, val label: String) : EngineState
    data object Loading : EngineState
    data object Ready : EngineState
    data class Error(val message: String) : EngineState
}

class SynthesisException(message: String) : Exception(message)

/**
 * Process-wide owner of the Kokoro voice engine (sherpa-onnx). On first launch it unpacks the model
 * bundled in the app, builds the voice table (built-in voices plus the user's custom blends), loads the
 * model, and turns text into audio.
 */
object TtsRuntime {

    private const val TAG = "TtsRuntime"
    private const val ASSET_ZIP = "kokoro.zip"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow<EngineState>(EngineState.Downloading(0f, "Starting…"))
    val state: StateFlow<EngineState> = _state.asStateFlow()

    /** Voice ids: the built-in English voices, then the user's custom voices ("my:Name"). */
    private val _voices = MutableStateFlow<List<String>>(emptyList())
    val voices: StateFlow<List<String>> = _voices.asStateFlow()

    private val _customVoices = MutableStateFlow<List<CustomVoice>>(emptyList())
    val customVoices: StateFlow<List<CustomVoice>> = _customVoices.asStateFlow()

    /** True while the voice table is being rebuilt after the user edits custom voices. */
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val synthLock = Mutex()
    @Volatile private var tts: OfflineTts? = null
    private var app: Context? = null
    private var speakerCount = 0
    @Volatile private var modelStamp = ""
    private var table: Map<String, Pair<Int, Float>> = emptyMap()      // voice id → (speaker id, pitch)

    fun start(context: Context) {
        if (app != null) return
        val ctx = context.applicationContext
        app = ctx
        _customVoices.value = VoiceBank.load(ctx)
        installGenderHook()
        scope.launch { setUp(ctx) }
    }

    fun retry() {
        val ctx = app ?: return
        if (_state.value !is EngineState.Error) return
        scope.launch { setUp(ctx) }
    }

    // ─── Voices ──────────────────────────────────────────────────────────────

    /** Friendly name for a voice id ("af_heart" → "Heart (US, female)", "my:Grim" → "Grim (custom)"). */
    fun displayName(voice: String): String =
        if (voice.startsWith(CustomVoice.PREFIX)) voice.removePrefix(CustomVoice.PREFIX) + " (custom)" else KokoroVoices.label(voice)

    private fun installGenderHook() {
        CastVoices.genderHook = { id ->
            if (id.startsWith(CustomVoice.PREFIX)) _customVoices.value.firstOrNull { it.id == id }?.gender else null
        }
    }

    private fun buildTable(customs: List<CustomVoice>): Map<String, Pair<Int, Float>> {
        val out = LinkedHashMap<String, Pair<Int, Float>>()
        for (name in KokoroVoices.ENGLISH) out[name] = KokoroVoices.idOf(name) to 1.0f
        val slots = VoiceMix.customSlots(speakerCount)
        customs.take(slots.size).forEachIndexed { i, c -> out[c.id] = slots[i] to c.pitch }
        return out
    }

    /** Saves the user's custom voices and reloads the engine so they take effect. */
    suspend fun applyCustomVoices(list: List<CustomVoice>) {
        val ctx = app ?: return
        withContext(Dispatchers.IO) {
            _busy.value = true
            try {
                synthLock.withLock {
                    val max = VoiceMix.customSlots(speakerCount).size
                    val clean = list.take(max)
                    VoiceBank.save(ctx, clean)
                    _customVoices.value = clean
                    loadEngine(ctx)
                }
            } finally {
                _busy.value = false
            }
        }
    }

    // ─── Synthesis ───────────────────────────────────────────────────────────

    /** Speech ready to play: the raw voice plus the clean-up and tone settings. */
    suspend fun synthesize(text: String, voice: String, speed: Float): DecodedAudio =
        AudioFx.process(synthesizeRaw(text, voice, speed), ReaderPrefs.tone())

    /** The voice exactly as the model produces it (24 kHz), before tone shaping. One native call at a time. */
    private suspend fun synthesizeRaw(text: String, voice: String, speed: Float): DecodedAudio {
        return withContext(Dispatchers.Default) {
            synthLock.withLock {
                val engine = tts ?: throw SynthesisException("Voice engine is not ready")
                val (sid, pitch) = table[voice] ?: table[KokoroVoices.ENGLISH.first()] ?: (0 to 1.0f)
                // Raising the pitch shortens the clip, so ask the model for a slower reading to compensate.
                val gen = GenerationConfig(silenceScale = 1.0f, speed = (speed / pitch).coerceIn(0.3f, 3.0f), sid = sid)
                val audio = try {
                    engine.generateWithConfig(text, gen)
                } catch (e: Exception) {
                    throw SynthesisException("Speech failed: ${e.message}")
                }
                val trimmed = VoiceMix.trimEdges(audio.samples, audio.sampleRate)
                DecodedAudio(VoiceMix.pitchShift(trimmed, pitch), audio.sampleRate)
            }
        }
    }

    // ─── Voice samples (cached) ──────────────────────────────────────────────

    const val SAMPLE = "The old lantern flickered, and somebody whispered my name in the dark."

    /** Short audition clip of [voice]. The raw clip is kept on disk, so hearing it again is instant. */
    suspend fun preview(voice: String): DecodedAudio = AudioFx.process(previewRaw(voice), ReaderPrefs.tone())

    /** The sample exactly as the model made it (24 kHz, no tone shaping): for diagnosing sound problems. */
    suspend fun previewRaw(voice: String): DecodedAudio {
        val ctx = app ?: throw SynthesisException("Voice engine is not ready")
        val file = File(File(ctx.cacheDir, "previews"), previewKey(voice) + ".f32")
        val cached = withContext(Dispatchers.IO) { readClip(file) }
        return cached ?: synthesizeRaw(SAMPLE, voice, 1.0f).also { clip ->
            withContext(Dispatchers.IO) { writeClip(file, clip) }
        }
    }

    /** Same sound, same key: built-in voices by name, custom voices by their mix (renaming does not matter). */
    private fun previewKey(voice: String): String {
        val custom = _customVoices.value.firstOrNull { it.id == voice }
        val def = if (custom == null) voice
        else custom.parts.joinToString(";") { "${it.base}:${"%.4f".format(it.weight)}" } + "|p" + "%.3f".format(custom.pitch)
        val digest = java.security.MessageDigest.getInstance("SHA-1").digest("$modelStamp|$SAMPLE|$def".toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun readClip(f: File): DecodedAudio? = try {
        if (!f.exists()) null else {
            val bytes = f.readBytes()
            val bb = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            val rate = bb.int
            val n = (bytes.size - 4) / 4
            if (rate !in 8000..96000 || n <= 0) null else DecodedAudio(FloatArray(n).also { bb.asFloatBuffer().get(it) }, rate)
        }
    } catch (_: Exception) { null }

    private fun writeClip(f: File, clip: DecodedAudio) {
        try {
            f.parentFile?.mkdirs()
            val bb = java.nio.ByteBuffer.allocate(4 + clip.samples.size * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            bb.putInt(clip.sampleRate)
            bb.asFloatBuffer().put(clip.samples)
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeBytes(bb.array())
            tmp.renameTo(f)
            val all = f.parentFile?.listFiles { x -> x.name.endsWith(".f32") }?.sortedBy { it.lastModified() }.orEmpty()
            if (all.size > 150) all.take(all.size - 100).forEach { it.delete() }        // keep the cache small
        } catch (_: Exception) { /* a missing cache only costs time */ }
    }

    // ─── Setup ───────────────────────────────────────────────────────────────

    private fun setUp(ctx: Context) {
        _state.value = EngineState.Downloading(0f, "Starting…")
        try {
            unpack(ctx)
            _state.value = EngineState.Loading
            loadEngine(ctx)
        } catch (e: OutOfMemoryError) {
            Log.e(TAG, "Out of memory", e)
            _state.value = EngineState.Error("Not enough memory to load the voice. Close other apps and try again.")
            return
        } catch (e: UnsatisfiedLinkError) {
            Log.e(TAG, "Native library", e)
            _state.value = EngineState.Error("The voice engine library could not be loaded.\n\n${e.message}")
            return
        } catch (e: Exception) {
            Log.e(TAG, "Setup failed", e)
            _state.value = EngineState.Error("Setup failed: ${e.message}")
            return
        }
        _state.value = EngineState.Ready
    }

    private fun modelDir(ctx: Context) = File(ctx.filesDir, "kokoro")

    /** (Re)builds voices.bin from the pristine copy plus custom blends, and (re)creates the engine. */
    private fun loadEngine(ctx: Context) {
        val dir = modelDir(ctx)
        val base = File(dir, "voices_base.bin")
        require(base.exists()) { "Voice data is missing; reinstall the app." }
        val baseBytes = base.readBytes()
        val n = VoiceMix.voiceCount(baseBytes.size.toLong())
        require(n >= 30) { "voices_base.bin has an unexpected size (${baseBytes.size} bytes)" }
        speakerCount = n

        val customs = _customVoices.value
        val slots = VoiceMix.customSlots(n)
        val blends = customs.take(slots.size).mapIndexed { i, c ->
            slots[i] to c.parts.map { KokoroVoices.idOf(it.base) to it.weight }.filter { it.first in 0 until n }
        }.filter { it.second.isNotEmpty() }
        val out = if (blends.isEmpty()) baseBytes else VoiceMix.withBlends(baseBytes, blends)
        File(dir, "voices.bin").writeBytes(out)

        tts?.free()
        tts = null
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        val config = OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                kokoro = OfflineTtsKokoroModelConfig(
                    model = File(dir, "model.onnx").absolutePath,
                    voices = File(dir, "voices.bin").absolutePath,
                    tokens = File(dir, "tokens.txt").absolutePath,
                    dataDir = File(dir, "espeak-ng-data").absolutePath,
                    lexicon = listOf("lexicon-us-en.txt", "lexicon-zh.txt")
                        .map { File(dir, it) }.filter { it.exists() }.joinToString(",") { it.absolutePath },
                ),
                numThreads = threads,
                debug = false,
                provider = "cpu",
            ),
        )
        val engine = OfflineTts(assetManager = null, config = config)
        check(engine.numSpeakers() == n) { "Model has ${engine.numSpeakers()} speakers but voices.bin has $n" }
        tts = engine
        table = buildTable(customs)
        _voices.value = table.keys.toList()
        Log.i(TAG, "Engine loaded: $n speakers, ${customs.size} custom, $threads threads, ${engine.sampleRate()} Hz")
    }

    /** Unpacks assets/kokoro.zip into filesDir/kokoro once per app version. */
    private fun unpack(ctx: Context) {
        val dir = modelDir(ctx)
        val stamp = File(dir, ".stamp")
        // Identify the model package by its size, so app updates that keep the same voice start instantly.
        val version = try {
            "pkg" + ctx.assets.openFd(ASSET_ZIP).use { it.length }
        } catch (_: Exception) {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).lastUpdateTime.toString()
        }
        modelStamp = version
        if (stamp.exists() && stamp.readText() == version && File(dir, "voices_base.bin").exists()) return

        dir.deleteRecursively()
        dir.mkdirs()
        val total = try {
            ctx.assets.openFd(ASSET_ZIP).use { it.length }
        } catch (_: Exception) { 0L }
        var read = 0L
        _state.value = EngineState.Downloading(0f, "Unpacking the voice (first launch only)…")
        val root = dir.canonicalPath + File.separator
        val raw = try {
            ctx.assets.open(ASSET_ZIP)
        } catch (e: Exception) {
            throw IllegalStateException("The voice model is missing from the app. Rebuild the app.")
        }
        val counting = object : FilterInputStream(raw) {
            override fun read(): Int = super.read().also { if (it >= 0) read++ }
            override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) read += it }
        }
        var lastReport = 0L
        ZipInputStream(counting).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                val dest = File(dir, entry.name)
                require(dest.canonicalPath.startsWith(root)) { "Bad zip entry: ${entry.name}" }      // zip-slip guard
                if (entry.isDirectory) dest.mkdirs() else {
                    dest.parentFile?.mkdirs()
                    FileOutputStream(dest).use { out ->
                        val buf = ByteArray(256 * 1024)
                        while (true) {
                            val n = zip.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            if (total > 0 && read - lastReport > 2_000_000) {
                                lastReport = read
                                _state.value = EngineState.Downloading((read.toFloat() / total).coerceIn(0f, 1f), "Unpacking the voice (first launch only)…")
                            }
                        }
                    }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        for (name in listOf("model.onnx", "voices_base.bin", "tokens.txt")) {
            check(File(dir, name).exists()) { "$name is missing from the voice package" }
        }
        check(File(dir, "espeak-ng-data/phontab").exists()) { "espeak-ng-data is missing from the voice package" }
        stamp.writeText(version)
    }
}
