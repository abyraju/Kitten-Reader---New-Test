package com.kittenml.kittentts.core

/** Turns digits into words so every voice says "twenty twenty five" instead of guessing. */
object NumberWords {

    private val ONES = arrayOf(
        "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven",
        "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen",
    )
    private val TENS = arrayOf("", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")
    private val SCALES = arrayOf("", " thousand", " million", " billion", " trillion")
    private val ORD_SPECIAL = mapOf(
        "one" to "first", "two" to "second", "three" to "third", "five" to "fifth", "eight" to "eighth",
        "nine" to "ninth", "twelve" to "twelfth",
    )

    private val CURRENCY = Regex("([$£€¥])\\s?(\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.(\\d{1,2}))?(?![\\d,]*\\d)\\s?(k|m|bn|million|billion|thousand)?\\b", RegexOption.IGNORE_CASE)
    private val PERCENT = Regex("(\\d[\\d,]*(?:\\.\\d+)?)\\s?%")
    private val ORDINAL = Regex("\\b(\\d[\\d,]*)(st|nd|rd|th)\\b", RegexOption.IGNORE_CASE)
    private val TIME = Regex("\\b([01]?\\d|2[0-3]):([0-5]\\d)(?:\\s?(a\\.?m\\.?|p\\.?m\\.?))?(?![\\d:])", RegexOption.IGNORE_CASE)
    private val NUMBER = Regex("(?<![\\p{L}\\d.,])(\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.(\\d+))?(?![\\d])")

    fun expand(text: String): String {
        if (text.none { it.isDigit() }) return text
        var s = text
        s = CURRENCY.replace(s) { m -> currency(m) }
        s = PERCENT.replace(s) { m -> number(m.groupValues[1]) + " percent" }
        s = ORDINAL.replace(s) { m -> ordinal(m.groupValues[1].replace(",", "").toLongOrNull() ?: return@replace m.value) }
        s = TIME.replace(s) { m -> time(m) }
        s = NUMBER.replace(s) { m ->
            val whole = m.groupValues[1]
            val frac = m.groupValues[2]
            numberFull(whole, frac, true)
        }
        return s
    }

    // ─── pieces ──────────────────────────────────────────────────────────────

    private fun currency(m: MatchResult): String {
        val sym = m.groupValues[1]
        val whole = m.groupValues[2].replace(",", "")
        val cents = m.groupValues[3]
        val suffix = m.groupValues[4].lowercase()
        val (major, minor) = when (sym) {
            "$" -> "dollars" to "cents"
            "£" -> "pounds" to "pence"
            "€" -> "euros" to "cents"
            else -> "yen" to "sen"
        }
        val n = whole.toLongOrNull() ?: return m.value
        if (suffix.isNotEmpty()) {
            val scale = when (suffix) { "k", "thousand" -> "thousand"; "m", "million" -> "million"; else -> "billion" }
            val frac = if (cents.isNotEmpty()) " point " + cents.map { ONES[it - '0'] }.joinToString(" ") else ""
            return "${cardinal(n)}$frac $scale $major"
        }
        val sb = StringBuilder()
        val one = if (n == 1L && major != "yen") major.removeSuffix("s") else major
        sb.append(cardinal(n)).append(' ').append(one)
        if (cents.isNotEmpty()) {
            val c = (cents + "0").take(2).toInt()
            if (c > 0) sb.append(" and ").append(cardinal(c.toLong())).append(' ')
                .append(if (c == 1) (if (minor == "pence") "penny" else minor.removeSuffix("s")) else minor)
        }
        return sb.toString()
    }

    private fun time(m: MatchResult): String {
        val h = m.groupValues[1].toInt()
        val min = m.groupValues[2].toInt()
        val suffix = m.groupValues[3].lowercase().replace(".", "")
        val hour = if (suffix.isNotEmpty()) (if (h % 12 == 0) 12 else h % 12) else h
        val parts = ArrayList<String>()
        parts.add(cardinal(hour.toLong()))
        if (min == 0) { /* "ten" or "ten P M" */ }
        else if (min < 10) { parts.add("oh"); parts.add(cardinal(min.toLong())) }
        else parts.add(cardinal(min.toLong()))
        if (suffix.startsWith("a")) parts.add("A M") else if (suffix.startsWith("p")) parts.add("P M")
        return parts.joinToString(" ")
    }

    private fun number(raw: String): String {
        val clean = raw.replace(",", "")
        val dot = clean.indexOf('.')
        return if (dot < 0) cardinal(clean.toLongOrNull() ?: return raw)
        else numberFull(clean.substring(0, dot), clean.substring(dot + 1), false)
    }

    private fun numberFull(whole: String, frac: String, allowYear: Boolean): String {
        val digits = whole.replace(",", "")
        val hasComma = whole.contains(',')
        val long = digits.toLongOrNull() ?: return spellDigits(digits)
        val sb = StringBuilder()
        when {
            frac.isEmpty() && !hasComma && digits.length == 4 && allowYear && isYear(long) -> sb.append(year(long.toInt()))
            digits.length > 1 && digits.startsWith("0") && frac.isEmpty() -> sb.append(spellDigits(digits))   // "007"
            digits.length >= 13 -> sb.append(spellDigits(digits))
            else -> sb.append(cardinal(long))
        }
        if (frac.isNotEmpty()) sb.append(" point ").append(frac.map { ONES[it - '0'] }.joinToString(" "))
        return sb.toString()
    }

    private fun isYear(n: Long) = n in 1100..1999 || n in 2010..2099

    private fun year(y: Int): String {
        val hi = y / 100
        val lo = y % 100
        return when {
            lo == 0 -> "${cardinal(hi.toLong())} hundred"
            lo < 10 -> "${cardinal(hi.toLong())} oh ${ONES[lo]}"
            else -> "${cardinal(hi.toLong())} ${cardinal(lo.toLong())}"
        }
    }

    private fun spellDigits(d: String) = d.filter { it.isDigit() }.map { ONES[it - '0'] }.joinToString(" ")

    fun cardinal(n: Long): String {
        if (n < 0) return "minus " + cardinal(-n)
        if (n < 20) return ONES[n.toInt()]
        if (n < 100) return TENS[(n / 10).toInt()] + if (n % 10 != 0L) " " + ONES[(n % 10).toInt()] else ""
        if (n < 1000) return ONES[(n / 100).toInt()] + " hundred" + if (n % 100 != 0L) " " + cardinal(n % 100) else ""
        var rest = n
        val groups = ArrayList<String>()
        var i = 0
        while (rest > 0 && i < SCALES.size) {
            val g = (rest % 1000).toInt()
            if (g != 0) groups.add(cardinal(g.toLong()) + SCALES[i])
            rest /= 1000
            i++
        }
        return groups.reversed().joinToString(" ")
    }

    fun ordinal(n: Long): String {
        val words = cardinal(n)
        val lastSpace = words.lastIndexOf(' ')
        val head = if (lastSpace >= 0) words.substring(0, lastSpace + 1) else ""
        val last = words.substring(lastSpace + 1)
        val ord = ORD_SPECIAL[last] ?: when {
            last.endsWith("y") -> last.dropLast(1) + "ieth"
            else -> last + "th"
        }
        return head + ord
    }
}
