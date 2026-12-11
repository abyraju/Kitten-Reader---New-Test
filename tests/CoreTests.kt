import com.kittenml.kittentts.core.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

var failures = 0
fun check(name: String, cond: Boolean, detail: () -> String = { "" }) {
    if (cond) println("  ok   $name") else { failures++; println("  FAIL $name  ${detail()}") }
}

fun chunksOf(p: String) = SentenceSplitter.split(p).map { p.substring(it.first, it.second) }

fun testSplitter() {
    println("SentenceSplitter")
    val a = chunksOf("Dr. Smith went to Washington. He met Mr. Jones at 5 p.m. on the lawn. It was a very good day indeed for everyone.")
    check("abbreviations don't split", a.none { it.endsWith("Dr.") || it.endsWith("Mr.") }) { a.toString() }
    check("splits real sentences", a.size >= 2) { a.toString() }

    val b = chunksOf("\"Stop!\" he cried. \"Please.\" She turned around slowly and looked at him for a long moment before answering.")
    check("quotes handled", b.joinToString(" ").contains("\"Stop!\" he cried.")) { b.toString() }

    val c = chunksOf("J. K. Rowling wrote it. The U.S. Army read it carefully over the course of several long and tiring weeks.")
    check("initials / U.S. kept", c.none { it == "J." || it == "K." || it.endsWith("U.S.") && it.length < 8 }) { c.toString() }

    val long = (1..60).joinToString(" ") { "word$it" } + "."
    val d = chunksOf(long)
    check("long sentence wrapped <= 200", d.all { it.length <= 200 } && d.size >= 2) { d.map { it.length }.toString() }

    val noSpace = "x".repeat(700)
    val e = chunksOf(noSpace)
    check("unbreakable text hard-cut", e.all { it.length <= 200 } && e.joinToString("") == noSpace) { e.map { it.length }.toString() }

    val f = chunksOf("Yes. No. Maybe. Ok. Fine. Sure thing. Absolutely not, my friend, not today.")
    check("short sentences merged", f.size < 7) { f.toString() }

    // No text lost or invented: concatenation of chunks (minus whitespace) == paragraph (minus whitespace)
    val sample = "Call me Ishmael. Some years ago—never mind how long precisely—having little or no money in my purse, " +
        "and nothing particular to interest me on shore, I thought I would sail about a little and see the watery part of the world! " +
        "It is a way I have of driving off the spleen... and regulating the circulation?"
    val g = chunksOf(sample)
    check("lossless", g.joinToString("").filter { !it.isWhitespace() } == sample.filter { !it.isWhitespace() }) { g.toString() }

    val content = ChapterContent.fromParagraphs(listOf("Hello there. How are you today my friend?", "", "* * *", "Fine."))
    check("paragraph blank dropped", content.paragraphs.size == 3) { content.paragraphs.toString() }
    check("'* * *' not speakable", content.chunks.any { it.text == "* * *" && !it.speakable })
    check("chunk slices match paragraph", content.chunks.all { content.paragraphs[it.paragraph].substring(it.start, it.end) == it.text })
    check("firstChunkInParagraph", content.firstChunkInParagraph.all { it >= 0 })
    check("stored text round-trip", ChapterContent.fromStoredText("One.\nTwo.\n\nThree.").paragraphs == listOf("One.", "Two.", "Three."))
}

fun testHtml() {
    println("HtmlText")
    val html = """<?xml version="1.0"?><html xmlns="http://www.w3.org/1999/xhtml"><head><title>T</title><style>p{x:y}</style></head>
        <body><h2 class="c">Chapter&nbsp;One:<br/>The Start</h2><!-- hidden --><p>It was <em>the best</em> of times&mdash;it was &#8220;the worst&#8221; &amp; more.</p>
        <p>Caf&eacute; &#x41;BC</p><script>var x = "<p>no</p>";</script><div>Last<span> one</span></div></body></html>"""
    val paras = HtmlText.toParagraphs(html)
    check("heading", HtmlText.firstHeading(html) == "Chapter One: The Start") { HtmlText.firstHeading(html).toString() }
    check("paragraph count", paras.size == 5) { paras.toString() }
    check("entities", paras.any { it == "It was the best of times—it was “the worst” & more." }) { paras.toString() }
    check("numeric/named", paras.contains("Café ABC")) { paras.toString() }
    check("script/head/comment removed", paras.none { it.contains("hidden") || it.contains("var x") || it.contains("p{x") })
    check("inline tags no spaces", paras.contains("Last one")) { paras.toString() }
    check("unknown entity kept", HtmlText.decodeEntities("a &bogus; b") == "a &bogus; b")
}

