package com.adobebetter.app.engine.translate

import java.util.Locale

data class PreparedSegment(
    val prefix: String,
    val coreText: String,
    val suffix: String
)

data class PreparedBlock(
    val lines: List<PreparedSegment>,
    val joinedProse: Boolean
)

sealed interface TextDocLine {
    data class Preserved(val rawLine: String) : TextDocLine
    data class Translatable(
        val prefix: String,
        val core: String,
        val suffix: String,
        val segmentIndex: Int
    ) : TextDocLine
}

data class PreparedTextDocument(
    val lines: List<TextDocLine>,
    val segmentsToTranslate: List<String>,
    val lineSeparator: String
) {
    fun reconstruct(translatedSegments: List<String>): String {
        return lines.joinToString(lineSeparator) { line ->
            when (line) {
                is TextDocLine.Preserved -> line.rawLine
                is TextDocLine.Translatable -> {
                    val translated = translatedSegments.getOrElse(line.segmentIndex) { line.core }
                    "${line.prefix}$translated${line.suffix}"
                }
            }
        }
    }
}

private data class AbbreviationEntry(
    val en: List<String>,
    val cs: List<String>,
    val ru: List<String>,
    val fixedUppercaseTarget: Set<TranslationLanguage> = emptySet(),
    val requireUnitContext: Boolean = false
) {
    fun formsFor(lang: TranslationLanguage): List<String> = when (lang) {
        TranslationLanguage.ENGLISH -> en
        TranslationLanguage.CZECH -> cs
        TranslationLanguage.RUSSIAN -> ru
    }

    fun canonicalFor(lang: TranslationLanguage): String = formsFor(lang).first()
}

object AbbreviationProcessor {

    private val listPrefixRegex = Regex(
        """^(\s*(?:[•▪◦●○]+\s*|[-–—*]+\s+|\d{1,3}[.)]\s+|[a-zA-Z][.)]\s+))(.*)$"""
    )
    private val bulletOrNumberStartRegex = Regex(
        """^\s*(?:[•▪◦●○]|[-–—*]\s|\d{1,3}[.)]\s|[a-zA-Z][.)]\s)"""
    )
    private val markdownLinePrefixRegex = Regex(
        """^(\s*(?:>+\s*|#{1,6}\s+|[•▪◦●○]+\s*|[-*+]\s+|\d{1,3}[.)]\s+)?)(.*)$"""
    )
    private val softHyphenWrapRegex = Regex("""(\p{L})-\n(\p{Ll})""")
    private val urlOnlyRegex = Regex("""^(?:https?://|www\.)\S+$""", RegexOption.IGNORE_CASE)
    private val emailOnlyRegex = Regex("""^[^\s@]+@[^\s@]+\.[^\s@]+$""")
    private val serialCodeRegex = Regex("""^[A-Z0-9._/\-:#]{2,}$""")
    private val figureOrItemCodeRegex = Regex("""^[A-Za-z]{1,3}[-_.]?\d{1,5}[A-Za-z]?$""")

    private val czechDiacritics = setOf(
        'ě', 'š', 'č', 'ř', 'ž', 'ý', 'á', 'í', 'é', 'ú', 'ů', 'ď', 'ť', 'ň',
        'Ě', 'Š', 'Č', 'Ř', 'Ž', 'Ý', 'Á', 'Í', 'É', 'Ú', 'Ů', 'Ď', 'Ť', 'Ň'
    )
    private val czechExclusive = setOf('ě', 'ř', 'ů', 'Ě', 'Ř', 'Ů')
    private val englishStopWords = setOf(
        "the", "and", "for", "with", "that", "this", "from", "are", "was", "were",
        "have", "has", "will", "not", "you", "your", "all", "can", "document", "page"
    )
    private val czechStopWords = setOf(
        "je", "jsou", "byl", "byla", "pro", "jako", "nebo", "ale", "který", "tento",
        "při", "podle", "také", "pouze", "strana", "dokument"
    )

