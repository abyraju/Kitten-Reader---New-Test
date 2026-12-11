import com.kittenml.kittentts.core.*

fun testNumbers() {
    fun n(s: String) = NumberWords.expand(s)
    check("cardinal", n("I have 42 apples") == "I have forty two apples") { n("I have 42 apples") }
    check("hundreds", n("305 days") == "three hundred five days") { n("305 days") }
    check("thousands comma", n("1,250 gold") == "one thousand two hundred fifty gold") { n("1,250 gold") }
    check("millions", n("3,000,000") == "three million") { n("3,000,000") }
    check("year 1984", n("In 1984, he") == "In nineteen eighty four, he") { n("In 1984, he") }
    check("year 2025", n("in 2025.") == "in twenty twenty five.") { n("in 2025.") }
    check("year 1905", n("1905") == "nineteen oh five") { n("1905") }
    check("2000 cardinal", n("2000 gold") == "two thousand gold") { n("2000 gold") }
    check("decimal", n("3.14") == "three point one four") { n("3.14") }
    check("percent", n("50% of it") == "fifty percent of it") { n("50% of it") }
    check("ordinal", n("the 3rd floor, 21st, 12th, 40th") == "the third floor, twenty first, twelfth, fortieth") { n("the 3rd floor, 21st, 12th, 40th") }
    check("dollars", n("$5") == "five dollars") { n("$5") }
    check("dollars cents", n("$12.50") == "twelve dollars and fifty cents") { n("$12.50") }
    check("one dollar", n("$1") == "one dollar") { n("$1") }
    check("dollars k", n("$5k") == "five thousand dollars") { n("$5k") }
    check("time", n("at 10:30 sharp") == "at ten thirty sharp") { n("at 10:30 sharp") }
    check("time pm", n("3:05 pm") == "three oh five P M") { n("3:05 pm") }
    check("leading zero spelled", n("007") == "zero zero seven") { n("007") }
    check("letters+digits untouched", n("B52 bomber") == "B52 bomber") { n("B52 bomber") }
    check("no digits fast path", n("plain") == "plain")
    check("sentence end number", n("Level 7.") == "Level seven.") { n("Level 7.") }
    check("normalize integrates", SpeechText.normalize("Floor 3 costs $20.") == "Floor three costs twenty dollars.") { SpeechText.normalize("Floor 3 costs $20.") }
    check("range", SpeechText.normalize("pages 10–12").contains("ten to twelve")) { SpeechText.normalize("pages 10–12") }
}

fun testEmotion() {
    fun mood(t: String, d: Boolean, b: String? = null, a: String? = null) = Emotion.detect(t, d, b, a)
    check("whisper tag", mood("\"Be quiet,\"", true, null, " she whispered.") == Mood.WHISPER)
    check("shout tag", mood("\"Run!\"", true, null, " he shouted.") == Mood.SHOUT)
    check("caps shout", mood("\"GET OUT\"", true) == Mood.SHOUT)
    check("sad tag", mood("\"I know,\"", true, null, " she sighed.") == Mood.SOMBER)
    check("excited bang", mood("\"We did it!\"", true) == Mood.EXCITED)
    check("plain narration neutral", mood("He walked to the door.", false) == Mood.NEUTRAL)
    check("angry", mood("\"Leave.\"", true, null, " he growled.") == Mood.ANGRY)
    check("hesitant", mood("\"I just—\"", true) == Mood.TENSE)
    check("CAPS narration", mood("RUN", false) == Mood.SHOUT)
    check("NASA in sentence not shout", mood("NASA said it was fine.", false) == Mood.NEUTRAL)
}

