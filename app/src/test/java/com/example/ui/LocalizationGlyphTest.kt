package com.example.ui

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The in-app text must render on the cheapest supported phone.
 *
 * The account badge carried a person / tools emoji (U+1F464, U+1F6E0). The
 * device font on the test phone has no glyph for either, so the badge showed
 * "حساب زبون مسجل ??", which reads like a broken string. The label alone
 * carries the meaning; the emoji only added a failure mode.
 */
class LocalizationGlyphTest {

    private fun source(relative: String): String {
        val candidates = listOf(
            java.io.File("src/main/java/$relative"),
            java.io.File("../app/src/main/java/$relative"),
            java.io.File("app/src/main/java/$relative")
        )
        return candidates.first { it.exists() }.readText()
    }

    private val emojiRanges = listOf(
        0x1F000..0x1FAFF, // pictographs, emoticons, transport, supplemental
        0x2600..0x27BF, // misc symbols and dingbats
        0x2B00..0x2BFF, // arrows and geometric shapes
        0xFE0F..0xFE0F // variation selector that makes an emoji coloured
    )

    private fun emojiIn(text: String): Char? =
        text.firstOrNull { ch -> emojiRanges.any { ch.code in it } }

    @Test
    fun `localized strings contain no emoji`() {
        val file = source("com/example/ui/Localization.kt")
        val found = emojiIn(file)
        assertTrue(
            "U+%04X in Localization.kt has no glyph on low-end fonts and renders as '??'".format(found?.code ?: 0),
            found == null
        )
    }

    @Test
    fun `the auth dialog adds no emoji of its own`() {
        val file = source("com/example/ui/components/AuthDialog.kt")
        val found = emojiIn(file)
        assertTrue(
            "U+%04X in AuthDialog.kt renders as '??' on a device without an emoji font".format(found?.code ?: 0),
            found == null
        )
    }
}
