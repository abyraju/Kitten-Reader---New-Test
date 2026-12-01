package com.kittenml.kittentts.core

/**
 * How a line should be delivered. The voice model has no emotion control, so a mood changes
 * the *tempo* of the line (speed) and the silence after it; the speaker's voice does the rest.
 */
enum class Mood(val speed: Float, val pause: Float) {
    NEUTRAL(1.00f, 1.0f),
    SHOUT(1.10f, 1.2f),      // loud, punchy
    ANGRY(1.06f, 0.9f),      // clipped
    EXCITED(1.10f, 0.9f),    // quick, bright
    TENSE(0.94f, 1.1f),      // hesitant, nervous
    WHISPER(0.86f, 1.2f),    // slow, careful
    SOMBER(0.86f, 1.4f),     // slow, heavy
}

object Emotion {

    private fun verbs(s: String) = Regex("\\b(?:$s)\\b", RegexOption.IGNORE_CASE)

    private val WHISPER = verbs("whispered|murmured|muttered|breathed|mumbled|hushed|said quietly|said softly|said under his breath|said under her breath")
    private val SHOUT = verbs("shouted|yelled|screamed|bellowed|roared|shrieked|hollered|cried out|screeched|thundered|bawled")
    private val ANGRY = verbs("snapped|growled|hissed|snarled|spat|barked|demanded|seethed|fumed")
    private val EXCITED = verbs("squealed|cheered|exclaimed|gasped|laughed|giggled|crowed|beamed|chirped")
    private val SOMBER = verbs("sobbed|sighed|groaned|wept|moaned|whimpered|said sadly|said wearily|cried quietly")
    private val TENSE = verbs("stammered|stuttered|faltered|hesitated|swallowed|said nervously")

    /** Mood of one spoken piece. [tagBefore]/[tagAfter] are the narration right next to a quote. */
    fun detect(text: String, dialogue: Boolean, tagBefore: String?, tagAfter: String?): Mood {
        val own = text.trim()
        val tail = own.trimEnd('"', '\'', '”', '’', ')', ' ')
        val letters = own.count { it.isLetter() }
        val upper = own.count { it.isUpperCase() }
        val shoutingCaps = letters >= 2 && upper.toFloat() / letters >= 0.75f && own.any { it.isLetter() } && letters <= 80
        val bangs = own.count { it == '!' }
        val tag = ((tagAfter?.take(70) ?: "") + " " + (tagBefore?.takeLast(60) ?: "")).trim()

        if (dialogue) {
            if (WHISPER.containsMatchIn(tag)) return Mood.WHISPER
            if (SHOUT.containsMatchIn(tag) || shoutingCaps) return Mood.SHOUT
            if (ANGRY.containsMatchIn(tag)) return Mood.ANGRY
            if (SOMBER.containsMatchIn(tag)) return Mood.SOMBER
            if (TENSE.containsMatchIn(tag)) return Mood.TENSE
            if (EXCITED.containsMatchIn(tag)) return Mood.EXCITED
        }
        if (shoutingCaps && letters >= 3) return Mood.SHOUT
        if (bangs >= 2 || own.endsWith("?!") || own.endsWith("!?")) return Mood.EXCITED
        if (dialogue && bangs == 1 && own.length < 40) return Mood.EXCITED
        if (tail.endsWith("—") || tail.endsWith("–") || tail.endsWith("-") || tail.endsWith("…") || tail.endsWith("...")) {
            if (dialogue) return Mood.TENSE
        }
        return Mood.NEUTRAL
    }
}

/** The game-style "system messages" in LitRPG books: [Level Up!], Achievement unlocked, etc. */
object SystemText {
    const val KEY = "System"
    private val KEYWORDS = Regex(
        "^(?:\\*+\\s*)?(?:new\\s+)?(?:achievement|notification|warning|level\\s*up|quest|class|skill|loot\\s*box|" +
            "welcome,?\\s+(?:crawlers?|to\\s+the)|congratulations|you\\s+have\\s+(?:received|gained|reached|unlocked|died)|" +
            "system\\b|alert|reward|bonus|tutorial)\\b", RegexOption.IGNORE_CASE)

    fun isSystem(paragraph: String): Boolean {
        val t = paragraph.trim()
        if (t.length < 3 || t.length > 400) return false
        if (t.startsWith("[") && t.endsWith("]")) return true
        if (t.startsWith("[") && t.count { it == ']' } >= 1 && t.indexOf(']') >= t.length - 3) return true
        return KEYWORDS.containsMatchIn(t) && t.none { it == '"' || it == '“' }
    }
}
