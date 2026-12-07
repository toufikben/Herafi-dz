package com.example.ui.screens

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Walking the fourth tab on the device showed two things the unit tests did
 * not: the empty state and the footer both said "أعلن هنا", one above the
 * other, and the bottom bar was visibly uneven — the fourth label wrapped to
 * two lines and pushed its icon up, so the four items did not share a
 * baseline, and three different accent colours were in use for four items.
 */
class SponsoredScreenLayoutTest {

    private fun source(): String {
        val candidates = listOf(
            java.io.File("src/main/java/com/example/ui/screens/SponsoredScreen.kt"),
            java.io.File("../app/src/main/java/com/example/ui/screens/SponsoredScreen.kt"),
            java.io.File("app/src/main/java/com/example/ui/screens/SponsoredScreen.kt")
        )
        return candidates.first { it.exists() }.readText().replace("\r\n", "\n")
    }

    @Test
    fun `the empty state does not repeat the advertise call to action`() {
        val file = source()

        // The screenshot showed "أعلن هنا" twice: once as the button inside the
        // empty card, once as a bare TextButton directly under it. Both fire the
        // same callback, so the second is not a second action - it is the same
        // action drawn as a link, which reads as a decoration that happens to be
        // clickable. The footer belongs only under real listings.
        val emptyCard = file.indexOf("private fun EmptyVipCard(")
        assertTrue("EmptyVipCard must exist", emptyCard > 0)

        val footerCallAt = file.indexOf("AdvertiseFooter(language = language, onAdvertise = onAdvertise)")
        assertTrue("the footer must still exist for the populated list", footerCallAt > 0)

        // The call sits inside the non-empty branch: the `} else {` that closes
        // the empty branch must come before it.
        val emptyBranch = file.indexOf("if (listings.isEmpty()) {")
        assertTrue("the empty branch must exist", emptyBranch > 0)
        val elseBranch = file.indexOf("} else {", emptyBranch)
        assertTrue("the populated branch must exist", elseBranch > emptyBranch)
        assertTrue(
            "the advertise footer rendered outside the populated branch, so the " +
                "empty screen showed the same call to action twice",
            footerCallAt > elseBranch
        )

        // And it must not be a separate unconditional list item any more.
        assertFalse(
            "an unconditional footer item is what produced the duplicate",
            file.indexOf("item(key = \"vip_footer\")") < elseBranch &&
                file.indexOf("item(key = \"vip_footer\")") > 0
        )
    }

    @Test
    fun `the empty card keeps a real button, not a text link`() {
        val file = source()
        val start = file.indexOf("private fun EmptyVipCard(")
        val body = file.substring(start, file.indexOf("@Composable", start))
        assertTrue(
            "the single remaining control must be a Button so it looks pressable",
            body.contains("Button(")
        )
        assertFalse(
            "a TextButton here is the shape that made the duplicate look like a link",
            body.contains("TextButton(")
        )
    }
}