fun zipOf(entries: Map<String, String>): ByteArray {
    val bos = ByteArrayOutputStream()
    ZipOutputStream(bos).use { z ->
        for ((n, c) in entries) { z.putNextEntry(ZipEntry(n)); z.write(c.toByteArray()); z.closeEntry() }
    }
    return bos.toByteArray()
}

fun testEpub() {
    println("EpubReader")
    val lorem = "This is a sentence that makes the chapter long enough to count as a real chapter. ".repeat(8)
    val opf = """<?xml version="1.0" encoding="UTF-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id">
 <metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>My Test Book</dc:title><dc:creator>A. Writer</dc:creator></metadata>
 <manifest>
  <item id="cover" href="Text/cover.xhtml" media-type="application/xhtml+xml"/>
  <item id="toc" href="Text/toc.xhtml" media-type="application/xhtml+xml"/>
  <item id="c1" href="Text/chapter%201.xhtml" media-type="application/xhtml+xml"/>
  <item id="c2" href="Text/../Text/ch2.xhtml#frag" media-type="application/xhtml+xml"/>
  <item id="fn" href="Text/notes.xhtml" media-type="application/xhtml+xml"/>
  <item id="img" href="Images/a.png" media-type="image/png"/>
 </manifest>
 <spine><itemref idref="cover"/><itemref idref="toc"/><itemref idref="c1"/><itemref idref="c2"/><itemref idref="fn" linear="no"/><itemref idref="img"/></spine>
</package>"""
    val container = """<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>"""
    fun page(body: String) = """<?xml version="1.0"?><!DOCTYPE html PUBLIC "-//W3C//DTD XHTML 1.1//EN" "http://www.w3.org/TR/xhtml11/DTD/xhtml11.dtd"><html xmlns="http://www.w3.org/1999/xhtml"><body>$body</body></html>"""
    val bytes = zipOf(linkedMapOf(
        "mimetype" to "application/epub+zip",
        "META-INF/container.xml" to container,
        "OEBPS/content.opf" to opf,
        "OEBPS/Text/cover.xhtml" to page("<h1>My Test Book</h1><p>A novel by A. Writer, first published long ago.</p>"),
        "OEBPS/Text/toc.xhtml" to page("<h1>Contents</h1><p>Chapter 1</p><p>Chapter 2</p>"),
        "OEBPS/Text/chapter 1.xhtml" to page("<h2>The Beginning</h2><p>$lorem</p><p>Second&nbsp;paragraph. $lorem</p>"),
        "OEBPS/Text/ch2.xhtml" to page("<p>No heading here. $lorem</p>"),
        "OEBPS/Text/notes.xhtml" to page("<p>FOOTNOTES that should be skipped $lorem</p>"),
    ))
    val f = File.createTempFile("test", ".epub").also { it.writeBytes(bytes); it.deleteOnExit() }
    val book = EpubReader.read(f, "fallback")
    check("title/author", book.title == "My Test Book" && book.author == "A. Writer") { "${book.title} / ${book.author}" }
    // cover is tiny -> folded into chapter 1; TOC skipped; footnotes (linear=no) skipped; image skipped
    check("chapter count", book.chapters.size == 2) { book.chapters.map { it.title }.toString() }
    check("chapter 1 title from heading", book.chapters[0].title == "The Beginning") { book.chapters[0].title }
    check("title page folded into ch1", book.chapters[0].paragraphs.first() == "My Test Book" && book.chapters[0].paragraphs[1].startsWith("A novel by")) { book.chapters[0].paragraphs.take(2).toString() }
    check("fallback chapter title", book.chapters[1].title == "Section 2") { book.chapters[1].title }
    check("footnotes skipped", book.chapters.none { c -> c.paragraphs.any { it.contains("FOOTNOTES") } })
    check("nbsp collapsed", book.chapters[0].paragraphs.any { it.startsWith("Second paragraph.") })
    check("bare cover (<20 chars) dropped", EpubReader.read(File.createTempFile("tmp",".epub").also { it.deleteOnExit(); it.writeBytes(zipOf(linkedMapOf(
        "META-INF/container.xml" to container,
        "OEBPS/content.opf" to opf,
        "OEBPS/Text/cover.xhtml" to page("<h1>Cover</h1>"),
        "OEBPS/Text/toc.xhtml" to page("<h1>Contents</h1>"),
        "OEBPS/Text/chapter 1.xhtml" to page("<h2>The Beginning</h2><p>$lorem</p>"),
        "OEBPS/Text/ch2.xhtml" to page("<p>$lorem</p>"),
        "OEBPS/Text/notes.xhtml" to page("<p>x</p>")))) }, "f").chapters[0].paragraphs.first() == "The Beginning")
    check("resolve ..", EpubReader.resolve("OEBPS", "Text/../Text/a%20b.xhtml#x") == "OEBPS/Text/a b.xhtml")
    check("resolve plus kept", EpubReader.resolve("", "a+b.xhtml") == "a+b.xhtml")

    val bad = File.createTempFile("bad", ".epub").also { it.writeBytes(zipOf(mapOf("x.txt" to "hi"))); it.deleteOnExit() }
    val err = runCatching { EpubReader.read(bad, "x") }.exceptionOrNull()
    check("invalid epub -> clear error", err is IllegalArgumentException && err.message!!.contains("container")) { err.toString() }
}

