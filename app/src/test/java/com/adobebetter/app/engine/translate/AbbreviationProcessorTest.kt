package com.adobebetter.app.engine.translate

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import com.adobebetter.app.ui.document.ZoomMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AbbreviationProcessorTest {

    @Test
    fun localizesStandaloneAbbreviationsAcrossLanguagesWithCase() {
        assertEquals(
            "напр.",
            AbbreviationProcessor.tryDirectAbbreviationLookup("e.g.", "en", TranslationLanguage.RUSSIAN)
        )
        assertEquals(
            "např.",
            AbbreviationProcessor.tryDirectAbbreviationLookup("e.g.", "en", TranslationLanguage.CZECH)
        )
        assertEquals(
            "рис. 2",
            AbbreviationProcessor.tryDirectAbbreviationLookup("fig. 2", "en", TranslationLanguage.RUSSIAN)
        )
        assertEquals(
            "Obr. 2",
            AbbreviationProcessor.tryDirectAbbreviationLookup("Fig. 2", "en", TranslationLanguage.CZECH)
        )
        assertEquals(
            "FIG. 4",
            AbbreviationProcessor.tryDirectAbbreviationLookup("РИС. 4", "ru", TranslationLanguage.ENGLISH)
        )
        assertEquals(
            "стр. 12",
            AbbreviationProcessor.tryDirectAbbreviationLookup("p. 12", "en", TranslationLanguage.RUSSIAN)
        )
        assertEquals(
            "atd.",
            AbbreviationProcessor.tryDirectAbbreviationLookup("и т.д.", "ru", TranslationLanguage.CZECH)
        )
        assertEquals(
            "5 кг",
            AbbreviationProcessor.tryDirectAbbreviationLookup("5 kg", "en", TranslationLanguage.RUSSIAN)
        )
        assertEquals(
            "10 cm",
            AbbreviationProcessor.tryDirectAbbreviationLookup("10 см", "ru", TranslationLanguage.ENGLISH)
        )
        assertEquals(
            "DPH",
            AbbreviationProcessor.tryDirectAbbreviationLookup("VAT", "en", TranslationLanguage.CZECH)
        )
    }

    @Test
    fun postProcessFixesLeftoverAbbreviationsAndNumericUnits() {
        val outRu = AbbreviationProcessor.postProcessTranslation(
            original = "Weight is 5 kg (e.g. box, etc.)",
            translated = "Вес составляет 5 kg (e.g. коробка, etc.)",
            sourceCode = "en",
            targetLanguage = TranslationLanguage.RUSSIAN
        )
        assertEquals("Вес составляет 5 кг (напр. коробка, и т.д.)", outRu)

        val outEn = AbbreviationProcessor.postProcessTranslation(
            original = "См. рис. 3 (вес 250 г)",
            translated = "See рис. 3 (weight 250 г)",
            sourceCode = "ru",
            targetLanguage = TranslationLanguage.ENGLISH
        )
        assertEquals("See fig. 3 (weight 250 g)", outEn)

        val outYear = AbbreviationProcessor.postProcessTranslation(
            original = "Отчет за 2024 г. утверждён.",
            translated = "Report for 2024 г. approved.",
            sourceCode = "ru",
            targetLanguage = TranslationLanguage.ENGLISH
        )
        assertFalse(outYear.contains("2024 g."))
        assertEquals("Report for 2024 yr. approved.", outYear)
    }

    @Test
    fun preparePdfBlockJoinsWrappedProseAndKeepsListsSeparate() {
        val wrappedProse = AbbreviationProcessor.preparePdfBlock(
            "The final agree-\nment enters into force\non the date of signing."
        )
        assertTrue(wrappedProse.joinedProse)
        assertEquals(1, wrappedProse.lines.size)
        assertEquals(
            "The final agreement enters into force on the date of signing.",
            wrappedProse.lines[0].coreText
        )

        val bulletList = AbbreviationProcessor.preparePdfBlock(
            "• First clause item\n• Second clause item\n• Third clause item"
        )
        assertFalse(bulletList.joinedProse)
        assertEquals(3, bulletList.lines.size)
        assertEquals("• ", bulletList.lines[0].prefix)
        assertEquals("First clause item", bulletList.lines[0].coreText)
    }

    @Test
    fun preparePlainTextDocumentPreservesStructureAndCodeBlocks() {
        val doc = """
            # Main Title

            1. First ordered point
              Sub-indented line

            ```kotlin
            val code = "must stay unchanged"
            ```
            https://example.com/unchanged
        """.trimIndent()

        val prepared = AbbreviationProcessor.preparePlainTextDocument(doc)
        // Translating the extracted segments preserves headings, blank lines, indentation, code block, and URL
        val fakeTranslated = prepared.segmentsToTranslate.map { "TR($it)" }
        val rebuilt = prepared.reconstruct(fakeTranslated)

        assertTrue(rebuilt.contains("# TR(Main Title)"))
        assertTrue(rebuilt.contains("\n\n1. TR(First ordered point)\n"))
        assertTrue(rebuilt.contains("  TR(Sub-indented line)"))
        assertTrue(rebuilt.contains("val code = \"must stay unchanged\""))
        assertTrue(rebuilt.contains("https://example.com/unchanged"))
    }

    @Test
    fun skipsNonTranslatableTokensAndDetectsEnCsRuHeuristically() {
        assertFalse(AbbreviationProcessor.isTranslatableText("12 / 24"))
        assertFalse(AbbreviationProcessor.isTranslatableText("$1,250.00"))
        assertFalse(AbbreviationProcessor.isTranslatableText("https://github.com/2muxer2/AdobeBetter"))
        assertFalse(AbbreviationProcessor.isTranslatableText("INV-2026-0091"))
        assertTrue(AbbreviationProcessor.isTranslatableText("Fig. 2"))
        assertTrue(AbbreviationProcessor.isTranslatableText("Invoice Summary"))

        val ru = AbbreviationProcessor.heuristicDetectLanguage("Договор об оказании услуг и оплате")
        assertNotNull(ru)
        assertEquals(TranslationLanguage.RUSSIAN, ru?.knownLanguage)

        val cs = AbbreviationProcessor.heuristicDetectLanguage("Příliš žluťoučký kůň úpěl ďábelské ódy.")
        assertNotNull(cs)
        assertEquals(TranslationLanguage.CZECH, cs?.knownLanguage)

        val en = AbbreviationProcessor.heuristicDetectLanguage("This document describes the agreement between the parties.")
        assertNotNull(en)
        assertEquals(TranslationLanguage.ENGLISH, en?.knownLanguage)
    }

    @Test
    fun zoomMathRejectsNaNAndClampsFocalPan() {
        val viewport = IntSize(1000, 2000)
        val (safeZ, safePan) = ZoomMath.applyFocalPinchStep(
            currentZoom = 2.0f,
            currentPan = Offset(50f, -40f),
            zoomChange = Float.NaN,
            panChange = Offset(Float.POSITIVE_INFINITY, 10f),
            centroid = Offset(500f, 1000f),
            viewport = viewport,
            minZoom = ZoomMath.MIN_PDF_ZOOM,
            maxZoom = ZoomMath.MAX_PDF_ZOOM
        )
        assertTrue(safeZ.isFinite())
        assertTrue(ZoomMath.isFiniteOffset(safePan))
        assertEquals(2.0f, safeZ, 0.001f)

        val (zoomedZ, zoomedPan) = ZoomMath.applyFocalPinchStep(
            currentZoom = 1.0f,
            currentPan = Offset.Zero,
            zoomChange = 1.25f,
            panChange = Offset.Zero,
            centroid = Offset(250f, 500f),
            viewport = viewport,
            minZoom = ZoomMath.MIN_PDF_ZOOM,
            maxZoom = ZoomMath.MAX_PDF_ZOOM
        )
        assertEquals(1.25f, zoomedZ, 0.001f)
        // Clamped within +/- 125 horizontally and +/- 250 vertically
        assertTrue(zoomedPan.x in -125f..125f)
        assertTrue(zoomedPan.y in -250f..250f)
    }

    @Test
    fun normalizesLigaturesSoftHyphensAndDoesNotHijackRegularWords() {
        val cleaned = AbbreviationProcessor.normalizeForTranslation("ﬁnancial bankov\u00AD\nních\u200B o\u00ADffice ﬄ")
        assertEquals("financial bankovních office ffl", cleaned)

        // Regular everyday words must NOT return direct single-word abbreviation shortcuts
        assertEquals(null, AbbreviationProcessor.tryDirectAbbreviationLookup("Note", "en", TranslationLanguage.RUSSIAN))
        assertEquals(null, AbbreviationProcessor.tryDirectAbbreviationLookup("mimo", "cs", TranslationLanguage.RUSSIAN))
        assertEquals(null, AbbreviationProcessor.tryDirectAbbreviationLookup("bez", "cs", TranslationLanguage.ENGLISH))
        assertEquals(null, AbbreviationProcessor.tryDirectAbbreviationLookup("let", "cs", TranslationLanguage.RUSSIAN))
        assertEquals(null, AbbreviationProcessor.tryDirectAbbreviationLookup("byt", "cs", TranslationLanguage.ENGLISH))

        // Post-processing must not rewrite normal words like "mimo" or "note"
        val prose = AbbreviationProcessor.postProcessTranslation(
            original = "Platba mimo banku bez poplatku.",
            translated = "Платеж без комиссии mimo банковского счета.",
            sourceCode = "cs",
            targetLanguage = TranslationLanguage.RUSSIAN
        )
        assertTrue(prose.contains("без"))
        assertFalse(prose.contains("искл."))

        // Genuine abbreviations still translate accurately
        assertEquals("напр.", AbbreviationProcessor.tryDirectAbbreviationLookup("např.", "cs", TranslationLanguage.RUSSIAN))
        assertEquals("без", AbbreviationProcessor.tryDirectAbbreviationLookup("w/o", "en", TranslationLanguage.RUSSIAN))
    }

    @Test
    fun preservesFigureCodesGuardsIsolatedLettersAndLocalizesUnspacedUnits() {
        // Photo/figure codes and isolated single letters must stay untouched
        assertFalse(AbbreviationProcessor.isTranslatableText("f51"))
        assertFalse(AbbreviationProcessor.isTranslatableText("F51"))
        assertFalse(AbbreviationProcessor.isTranslatableText("f53"))
        assertFalse(AbbreviationProcessor.isTranslatableText("A1"))
        assertFalse(AbbreviationProcessor.isTranslatableText("Y"))
        assertFalse(AbbreviationProcessor.isTranslatableText("f"))
        assertFalse(AbbreviationProcessor.isTranslatableText("h"))
        assertFalse(AbbreviationProcessor.isTranslatableText("i"))

        // Genuine 1-letter abbreviations and full words remain translatable
        assertTrue(AbbreviationProcessor.isTranslatableText("p."))
        assertTrue(AbbreviationProcessor.isTranslatableText("№"))
        assertTrue(AbbreviationProcessor.isTranslatableText("г."))
        assertTrue(AbbreviationProcessor.isTranslatableText("p. 5"))
        assertTrue(AbbreviationProcessor.isTranslatableText("8mm"))

        // Both spaced and unspaced metric units localize without breaking "2024 yr."
        assertEquals(
            "8мм",
            AbbreviationProcessor.tryDirectAbbreviationLookup("8mm", "en", TranslationLanguage.RUSSIAN)
        )
        assertEquals(
            "Использовать плоские глаза 8мм (рис. 49).",
            AbbreviationProcessor.postProcessTranslation(
                original = "Use flat 8mm eyes (fig. 49).",
                translated = "Использовать плоские глаза 8mm (fig. 49).",
                sourceCode = "en",
                targetLanguage = TranslationLanguage.RUSSIAN
            )
        )
    }
}
