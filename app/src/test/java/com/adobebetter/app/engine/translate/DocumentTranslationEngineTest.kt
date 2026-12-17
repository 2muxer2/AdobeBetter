package com.adobebetter.app.engine.translate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentTranslationEngineTest {

    @Test
    fun pickSafeMarkerBaseAvoidsCollisionsWithNumbersInBatch() {
        val cleanBatch = listOf("Banka je věřitel – klient je dlužník.", "Přehled je dostupný na stránkách ČNB.")
        assertEquals(9100, DocumentTranslationEngine.pickSafeMarkerBase(cleanBatch))

        val collidingBatch = listOf("Číslo smlouvy 9101 bylo změněno.", "Kód 9200 platí od ledna.")
        val safeBase = DocumentTranslationEngine.pickSafeMarkerBase(collidingBatch)
        assertTrue(safeBase >= 9300)
        assertEquals(0, safeBase % 100)
    }

    @Test
    fun packAndUnpackMarkedBatchHandlesBracketVariants() {
        val inputs = listOf(
            "Aktivní operace: poskytování úvěrů a půjček.",
            "V ČR působí v současnosti 45 bank a poboček zahraničních bank.",
            "Podle číselného kódu určíme druh banky: např. 123456/0100."
        )
        val packed = DocumentTranslationEngine.packMarkedBatch(inputs, 9100)
        assertTrue(packed.contains("[9100]\n"))
        assertTrue(packed.contains("[9101]\n"))
        assertTrue(packed.contains("[9102]\n"))

        // Simulate translator altering bracket styles around numeric markers (parentheses / CJK brackets)
        val simulatedResponse = """
            [9100]
            Активные операции: предоставление кредитов и займов.

            (9101)
            В Чехии в настоящее время действуют 45 банков и филиалов иностранных банков.

            【9102】
            По числовому коду определяем тип банка: напр. 123456/0100.
        """.trimIndent()

        val unpacked = DocumentTranslationEngine.unpackMarkedBatch(simulatedResponse, 3, 9100)
        assertNotNull(unpacked)
        assertEquals(3, unpacked!!.size)
        assertEquals("Активные операции: предоставление кредитов и займов.", unpacked[0])
        assertEquals("В Чехии в настоящее время действуют 45 банков и филиалов иностранных банков.", unpacked[1])
        assertEquals("По числовому коду определяем тип банка: напр. 123456/0100.", unpacked[2])
    }

    @Test
    fun unpackMarkedBatchReturnsNullWhenMarkerIsMissing() {
        val missingMarker = """
            [9100]
            Первый сегмент.
            Второй сегмент без маркера.
        """.trimIndent()
        assertNull(DocumentTranslationEngine.unpackMarkedBatch(missingMarker, 2, 9100))
    }
}
