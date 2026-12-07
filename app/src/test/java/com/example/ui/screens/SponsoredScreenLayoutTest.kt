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
        // Two "advertise here" buttons stacked, one inside the empty card and
        // one as a footer text button, both firing onAdvertise. On the device
        // they read as the same control twice, and the lower one looks like a
        // link because it carries no button shape.
        val emptyStart = file.indexOf("private fun EmptyVipCard(")
        val emptyEnd = file.indexOf("@Composable", emptyStart)
        assertTrue("EmptyVipCard must exist", emptyStart > 0)
        val emptyBody = file.substring(emptyStart, emptyEnd)
        assertTrue(
            "the empty card is the only place the call to action belongs while the list is empty",
            emptyBody.contains("Localization.vipAdvertiseButton(language)")
        )

        val footerStart = file.indexOf("private fun AdvertiseFooter(")
        assertTrue(
            "the footer must not exist: it duplicates the empty card's button",
            footerStart < 0
        )
        assertFalse(
            "and no item may render it",
            file.contains("item(key = \"vip_footer\")")
        )
    }
}