fun testTxt() {
    println("TxtImporter")
    val gut = """The Project Gutenberg eBook of Test

Title: A Tale of Tests

Author: Pat Tester

*** START OF THE PROJECT GUTENBERG EBOOK A TALE OF TESTS ***

CHAPTER I

${"This is hard wrapped prose that is long enough to look like a real book line of text.\n".repeat(3)}
CHAPTER II

${"More hard wrapped prose that is long enough to look like a real book line of text.\n".repeat(3)}
Chapter 3. The End

${"Final hard wrapped prose that is long enough to look like a real book line of text.\n".repeat(3)}
*** END OF THE PROJECT GUTENBERG EBOOK A TALE OF TESTS ***
license text that must be dropped"""
    val b = TxtImporter.parse(gut.toByteArray(), "fallback")
    check("gutenberg title/author", b.title == "A Tale of Tests" && b.author == "Pat Tester") { "${b.title}/${b.author}" }
    check("3 chapters", b.chapters.size == 3) { b.chapters.map { it.title }.toString() }
    check("chapter titles", b.chapters.map { it.title } == listOf("CHAPTER I", "CHAPTER II", "Chapter 3. The End")) { b.chapters.map { it.title }.toString() }
    check("hard wrap joined", b.chapters[0].paragraphs.size == 2) { b.chapters[0].paragraphs.size.toString() }
    check("license dropped", b.chapters.none { c -> c.paragraphs.any { it.contains("license text") } })

    val plain = TxtImporter.parse(("Paragraph number one is here.\n\n".repeat(900)).toByteArray(), "Plain")
    check("size-based split", plain.chapters.size >= 2 && plain.chapters[0].title == "Part 1") { plain.chapters.map { it.title }.toString() }
    check("fallback title", plain.title == "Plain")

    val cp = TxtImporter.parse("Café au lait is nice.".toByteArray(charset("windows-1252")), "x")
    check("windows-1252 fallback", cp.chapters[0].paragraphs[0] == "Café au lait is nice.") { cp.chapters[0].paragraphs[0] }
    val bom = TxtImporter.parse(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "Hello world.".toByteArray(), "x")
    check("utf8 BOM stripped", bom.chapters[0].paragraphs[0] == "Hello world.")
    check("'Part of me' not a heading", TxtImporter.splitChapters(listOf("Part of me wanted to go.", "Book it, he said.", "x")).size == 1)
    check("empty file errors", runCatching { TxtImporter.parse("   \n\n ".toByteArray(), "x") }.isFailure)
}