    private val entries: List<AbbreviationEntry> = listOf(
        AbbreviationEntry(en = listOf("e.g."), cs = listOf("např."), ru = listOf("напр.")),
        AbbreviationEntry(en = listOf("i.e."), cs = listOf("tj."), ru = listOf("т.е.", "т. е.")),
        AbbreviationEntry(en = listOf("etc."), cs = listOf("atd."), ru = listOf("и т.д.", "и т. д.", "т.д.")),
        AbbreviationEntry(en = listOf("et al."), cs = listOf("apod.", "aj."), ru = listOf("и др.", "и т.п.", "и т. п.")),
        AbbreviationEntry(en = listOf("so-called"), cs = listOf("tzv."), ru = listOf("т.н.", "т. н.")),
        AbbreviationEntry(en = listOf("approx."), cs = listOf("přibl."), ru = listOf("прибл.")),
        AbbreviationEntry(en = listOf("resp."), cs = listOf("resp."), ru = listOf("соотв.")),
        AbbreviationEntry(en = listOf("incl."), cs = listOf("vč."), ru = listOf("вкл.")),
        AbbreviationEntry(en = listOf("excl."), cs = listOf("mimo"), ru = listOf("искл.")),
        AbbreviationEntry(en = listOf("n/a"), cs = listOf("nedost."), ru = listOf("н/д")),
        AbbreviationEntry(en = listOf("w/o"), cs = listOf("bez"), ru = listOf("без")),
        AbbreviationEntry(en = listOf("cf."), cs = listOf("viz"), ru = listOf("см.")),
        AbbreviationEntry(en = listOf("note", "n.b.", "nb."), cs = listOf("pozn."), ru = listOf("прим.", "примеч.")),
        AbbreviationEntry(en = listOf("pp.", "p.", "pg."), cs = listOf("str."), ru = listOf("стр.")),
        AbbreviationEntry(en = listOf("ch.", "chap."), cs = listOf("kap."), ru = listOf("гл.")),
        AbbreviationEntry(en = listOf("fig."), cs = listOf("obr."), ru = listOf("рис.")),
        AbbreviationEntry(en = listOf("tab.", "tbl."), cs = listOf("tab."), ru = listOf("табл.")),
        AbbreviationEntry(en = listOf("sect.", "sec."), cs = listOf("odd."), ru = listOf("разд.")),
        AbbreviationEntry(en = listOf("art."), cs = listOf("čl."), ru = listOf("ст.")),
        AbbreviationEntry(en = listOf("para.", "par."), cs = listOf("odst."), ru = listOf("п.")),
        AbbreviationEntry(en = listOf("vol."), cs = listOf("sv."), ru = listOf("т.")),
        AbbreviationEntry(en = listOf("no.", "nr."), cs = listOf("č."), ru = listOf("№")),
        AbbreviationEntry(en = listOf("ref."), cs = listOf("č.j."), ru = listOf("исх.")),
        AbbreviationEntry(en = listOf("qty."), cs = listOf("množ."), ru = listOf("кол-во")),
        AbbreviationEntry(en = listOf("pcs.", "pc."), cs = listOf("ks"), ru = listOf("шт.")),
        AbbreviationEntry(en = listOf("dept."), cs = listOf("odd."), ru = listOf("отд.")),
        AbbreviationEntry(en = listOf("tel.", "ph."), cs = listOf("tel."), ru = listOf("тел.")),
        AbbreviationEntry(en = listOf("st."), cs = listOf("ul."), ru = listOf("ул.")),
        AbbreviationEntry(en = listOf("bldg."), cs = listOf("bud."), ru = listOf("д.")),
        AbbreviationEntry(en = listOf("apt."), cs = listOf("byt"), ru = listOf("кв.")),
        AbbreviationEntry(en = listOf("yr."), cs = listOf("r."), ru = listOf("г.")),
        AbbreviationEntry(en = listOf("yrs."), cs = listOf("let"), ru = listOf("гг.")),
        AbbreviationEntry(en = listOf("thous."), cs = listOf("tis."), ru = listOf("тыс.")),
        AbbreviationEntry(en = listOf("mil."), cs = listOf("mil."), ru = listOf("млн.")),
        AbbreviationEntry(en = listOf("bln."), cs = listOf("mld."), ru = listOf("млрд.")),
        AbbreviationEntry(en = listOf("min."), cs = listOf("min."), ru = listOf("мин.")),
        AbbreviationEntry(en = listOf("max."), cs = listOf("max."), ru = listOf("макс.")),
        AbbreviationEntry(en = listOf("avg."), cs = listOf("prům."), ru = listOf("сред.")),
        AbbreviationEntry(en = listOf("hrs.", "hr."), cs = listOf("hod."), ru = listOf("ч.")),
        AbbreviationEntry(en = listOf("sec."), cs = listOf("sek."), ru = listOf("сек.")),
        AbbreviationEntry(en = listOf("mos.", "mo."), cs = listOf("měs."), ru = listOf("мес.")),
        AbbreviationEntry(en = listOf("wks.", "wk."), cs = listOf("týd."), ru = listOf("нед.")),
        AbbreviationEntry(en = listOf("est."), cs = listOf("odh."), ru = listOf("оцен.")),
        AbbreviationEntry(
            en = listOf("vat"),
            cs = listOf("DPH"),
            ru = listOf("НДС"),
            fixedUppercaseTarget = setOf(TranslationLanguage.ENGLISH, TranslationLanguage.CZECH, TranslationLanguage.RUSSIAN)
        ),
        // Metric units after numbers
        AbbreviationEntry(en = listOf("kg"), cs = listOf("kg"), ru = listOf("кг"), requireUnitContext = true),
        AbbreviationEntry(en = listOf("mg"), cs = listOf("mg"), ru = listOf("мг"), requireUnitContext = true),
        AbbreviationEntry(en = listOf("cm"), cs = listOf("cm"), ru = listOf("см"), requireUnitContext = true),
        AbbreviationEntry(en = listOf("mm"), cs = listOf("mm"), ru = listOf("мм"), requireUnitContext = true),
        AbbreviationEntry(en = listOf("km"), cs = listOf("km"), ru = listOf("км"), requireUnitContext = true),
        AbbreviationEntry(en = listOf("ml"), cs = listOf("ml"), ru = listOf("мл"), requireUnitContext = true),
        AbbreviationEntry(en = listOf("g"), cs = listOf("g"), ru = listOf("г", "гр"), requireUnitContext = true)
    )

