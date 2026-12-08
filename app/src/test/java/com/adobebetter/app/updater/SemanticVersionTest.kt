package com.adobebetter.app.updater

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SemanticVersionTest {

    @Test
    fun parsesStandardAndPrefixedVersions() {
        val v1 = SemanticVersion.parse("v1.2.3")!!
        val v2 = SemanticVersion.parse("1.2.3")!!
        assertEquals(v1, v2)
        assertEquals(1, v1.major)
        assertEquals(2, v1.minor)
        assertEquals(3, v1.patch)
        assertNull(v1.preRelease)

        val shortVer = SemanticVersion.parse("v2.0")!!
        assertEquals(2, shortVer.major)
        assertEquals(0, shortVer.minor)
        assertEquals(0, shortVer.patch)
    }

    @Test
    fun comparesNumericVersionsCorrectly() {
        val v100 = SemanticVersion.parse("v1.0.0")!!
        val v101 = SemanticVersion.parse("v1.0.1")!!
        val v120 = SemanticVersion.parse("1.2.0")!!
        val v1100 = SemanticVersion.parse("1.10.0")!!

        assertTrue(v101 > v100)
        assertTrue(v120 > v101)
        assertTrue(v1100 > v120)
    }

    @Test
    fun stableReleaseOutranksPreRelease() {
        val beta = SemanticVersion.parse("v1.5.0-beta.1")!!
        val rc = SemanticVersion.parse("v1.5.0-rc.1")!!
        val stable = SemanticVersion.parse("v1.5.0")!!

        assertTrue(rc > beta)
        assertTrue(stable > rc)
        assertTrue(stable > beta)
    }

    @Test
    fun rejectsInvalidTags() {
        assertNull(SemanticVersion.parse(""))
        assertNull(SemanticVersion.parse("latest"))
        assertNull(SemanticVersion.parse("release-2026"))
    }
}