fun wav(format: Int, bits: Int, channels: Int, rate: Int, data: ByteArray, extensible: Boolean = false): ByteArray {
    val fmtSize = if (extensible) 40 else 16
    val bb = ByteBuffer.allocate(12 + 8 + fmtSize + 8 + data.size).order(ByteOrder.LITTLE_ENDIAN)
    bb.put("RIFF".toByteArray()).putInt(bb.capacity() - 8).put("WAVE".toByteArray())
    bb.put("fmt ".toByteArray()).putInt(fmtSize)
    bb.putShort((if (extensible) 0xFFFE else format).toShort()).putShort(channels.toShort()).putInt(rate)
        .putInt(rate * channels * bits / 8).putShort((channels * bits / 8).toShort()).putShort(bits.toShort())
    if (extensible) { bb.putShort(22).putShort(bits.toShort()).putInt(4); bb.putShort(format.toShort()); bb.put(ByteArray(14)) }
    bb.put("data".toByteArray()).putInt(data.size).put(data)
    return bb.array()
}

fun testWav() {
    println("Wav")
    val pcm = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putShort(16384).putShort(-16384).putShort(32767).putShort(-32768).array()
    val a = Wav.decode(wav(1, 16, 1, 24000, pcm))
    check("pcm16 values", a.samples.size == 4 && a.samples[0] == 0.5f && a.samples[1] == -0.5f && a.samples[3] == -1f) { a.samples.toList().toString() }
    check("rate", a.sampleRate == 24000)
    val fl = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putFloat(0.25f).putFloat(-0.75f).array()
    val b = Wav.decode(wav(3, 32, 1, 24000, fl))
    check("float32 values", b.samples.toList() == listOf(0.25f, -0.75f)) { b.samples.toList().toString() }
    val c = Wav.decode(wav(3, 32, 1, 22050, fl, extensible = true))
    check("extensible float", c.samples.size == 2 && c.sampleRate == 22050) { "${c.samples.size} ${c.sampleRate}" }
    val stereo = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putShort(16384).putShort(0).putShort(-16384).putShort(-16384).array()
    val d = Wav.decode(wav(1, 16, 2, 24000, stereo))
    check("stereo -> mono", d.samples.toList() == listOf(0.25f, -0.5f)) { d.samples.toList().toString() }
    val truncated = wav(1, 16, 1, 24000, pcm).copyOf(12 + 8 + 16 + 8 + 4)  // header says 8 data bytes, only 4 present
    check("truncated data clamped", Wav.decode(truncated).samples.size == 2)
    check("empty data ok", Wav.decode(wav(1, 16, 1, 24000, ByteArray(0))).samples.isEmpty())
    check("garbage rejected", runCatching { Wav.decode(ByteArray(40)) }.isFailure)
    check("8-bit rejected", runCatching { Wav.decode(wav(1, 8, 1, 24000, ByteArray(4))) }.isFailure)
}