    private val numberUnitPairRegex = Regex(
        """(?<![\p{L}\d])(\d+(?:[.,]\d+)?\s*)(kg|mg|cm|mm|km|ml|кг|мг|см|мм|км|мл)(?=[\s.,;:)!?\]]|$)|(?<![\p{L}\d])(\d+(?:[.,]\d+)?\s+)(гр|g(?!\.)|г(?!\.))(?=[\s.,;:)!?\]]|$)""",
        RegexOption.IGNORE_CASE
    )

    private val abbrAfterLeadRegex = Regex("""^(\s*)(.*?)(\s*)$""")
    private val standaloneWithSuffixRegex = Regex("""^([(\["«„]*)([^0-9\s].*?|[№])(\s*(?:[\dIVX]+(?:[.\-/][\dA-Za-z]+)*)?)\s*([:.,;)\]"»“!?]*)$""")

    private val explicitSourceAbbrTokens = setOf("viz", "ks", "№", "кол-во")
    private val acronymSourceTokens = setOf("vat", "dph", "ндс")
    private val softOrHardHyphenWrapRegex = Regex("""(\p{L})[-\u00AD]\n(\p{Ll})""")

    fun normalizeForTranslation(raw: String): String {
        val normalized = raw
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .replace("\u200B", "")
            .replace("\uFEFF", "")
            .replace("ﬁ", "fi")
            .replace("ﬂ", "fl")
            .replace("ﬀ", "ff")
            .replace("ﬃ", "ffi")
            .replace("ﬄ", "ffl")
        val rejoined = softOrHardHyphenWrapRegex.replace(normalized) { m ->
            "${m.groupValues[1]}${m.groupValues[2]}"
        }
        return rejoined.replace("\u00AD", "")
    }

