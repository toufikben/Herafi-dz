package com.example.data.remote

import com.example.data.model.AlgeriaWilayas
import com.example.data.model.AppLanguage
import com.example.ui.Localization
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for the P1 fixes that are pure JVM logic (no Android/Room needed).
 * Run with: ./gradlew testDebugUnitTest --tests com.example.data.remote.P1RegressionTest
 */
class P1RegressionTest {

    @Test
    fun `N1 wilaya list has 69 contiguous codes`() {
        assertEquals(69, AlgeriaWilayas.list.size)
        assertEquals((1..69).toList(), AlgeriaWilayas.list.map { it.code })
    }

    @Test
    fun `N1 new wilayas 59 to 69 are present`() {
        for (code in 59..69) {
            assertTrue("wilaya $code missing", AlgeriaWilayas.isValidCode(code))
            assertTrue(AlgeriaWilayas.getByCode(code).nameAr.isNotBlank())
        }
    }

    @Test
    fun `N1 normalizeCode clamps out of range values`() {
        assertEquals(1, AlgeriaWilayas.normalizeCode(0))
        assertEquals(69, AlgeriaWilayas.normalizeCode(70))
        assertEquals(58, AlgeriaWilayas.normalizeCode(58))
        assertFalse(AlgeriaWilayas.isValidCode(70))
    }

    @Test
    fun `N1 all wilayas label says 69 in every language`() {
        for (lang in AppLanguage.entries) {
            assertTrue(lang.name, Localization.allWilayas(lang).contains("69"))
        }
    }

    @Test
    fun `N8 review timestamps keep server value instead of sync time`() {
        val withMillis = parseIsoTimestamp("2026-09-07T10:15:30.123Z")
        val withOffset = parseIsoTimestamp("2026-09-07T12:15:30.123+02:00")
        assertNotEquals(null, withMillis)
        assertEquals(withMillis, withOffset)
        assertNull(parseIsoTimestamp("not-a-date"))
        assertNull(parseIsoTimestamp(null))
    }
}