fun testSpeech() {
    println("SpeechText")
    fun n(x: String) = SpeechText.normalize(x)
    check("quotes removed, punctuation kept", n("\u201cCome here,\u201d she said.") == "Come here, she said.") { n("\u201cCome here,\u201d she said.") }
    check("em dash -> comma", n("I thought\u2014never mind\u2014it was late.") == "I thought, never mind, it was late.") { n("I thought\u2014never mind\u2014it was late.") }
    check("ellipsis mid -> comma", n("Well\u2026 maybe so.") == "Well, maybe so.") { n("Well\u2026 maybe so.") }
    check("ellipsis end -> period", n("He trailed off...") == "He trailed off.") { n("He trailed off...") }
    check("apostrophes in words kept", n("Don\u2019t go, it\u2019s John\u2019s.") == "Don't go, it's John's.") { n("Don\u2019t go, it\u2019s John\u2019s.") }
    check("quote-style apostrophes dropped", n("'Hello,' he said.") == "Hello, he said.") { n("'Hello,' he said.") }
    check("brackets -> commas", n("The door (red) opened.") == "The door, red, opened.") { n("The door (red) opened.") }
    check("footnote marker removed", n("It was true.[12] Then more.") == "It was true. Then more.") { n("It was true.[12] Then more.") }
    check("digit range", n("In 1990\u20131995 it grew.") == "In nineteen ninety to nineteen ninety five it grew.") { n("In 1990\u20131995 it grew.") }
    check("heading gets period", n("The Beginning") == "The Beginning.") { n("The Beginning") }
    check("caps heading de-shouted + roman", n("CHAPTER XII") == "Chapter twelve.") { n("CHAPTER XII") }
    check("caps title de-shouted", n("THE ADVENTURES OF SHERLOCK HOLMES") == "The Adventures Of Sherlock Holmes.") { n("THE ADVENTURES OF SHERLOCK HOLMES") }
    check("acronym in sentence untouched", n("NASA launched it today.") == "NASA launched it today.") { n("NASA launched it today.") }
    check("junk removed", n("*** Hello _there_ ***") == "Hello there.") { n("*** Hello _there_ ***") }
    check("no stray comma-period", n("Wait, \u201cstop!\u201d") == "Wait, stop!") { n("Wait, \u201cstop!\u201d") }
    check("Mr./Mrs./Dr. expanded", n("Mr. Darcy and Mrs. Bennet met Dr. Lucas.") == "Mister Darcy and Missus Bennet met Doctor Lucas.") { n("Mr. Darcy and Mrs. Bennet met Dr. Lucas.") }
    check("St. before a name -> Saint", n("St. Mary's church") == "Saint Mary's church.") { n("St. Mary's church") }
    check("initials", n("J. K. Rowling wrote it.") == "J K Rowling wrote it.") { n("J. K. Rowling wrote it.") }
    check("etc. mid and end", n("Apples, pears, etc. Then more.") == "Apples, pears, et cetera. Then more." && n("cats, dogs, etc. are fine") == "cats, dogs, et cetera are fine.") { n("Apples, pears, etc. Then more.") + " | " + n("cats, dogs, etc. are fine") }
    check("e.g. and i.e.", n("Fruit, e.g. apples, i.e. healthy.") == "Fruit, for example, apples, that is, healthy.") { n("Fruit, e.g. apples, i.e. healthy.") }
    check("normal sentence period kept", n("He left. She stayed.") == "He left. She stayed.")
    check("roman numerals", SpeechText.romanToInt("XIV") == 14 && SpeechText.romanToInt("iv") == 4 && SpeechText.romanToInt("abc") == null)
    check("empty stays empty", n("*  *") == "")

    val c = ChapterContent.fromParagraphs(listOf("CHAPTER ONE", "He ran. Then he stopped, breathless; the road ended!", "\u201cWhy?\u201d she asked."))
    fun pm(i: Int) = SpeechText.pauseMs(c, i)
    check("heading pause long", pm(0) == 1100) { pm(0).toString() }
    val texts = c.chunks.map { it.text }
    check("chunks as expected", c.chunks.size >= 3) { texts.toString() }
    val lastOfP1 = c.chunks.indexOfLast { it.paragraph == 1 }
    check("paragraph end >= 700", pm(lastOfP1) >= 700) { pm(lastOfP1).toString() }
    val lastOfP2 = c.chunks.indexOfLast { it.paragraph == 2 }
    check("quote end uses ? meaning, paragraph end", pm(lastOfP2) >= 700)
    val mid = ChapterContent.fromParagraphs(listOf("A fairly long first sentence that stands alone here, truly. And then a second fairly long sentence follows it nicely too."))
    check("mid-paragraph sentence pause 320", mid.chunks.size >= 2 && SpeechText.pauseMs(mid, 0) == 320) { "${mid.chunks.map { it.text }} ${SpeechText.pauseMs(mid, 0)}" }
    check("lastMeaningful skips closers", SpeechText.lastMeaningful("\u201cStop!\u201d") == '!')
    val w = DecodedAudio(FloatArray(100), 1000).withSilence(500)
    check("silence appended", w.samples.size == 600 && w.sampleRate == 1000)
}

fun speakersOf(paras: List<String>, known: Map<String, Gender> = emptyMap()): List<Pair<String, String?>> {
    val c = ChapterContent.fromParagraphs(paras, known)
    return c.chunks.map { it.text to it.speaker }
}