    private fun isSourceAbbreviationToken(token: String, rawCandidate: String = token): Boolean {
        val trimmed = token.trim()
        if (trimmed.isEmpty()) return false
        if (trimmed.contains('.') || trimmed.contains('/')) return true
        val lower = trimmed.lowercase(Locale.ROOT)
        if (lower in explicitSourceAbbrTokens) return true
        val letters = rawCandidate.filter { it.isLetter() }
        if (lower in acronymSourceTokens && letters.isNotEmpty() && letters.all { it.isUpperCase() }) {
            return true
        }
        return false
    }

    fun isTranslatableText(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        if (urlOnlyRegex.matches(trimmed) || emailOnlyRegex.matches(trimmed)) return false
        if (!trimmed.any { it.isLetter() || it == '№' }) return false
        if (!trimmed.contains(' ') &&
            serialCodeRegex.matches(trimmed) &&
            trimmed.any { it.isDigit() } &&
            tryDirectAbbreviationLookup(trimmed, null, TranslationLanguage.ENGLISH) == null
        ) {
            return false
        }
        if (!trimmed.contains(' ') &&
            figureOrItemCodeRegex.matches(trimmed) &&
            tryDirectAbbreviationLookup(trimmed, null, TranslationLanguage.ENGLISH) == null
        ) {
            return false
        }
        val stripped = trimmed.trim(
            '(', ')', '[', ']', '{', '}', '.', ',', ':', ';', '"', '\'', '«', '»', '„', '“', '”', '-', '–', '—'
        )
        if (trimmed != "№" &&
            stripped.count { it.isLetter() } <= 1 &&
            stripped.length <= 2 &&
            tryDirectAbbreviationLookup(trimmed, null, TranslationLanguage.ENGLISH) == null
        ) {
            return false
        }
        return true
    }

    fun preparePdfBlock(rawText: String): PreparedBlock {
        val normalized = rawText.replace("\r\n", "\n").replace('\r', '\n')
        val cleaned = normalizeForTranslation(rawText)
        val lines = cleaned.split('\n')
        if (lines.size <= 1) {
            return PreparedBlock(
                lines = listOf(splitLeadingBulletAndTrim(cleaned)),
                joinedProse = cleaned != normalized
            )
        }

        val nonBlank = lines.filter { it.isNotBlank() }
        val hasListItems = nonBlank.any { bulletOrNumberStartRegex.containsMatchIn(it) }
        val hasMultipleColons = nonBlank.count { it.contains(':') && it.substringAfter(':').trim().isNotEmpty() } >= 2
        val avgLen = nonBlank.map { it.trim().length }.average()
        val keepSeparate = hasListItems || hasMultipleColons || (avgLen < 22.0 && nonBlank.size >= 2 && nonBlank.dropLast(1).all { line ->
            val t = line.trim()
            t.endsWith('.') || t.endsWith('!') || t.endsWith('?') || t.endsWith(':')
        })

        return if (keepSeparate) {
            PreparedBlock(
                lines = lines.map { splitLeadingBulletAndTrim(it) },
                joinedProse = false
            )
        } else {
            val leadWs = lines.first().takeWhile { it.isWhitespace() }
            val trailWs = lines.last().takeLastWhile { it.isWhitespace() }
            val joined = nonBlank.joinToString(" ") { it.trim() }
            PreparedBlock(
                lines = listOf(PreparedSegment(leadWs, joined, trailWs)),
                joinedProse = true
            )
        }
    }