fun testSystemAndChunks() {
    check("bracketed system", SystemText.isSystem("[Welcome, Crawler. You have 3 minutes.]"))
    check("keyword system", SystemText.isSystem("New Achievement! Early Bird"))
    check("normal para not system", !SystemText.isSystem("Carl walked down the hall."))
    check("dialogue not system", !SystemText.isSystem("\"Warning,\" she said."))
    val c = ChapterContent.fromParagraphs(listOf(
        "\"Get down!\" Carl shouted.",
        "[Level Up! You are now level 2.]",
        "Donut sighed. \"I'm so tired,\" she whispered.",
    ))
    check("system chunk speaker", c.chunks.any { it.speaker == SystemText.KEY && it.paragraph == 1 }) { c.chunks.toString() }
    check("shout mood on chunk", c.chunks.first { it.text.contains("Get down") }.mood == Mood.SHOUT) { c.chunks.map { it.mood }.toString() }
    check("whisper mood on chunk", c.chunks.first { it.text.contains("so tired") }.mood == Mood.WHISPER) { c.chunks.map { it.mood }.toString() }
    check("narration neutral chunk", c.chunks.first { it.text.startsWith("Donut sighed") }.mood == Mood.NEUTRAL)
    val cast = CastBuilder.discover(listOf(listOf("[Level Up!]", "[Quest accepted.]", "\"Hi,\" said Bob.", "\"Yo,\" said Bob.")))
    check("cast has System", cast.any { it.name == SystemText.KEY }) { cast.toString() }
    val asg = CastVoices.resolve(cast, listOf("af_a", "am_b", "af_c"), "af_a")
    check("System voice differs from narrator", asg[SystemText.KEY] != "af_a") { asg.toString() }
    check("System voiceFor", CastVoices.voiceFor(SystemText.KEY, emptyMap(), "af_a", listOf("af_a", "am_b")) == "am_b")
}