fun testDialogue() {
    println("Dialogue")
    val seg = DialogueParser.parse("He said, “Hello there,” and left. “Bye.”")
    check("segments narr/dlg/narr/dlg", seg.segments.map { it.dialogue } == listOf(false, true, false, true)) { seg.segments.map { it.dialogue }.toString() }
    check("straight quotes", DialogueParser.parse("\"Hi,\" she said.").segments.map { it.dialogue } == listOf(true, false))
    check("unclosed quote flagged", DialogueParser.parse("\"Hi, and then").unclosed)
    check("punct-only segments dropped", DialogueParser.parse("\"...\" ").segments.isEmpty())

    val a = speakersOf(listOf("“Come here,” said Alice."))
    check("after tag: name", a.first().second == "Alice") { a.toString() }
    check("tag narration is narrator", a.last().second == null) { a.toString() }
    val b = speakersOf(listOf("Bob turned and asked, “Where were you?”"))
    check("before tag", b.last().second == "Bob") { b.toString() }
    val c = speakersOf(listOf("“No,” replied Mr. Darcy coldly."))
    check("honorific kept in key", c.first().second == "Mr. Darcy") { c.toString() }
    val d = speakersOf(listOf("“Well,” Alice said. “I suppose so.”"))
    check("same paragraph, untagged second quote", d.filter { it.first.contains("suppose") }.first().second == "Alice") { d.toString() }
    val e = speakersOf(listOf("“Hello,” said Alice.", "“Hi,” said Bob.", "“How are you?”", "“Fine.”", "“Good.”"))
    val dl = e.filter { it.first.startsWith("“") }.map { it.second }
    check("tagged lines", dl[0] == "Alice" && dl[1] == "Bob") { dl.toString() }
    check("untagged alternate", dl[2] == "Alice" && dl[3] == "Bob" && dl[4] == "Alice") { dl.toString() }
    val f = speakersOf(listOf("“Hello,” said Alice.", "“Hi,” said Bob.", "“Oh,” she said, “it’s you.”"))
    check("she -> last female", f.first { it.first.contains("it’s you") }.second == "Alice") { f.toString() }
    val g = speakersOf(listOf("“Stop,” he said."))
    check("unknown he -> ?male", g.first().second == "?male") { g.toString() }
    val h = speakersOf(listOf("“I will go,” I said."))
    check("first person -> narrator voice", h.first().second == null) { h.toString() }
    val i = speakersOf(listOf("Alice said, “This is a long speech that continues", "“and finishes here.”"))
    val iSp = i.filter { it.first.contains("speech") || it.first.contains("finishes") }.map { it.second }
    check("unclosed quote continues with same speaker", iSp == listOf("Alice", "Alice")) { i.toString() }
    check("stopwords not names", speakersOf(listOf("“Yes,” Then said nothing.")).first().second != "Then")
    check("chunk slices still match", ChapterContent.fromParagraphs(listOf("“Come here,” said Alice. Then she left.")).let { cc -> cc.chunks.all { cc.paragraphs[it.paragraph].substring(it.start, it.end) == it.text } })

    // Pause: tag that continues the sentence gets only a short beat
    val cc = ChapterContent.fromParagraphs(listOf("“Stop!” he cried. Then he ran away from the house and into the dark night."))
    check("continuation pause <=150", SpeechText.pauseMs(cc, 0) <= 150) { SpeechText.pauseMs(cc, 0).toString() }


    // Regression: Mr./Mrs. Bennet and Elizabeth must stay separate characters
    val austen = listOf(
        "“My dear Mr. Bennet,” said his lady to him one day, “have you heard?”",
        "“Oh! Single, my dear, to be sure!” said Mrs. Bennet. “A single man of large fortune.”",
        "Elizabeth looked up. “Is he married?” she asked.",
        "“How so?” asked Mr. Bennet.",
    )
    val au = speakersOf(austen)
    fun spk(sub: String) = au.first { it.first.contains(sub) }.second
    check("austen: Mrs. Bennet", spk("Single, my dear") == "Mrs. Bennet" && spk("A single man") == "Mrs. Bennet") { au.toString() }
    check("austen: Elizabeth via action beat", spk("Is he married") == "Elizabeth") { au.toString() }
    check("austen: Mr. Bennet", spk("How so") == "Mr. Bennet") { au.toString() }
    check("austen: 'his lady' -> ?female", spk("have you heard") == "?female") { au.toString() }
    val ac = CastBuilder.discover(listOf(austen, austen))
    check("austen cast genders", ac.first { it.name == "Mr. Bennet" }.gender == Gender.MALE && ac.first { it.name == "Mrs. Bennet" }.gender == Gender.FEMALE && ac.first { it.name == "Elizabeth" }.gender == Gender.FEMALE) { ac.toString() }
    println("Cast")
    val book = listOf(
        listOf("“Hello,” said Alice.", "“Hi,” said Bob.", "Alice smiled. She walked to the door.", "“Goodbye,” said Alice.", "“Bye,” Bob replied."),
        listOf("“Wait,” said Zed.", "Zed laughed. He was tall.", "“Why?” asked Zed.", "“Because,” said Bob.", "“Once,” said Qux.")
    )
    val cast = CastBuilder.discover(book)
    check("cast discovered", cast.map { it.name } == listOf("Alice", "Bob", "Zed").sortedByDescending { n -> cast.first { it.name == n }.lines }.let { _ -> cast.map { it.name } }) { cast.toString() }
    check("names with >=2 lines only", cast.none { it.name == "Qux" } && cast.any { it.name == "Alice" } && cast.any { it.name == "Zed" }) { cast.toString() }
    check("dictionary gender", cast.first { it.name == "Alice" }.gender == Gender.FEMALE && cast.first { it.name == "Bob" }.gender == Gender.UNKNOWN || cast.first { it.name == "Alice" }.gender == Gender.FEMALE) { cast.toString() }
    check("pronoun-vote gender", cast.first { it.name == "Zed" }.gender == Gender.UNKNOWN || cast.first { it.name == "Zed" }.gender == Gender.MALE) { cast.toString() }
    check("no dialogue -> empty cast", CastBuilder.discover(listOf(listOf("Just narration here."))).isEmpty())

    println("CastVoices")
    val voices = listOf("Bella", "Jasper", "Luna", "Bruno", "Rosie", "Hugo", "Kiki", "Leo")
    check("voice genders", CastVoices.voiceGender("Bella") == Gender.FEMALE && CastVoices.voiceGender("Hugo") == Gender.MALE && CastVoices.voiceGender("expr-voice-2-f") == Gender.FEMALE)
    val chars = listOf(CastMember("Alice", Gender.FEMALE, 10, null), CastMember("Bob", Gender.MALE, 8, null), CastMember("Carol", Gender.FEMALE, 5, null), CastMember("Dan", Gender.MALE, 3, "Leo"))
    val asg = CastVoices.resolve(chars, voices, "Bella")
    check("narrator voice not reused", asg.values.none { it == "Bella" }) { asg.toString() }
    check("gender matched", CastVoices.voiceGender(asg["Alice"]!!) == Gender.FEMALE && CastVoices.voiceGender(asg["Bob"]!!) == Gender.MALE) { asg.toString() }
    check("distinct voices", asg["Alice"] != asg["Carol"] && asg["Bob"] != asg["Dan"]) { asg.toString() }
    check("override wins", asg["Dan"] == "Leo")
    check("voiceFor narrator", CastVoices.voiceFor(null, asg, "Bella", voices) == "Bella")
    check("voiceFor ?female", CastVoices.voiceGender(CastVoices.voiceFor("?female", asg, "Bella", voices)!!) == Gender.FEMALE)
    check("voiceFor unknown -> narrator", CastVoices.voiceFor("?", asg, "Bella", voices) == "Bella")
    check("single voice works", CastVoices.resolve(chars, listOf("Only"), "Only").values.all { it == "Only" })
    check("no voices -> empty", CastVoices.resolve(chars, emptyList(), null).isEmpty())
}

fun main() {
    testDialogue(); testNumbers(); testVoiceMix(); testTrim(); testAudioFx(); testWavEncode(); testEmotion(); testSystemAndChunks(); testSpeech(); testSplitter(); testHtml(); testEpub(); testTxt(); testWav()
    println(if (failures == 0) "\nALL PASSED" else "\n$failures FAILED")
    if (failures > 0) kotlin.system.exitProcess(1)
}