    fun preparePlainTextDocument(fullText: String): PreparedTextDocument {
        val lineSep = if (fullText.contains("\r\n")) "\r\n" else "\n"
        val cleaned = normalizeForTranslation(fullText)
        val rawLines = cleaned.split('\n')

        val outLines = ArrayList<TextDocLine>(rawLines.size)
        val segments = mutableListOf<String>()
        var inCodeFence = false

        for (rawLine in rawLines) {
            val trimmedStart = rawLine.trimStart()
            if (trimmedStart.startsWith("```") || trimmedStart.startsWith("~~~")) {
                inCodeFence = !inCodeFence
                outLines.add(TextDocLine.Preserved(rawLine))
                continue
            }
            if (inCodeFence || rawLine.isBlank()) {
                outLines.add(TextDocLine.Preserved(rawLine))
                continue
            }

            val m = markdownLinePrefixRegex.matchEntire(rawLine)
            val prefix = m?.groupValues?.getOrNull(1) ?: ""
            val rest = m?.groupValues?.getOrNull(2) ?: rawLine
            val trailWs = rest.takeLastWhile { it.isWhitespace() }
            val core = rest.dropLast(trailWs.length)

            if (!isTranslatableText(core)) {
                outLines.add(TextDocLine.Preserved(rawLine))
            } else {
                val segIndex = segments.size
                segments.add(core)
                outLines.add(TextDocLine.Translatable(prefix, core, trailWs, segIndex))
            }
        }

        return PreparedTextDocument(
            lines = outLines,
            segmentsToTranslate = segments,
            lineSeparator = lineSep
        )
    }

    fun tryDirectAbbreviationLookup(
        text: String,
        sourceCode: String?,
        targetLanguage: TranslationLanguage
    ): String? {
        val trimMatch = abbrAfterLeadRegex.matchEntire(text) ?: return null
        val leadWs = trimMatch.groupValues[1]
        val inner = trimMatch.groupValues[2]
        val trailWs = trimMatch.groupValues[3]
        if (inner.isEmpty()) return null

        // Check "<number> <unit>" exact form first (space optional for multi-letter units like 8mm)
        val numUnit = Regex("""^(\d+(?:[.,]\d+)?\s*)([A-Za-zА-Яа-яЁё.]+)$""").matchEntire(inner)
        if (numUnit != null) {
            val numPrefix = numUnit.groupValues[1]
            val unitRaw = numUnit.groupValues[2].lowercase(Locale.ROOT)
            if (unitRaw.length > 1 || numPrefix.any { it.isWhitespace() }) {
                val unitEntry = entries.firstOrNull { entry ->
                    entry.requireUnitContext && candidateLanguages(sourceCode).any { lang ->
                        entry.formsFor(lang).any { it.equals(unitRaw, ignoreCase = true) }
                    }
                }
                if (unitEntry != null) {
                    val targetForm = unitEntry.canonicalFor(targetLanguage)
                    val cased = applyCasePattern(numUnit.groupValues[2], targetForm, targetLanguage, unitEntry.fixedUppercaseTarget)
                    return "$leadWs$numPrefix$cased$trailWs"
                }
            }
        }

        // Check standalone abbreviation or "<abbr> <number>"
        val m = standaloneWithSuffixRegex.matchEntire(inner) ?: return null
        val openPunct = m.groupValues[1]
        val body = m.groupValues[2].trim()
        val trailingNum = m.groupValues[3]
        val closePunct = m.groupValues[4]

        val matchCandidates = buildList {
            if (closePunct.startsWith(".")) {
                add(body + ".")
            }
            add(body)
        }

        val searchLangs = candidateLanguages(sourceCode)
        for (candidate in matchCandidates) {
            val candidateNorm = candidate.lowercase(Locale.ROOT).replace(Regex("""\s+"""), " ")
            if (!isSourceAbbreviationToken(candidateNorm, candidate)) continue
            for (entry in entries) {
                if (entry.requireUnitContext) continue
                val matched = searchLangs.any { lang ->
                    entry.formsFor(lang).any { form ->
                        isSourceAbbreviationToken(form, candidate) && form.lowercase(Locale.ROOT) == candidateNorm
                    }
                }
                if (matched) {
                    val targetCanonical = entry.canonicalFor(targetLanguage)
                    val cased = applyCasePattern(
                        sample = candidate,
                        replacement = targetCanonical,
                        targetLanguage = targetLanguage,
                        fixedUpper = entry.fixedUppercaseTarget
                    )
                    // Avoid double trailing dot when targetCanonical already ends with '.' and closePunct started with '.'
                    val adjustedClose = if (targetCanonical.endsWith('.') && closePunct.startsWith('.')) {
                        closePunct.drop(1)
                    } else {
                        closePunct
                    }
                    val result = "$leadWs$openPunct$cased$trailingNum$adjustedClose$trailWs"
                    return result
                }
            }
        }
        return null
    }