fun testVoiceMix() {
    check("54 names", KokoroVoices.NAMES.size == 54) { KokoroVoices.NAMES.size.toString() }
    check("27 english", KokoroVoices.ENGLISH.size == 28) { KokoroVoices.ENGLISH.size.toString() }
    check("ids match doc", KokoroVoices.idOf("af_heart") == 3 && KokoroVoices.idOf("am_adam") == 11 && KokoroVoices.idOf("bf_alice") == 20 && KokoroVoices.idOf("bm_lewis") == 27 && KokoroVoices.idOf("zm_yunyang") == 52 && KokoroVoices.idOf("em_santa") == 53)
    check("gender", KokoroVoices.gender("af_heart") == Gender.FEMALE && KokoroVoices.gender("bm_george") == Gender.MALE)
    check("label", KokoroVoices.label("bf_emma") == "Emma (UK, female)") { KokoroVoices.label("bf_emma") }
    check("slots", VoiceMix.customSlots(54).first() == 53 && VoiceMix.customSlots(54).last() == 28 && VoiceMix.customSlots(54).size == 26) { VoiceMix.customSlots(54).toString() }

    val n = 6
    val bb = java.nio.ByteBuffer.allocate(n * VoiceMix.ROW_BYTES).order(java.nio.ByteOrder.LITTLE_ENDIAN)
    val fb = bb.asFloatBuffer()
    for (v in 0 until n) for (i in 0 until VoiceMix.ROW) fb.put(v.toFloat() + (i % 7) * 0.001f)
    val base = bb.array()
    check("count", VoiceMix.voiceCount(base.size.toLong()) == n)
    check("bad size", VoiceMix.voiceCount(base.size.toLong() + 4) == -1)
    val mix = VoiceMix.blend(base, listOf(1 to 1f, 3 to 3f))     // 25% v1, 75% v3
    check("blend average", Math.abs(mix[0] - 2.5f) < 1e-4f && Math.abs(mix[8] - (2.5f + 0.001f)) < 1e-4f) { mix[0].toString() }
    val one = VoiceMix.blend(base, listOf(2 to 5f))
    check("single ingredient = copy", Math.abs(one[10] - 2.003f) < 1e-4f) { one[10].toString() }
    val out = VoiceMix.withBlends(base, listOf(5 to listOf(0 to 1f, 4 to 1f), 4 to listOf(5 to 1f)))
    val of = java.nio.ByteBuffer.wrap(out).order(java.nio.ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
    check("slot 5 = avg(0,4)", Math.abs(of.get(5 * VoiceMix.ROW) - 2.0f) < 1e-4f) { of.get(5 * VoiceMix.ROW).toString() }
    check("blend reads base, not edited", Math.abs(of.get(4 * VoiceMix.ROW) - 5.0f) < 1e-4f) { of.get(4 * VoiceMix.ROW).toString() }
    check("other voices untouched", Math.abs(of.get(2 * VoiceMix.ROW) - 2.0f) < 1e-4f && out.size == base.size)
    check("original not mutated", java.nio.ByteBuffer.wrap(base).order(java.nio.ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(5 * VoiceMix.ROW) == 5.0f)
    var threw = false
    try { VoiceMix.blend(base, listOf(9 to 1f)) } catch (e: IllegalArgumentException) { threw = true }
    check("out of range rejected", threw)

    val sine = FloatArray(2400) { Math.sin(2 * Math.PI * 440 * it / 24000.0).toFloat() }
    check("pitch 1 is identity", VoiceMix.pitchShift(sine, 1.0f) === sine)
    val up = VoiceMix.pitchShift(sine, 1.25f)
    check("pitch up shortens", up.size == 1920) { up.size.toString() }
    fun zc(a: FloatArray): Int { var c = 0; for (i in 1 until a.size) if (a[i - 1] < 0 && a[i] >= 0) c++; return c }
    val ratio = zc(up).toDouble() / up.size / (zc(sine).toDouble() / sine.size)
    check("pitch up raises frequency x1.25", Math.abs(ratio - 1.25) < 0.08) { ratio.toString() }
    val down = VoiceMix.pitchShift(sine, 0.8f)
    check("pitch down lengthens", down.size == 3000) { down.size.toString() }
}

fun testTrim() {
    val a = FloatArray(24000) { if (it in 6000..11999) 0.3f else 0f }
    val t = VoiceMix.trimEdges(a, 24000)
    check("trim keeps speech + 50ms each side", t.size == 6000 + 2 * 1200) { t.size.toString() }
    check("all silence -> empty", VoiceMix.trimEdges(FloatArray(100), 24000).isEmpty())
    check("no silence -> same", VoiceMix.trimEdges(FloatArray(100) { 0.5f }, 24000).size == 100)
    check("kokoro gender", CastVoices.voiceGender("af_heart") == Gender.FEMALE && CastVoices.voiceGender("bm_lewis") == Gender.MALE)
    CastVoices.genderHook = { if (it == "my:Grim") Gender.MALE else null }
    check("hook", CastVoices.voiceGender("my:Grim") == Gender.MALE)
    CastVoices.genderHook = null
}

fun testAudioFx() {
    val sr = 24000
    fun sine(f: Double, n: Int, rate: Int, a: Float = 0.5f) = FloatArray(n) { (a * Math.sin(2 * Math.PI * f * it / rate)).toFloat() }
    fun amp(x: FloatArray, f: Double, rate: Int, from: Int, to: Int): Double {           // Goertzel-style single-bin amplitude
        var re = 0.0; var im = 0.0
        for (i in from until to) { val w = 2 * Math.PI * f * i / rate; re += x[i] * Math.cos(w); im -= x[i] * Math.sin(w) }
        return 2 * Math.sqrt(re * re + im * im) / (to - from)
    }
    fun db(a: Double, b: Double) = 20 * Math.log10(a / b)

    val up = AudioFx.upsample2(sine(1000.0, 4800, sr))
    check("upsample doubles length", up.size == 9600)
    val a1 = amp(up, 1000.0, 48000, 2000, 7000)
    check("upsample keeps 1 kHz level", Math.abs(a1 - 0.5) < 0.01) { a1.toString() }
    val img = amp(up, 23000.0, 48000, 2000, 7000)
    check("image at 23 kHz is >60 dB down", db(img, a1) < -60) { db(img, a1).toString() }
    val up2 = AudioFx.upsample2(sine(9000.0, 4800, sr))
    check("9 kHz kept", Math.abs(amp(up2, 9000.0, 48000, 2000, 7000) - 0.5) < 0.02)
    check("image of 9 kHz at 15 kHz down >55 dB", db(amp(up2, 15000.0, 48000, 2000, 7000), 0.5) < -55) { db(amp(up2, 15000.0, 48000, 2000, 7000), 0.5).toString() }

    fun gainAt(f: Double, tone: Tone): Double {
        val x = sine(f, 24000, sr, 0.1f)
        val y = AudioFx.process(DecodedAudio(x, sr), tone)
        val n = y.samples.size
        return db(amp(y.samples, f, 48000, n / 4, 3 * n / 4), 0.1)
    }
    val flat = Tone(0f, 0f, false)
    check("flat tone passes 1 kHz", Math.abs(gainAt(1000.0, flat)) < 0.3) { gainAt(1000.0, flat).toString() }
    check("flat tone passes 6 kHz", Math.abs(gainAt(6000.0, flat)) < 0.4) { gainAt(6000.0, flat).toString() }
    check("high-pass removes 20 Hz", gainAt(20.0, flat) < -20) { gainAt(20.0, flat).toString() }
    val cut = Tone(0f, -6f, false)
    check("treble -6 dB at 9 kHz", Math.abs(gainAt(9000.0, cut) + 6) < 1.0) { gainAt(9000.0, cut).toString() }
    check("treble cut leaves 500 Hz alone", Math.abs(gainAt(500.0, cut)) < 0.5) { gainAt(500.0, cut).toString() }
    val bass = Tone(6f, 0f, false)
    check("bass +6 dB at 80 Hz-ish (100 Hz)", gainAt(100.0, bass) > 3.5) { gainAt(100.0, bass).toString() }
    check("bass boost leaves 2 kHz alone", Math.abs(gainAt(2000.0, bass)) < 0.5) { gainAt(2000.0, bass).toString() }
    val smooth = Tone(0f, 0f, true)
    check("smooth cuts 12 kHz", gainAt(12000.0, smooth) < -6) { gainAt(12000.0, smooth).toString() }
    check("smooth keeps 1 kHz", Math.abs(gainAt(1000.0, smooth)) < 0.5)

    val clip = FloatArray(4800) { 0.4f }
    AudioFx.fadeEdges(clip, 24000)
    check("fade starts and ends at zero", clip.first() == 0f && clip.last() == 0f && clip[2400] == 0.4f)
    val loud = floatArrayOf(0.5f, 0.95f, -1.4f, 3f)
    AudioFx.softLimit(loud)
    check("limiter bounds peaks", loud.all { Math.abs(it) <= 1.0f } && loud[0] == 0.5f) { loud.toList().toString() }
    check("empty ok", AudioFx.process(DecodedAudio(FloatArray(0), sr), Tone()).sampleRate == 48000)
    val t = System.nanoTime()
    AudioFx.process(DecodedAudio(FloatArray(24000 * 10) { (0.3 * Math.sin(it * 0.05)).toFloat() }, sr), Tone())
    val ms = (System.nanoTime() - t) / 1e6
    println("  (10 s of audio processed in ${ms.toInt()} ms)")
    check("fast enough", ms < 1500) { ms.toString() }
}

fun testWavEncode() {
    val x = FloatArray(1000) { (0.5 * Math.sin(it * 0.1)).toFloat() }
    val bytes = Wav.encode16(x, 24000)
    check("wav size", bytes.size == 44 + 2000)
    val d = Wav.decode(bytes)
    check("wav roundtrip rate", d.sampleRate == 24000)
    check("wav roundtrip samples", d.samples.size == 1000 && d.samples.indices.all { Math.abs(d.samples[it] - x[it]) < 0.001f })
}