    fun postProcessTranslation(
        original: String,
        translated: String,
        sourceCode: String?,
        targetLanguage: TranslationLanguage
    ): String {
        if (translated.isBlank()) return translated

        val direct = tryDirectAbbreviationLookup(original, sourceCode, targetLanguage)
        if (direct != null) return direct

        var out = translated

        // 1. Localize any untranslated numeric units ("5 kg" -> "5 кг", "8mm" -> "8мм", "10 см" -> "10 cm")
        out = numberUnitPairRegex.replace(out) { match ->
            val numberPart = match.groupValues[1].ifEmpty { match.groupValues[3] }
            val unitToken = match.groupValues[2].ifEmpty { match.groupValues[4] }
            val unitLower = unitToken.lowercase(Locale.ROOT)
            val entry = entries.firstOrNull { e ->
                e.requireUnitContext && TranslationLanguage.entries.any { lang ->
                    e.formsFor(lang).any { it.equals(unitLower, ignoreCase = true) }
                }
            }
            if (entry != null) {
                val targetUnit = entry.canonicalFor(targetLanguage)
                numberPart + applyCasePattern(unitToken, targetUnit, targetLanguage, entry.fixedUppercaseTarget)
            } else {
                match.value
            }
        }

        // 2. Replace any leftover source abbreviations that NMT left behind
        val srcLang = TranslationLanguage.fromCode(sourceCode)
        val scanLangs = if (srcLang != null && srcLang != targetLanguage) {
            listOf(srcLang)
        } else {
            TranslationLanguage.entries.filter { it != targetLanguage }
        }

        for (lang in scanLangs) {
            for (entry in entries) {
                if (entry.requireUnitContext) continue
                val targetForm = entry.canonicalFor(targetLanguage)
                for (srcForm in entry.formsFor(lang)) {
                    if (srcForm.equals(targetForm, ignoreCase = true)) continue
                    if (!isSourceAbbreviationToken(srcForm, original)) continue
                    if (srcForm.lowercase(Locale.ROOT) in acronymSourceTokens) {
                        if (!Regex("""\b${Regex.escape(srcForm.uppercase(Locale.ROOT))}\b""").containsMatchIn(original)) {
                            continue
                        }
                    } else if (!original.contains(srcForm, ignoreCase = true)) {
                        continue
                    }

                    val regex = buildBoundaryRegex(srcForm)
                    out = regex.replace(out) { m ->
                        val matched = m.value
                        applyCasePattern(matched, targetForm, targetLanguage, entry.fixedUppercaseTarget)
                    }
                }
            }
        }

        // Preserve leading/trailing whitespace of the original segment
        val leadWs = original.takeWhile { it.isWhitespace() }
        val trailWs = original.takeLastWhile { it.isWhitespace() }
        return "$leadWs${out.trim()}$trailWs"
    }

    fun heuristicDetectLanguage(sampleText: String): DetectedLanguageInfo? {
        val sample = sampleText.take(2000)
        if (sample.isBlank()) return null
        var cyrillicCount = 0
        var latinCount = 0
        var czechSpecificCount = 0
        var czechExclusiveCount = 0

        for (ch in sample) {
            when {
                ch in '\u0400'..'\u04FF' -> cyrillicCount++
                ch in czechExclusive -> {
                    latinCount++
                    czechSpecificCount++
                    czechExclusiveCount++
                }
                ch in czechDiacritics -> {
                    latinCount++
                    czechSpecificCount++
                }
                ch in 'A'..'Z' || ch in 'a'..'z' -> latinCount++
            }
        }

        val totalLetters = cyrillicCount + latinCount
        if (totalLetters == 0) return null

        val cyrRatio = cyrillicCount.toFloat() / totalLetters
        if (cyrRatio >= 0.35f) {
            return DetectedLanguageInfo("ru", TranslationLanguage.RUSSIAN, cyrRatio.coerceAtLeast(0.75f))
        }

        if (czechExclusiveCount > 0 || (latinCount > 0 && czechSpecificCount.toFloat() / latinCount >= 0.03f)) {
            return DetectedLanguageInfo("cs", TranslationLanguage.CZECH, 0.85f)
        }

        val tokens = sample.lowercase(Locale.ROOT).split(Regex("""[^\p{L}]+""")).filter { it.isNotEmpty() }
        val csStopHits = tokens.count { it in czechStopWords }
        val enStopHits = tokens.count { it in englishStopWords }

        return when {
            csStopHits >= 2 && csStopHits > enStopHits -> DetectedLanguageInfo("cs", TranslationLanguage.CZECH, 0.72f)
            enStopHits >= 2 -> DetectedLanguageInfo("en", TranslationLanguage.ENGLISH, 0.78f)
            latinCount > 0 -> DetectedLanguageInfo("en", TranslationLanguage.ENGLISH, 0.55f)
            else -> null
        }
    }

    private fun splitLeadingBulletAndTrim(line: String): PreparedSegment {
        val m = listPrefixRegex.matchEntire(line)
        return if (m != null) {
            val prefix = m.groupValues[1]
            val rest = m.groupValues[2]
            val trailWs = rest.takeLastWhile { it.isWhitespace() }
            val core = rest.dropLast(trailWs.length)
            PreparedSegment(prefix, core, trailWs)
        } else {
            val leadWs = line.takeWhile { it.isWhitespace() }
            val trailWs = line.takeLastWhile { it.isWhitespace() }
            val core = line.trim()
            PreparedSegment(leadWs, core, if (core.isEmpty()) "" else trailWs)
        }
    }

    private fun candidateLanguages(sourceCode: String?): List<TranslationLanguage> {
        val parsed = TranslationLanguage.fromCode(sourceCode)
        return if (parsed != null) {
            listOf(parsed) + TranslationLanguage.entries.filter { it != parsed }
        } else {
            TranslationLanguage.entries.toList()
        }
    }

    private fun buildBoundaryRegex(token: String): Regex {
        val escaped = Regex.escape(token).replace(" ", "\\s+")
        val suffixBoundary = if (token.endsWith('.')) """(?![\p{L}\d])""" else """(?![\p{L}\d])"""
        return Regex("""(?<![\p{L}\d])$escaped$suffixBoundary""", RegexOption.IGNORE_CASE)
    }

    private fun applyCasePattern(
        sample: String,
        replacement: String,
        targetLanguage: TranslationLanguage,
        fixedUpper: Set<TranslationLanguage>
    ): String {
        if (targetLanguage in fixedUpper) return replacement
        val letters = sample.filter { it.isLetter() }
        if (letters.isEmpty()) return replacement
        return when {
            letters.length >= 2 && letters.all { it.isUpperCase() } -> replacement.uppercase(Locale.forLanguageTag(targetLanguage.code))
            letters.first().isUpperCase() -> capitalizeRespectingPrefix(replacement, targetLanguage)
            else -> replacement.lowercase(Locale.forLanguageTag(targetLanguage.code))
        }
    }

    private fun capitalizeRespectingPrefix(value: String, lang: TranslationLanguage): String {
        val idx = value.indexOfFirst { it.isLetter() }
        if (idx < 0) return value
        val locale = Locale.forLanguageTag(lang.code)
        val ch = value[idx].toString().uppercase(locale)
        return value.substring(0, idx) + ch + value.substring(idx + 1)
    }
}
