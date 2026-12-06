package com.example.ui.components

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The settings page was an `AlertDialog` with its content in a fixed
 * `height = 520.dp` box:
 *
 *   - on a short screen (or landscape, or with a large font scale) the last
 *     section was clipped and there was no way to scroll to it;
 *   - on a tall screen the fixed box left a large empty gap above Close;
 *   - the theme / language / refresh-interval rows put the label and a
 *     read-only `TextField` side by side with `weight(1f)` each, so the value
 *     was truncated and the tap target was half a row wide on a 360dp phone;
 *   - the refresh-interval field carried `weight(1f)` inside an
 *     `ExposedDropdownMenuBox` (a Box), where row weight does nothing.
 *
 * The page is now a screen-sized `Dialog` with a fixed header, a scrolling
 * body and a fixed action bar, and the fields are full width under their
 * labels.
 */
class SettingsLayoutTest {

    private fun source(): String {
        val candidates = listOf(
            java.io.File("src/main/java/com/example/ui/components/SettingsDialog.kt"),
            java.io.File("../app/src/main/java/com/example/ui/components/SettingsDialog.kt"),
            java.io.File("app/src/main/java/com/example/ui/components/SettingsDialog.kt")
        )
        return candidates.first { it.exists() }.readText().replace("\r\n", "\n")
    }

    @Test
    fun `the page is not an alert dialog with a fixed height`() {
        val file = source()
        assertFalse(
            "an AlertDialog wraps the page in its own title/padding layout and " +
                "cannot size itself to the screen",
            file.contains("AlertDialog(")
        )
        assertFalse(
            "a hard-coded 520dp body clips every section below the fold on short screens",
            file.contains("height(520.dp)")
        )
    }

    @Test
    fun `the dialog fills the screen and the body scrolls between fixed bars`() {
        val file = source()
        assertTrue(
            "the dialog must opt out of the 560dp platform width",
            file.contains("usePlatformDefaultWidth = false")
        )
        assertTrue(
            "the body must take the remaining height and scroll",
            file.contains(".weight(1f)\n                        .verticalScroll(rememberScrollState())")
        )
        assertTrue(
            "the body must clear the keyboard while the password fields are focused",
            file.contains(".imePadding()")
        )
    }

    @Test
    fun `the section fields span the row under their labels`() {
        val file = source()
        assertFalse(
            "weight inside ExposedDropdownMenuBox (a Box) is ignored and the field " +
                "overflows its row",
            file.contains(".menuAnchor()\n                        .weight(1f)")
        )
        assertTrue(
            "the dropdown fields must not be squeezed into half a row",
            file.contains(".menuAnchor()\n                    .fillMaxWidth()") ||
                file.contains(".menuAnchor()\n                .fillMaxWidth()")
        )
    }

    @Test
    fun `the craftsman and client blocks are alternatives`() {
        val file = source()
        val craftsman = file.indexOf("if (isCraftsman) {")
        assertTrue("the craftsman branch must exist", craftsman > 0)
        val elseAt = file.indexOf("} else {", craftsman)
        assertTrue("the client hint must be the other branch", elseAt > craftsman)
        val section = file.indexOf("SectionHeader", craftsman)
        assertTrue("the craftsman form belongs inside its branch", section > craftsman)
        assertTrue(
            "the client hint must not render inside the craftsman branch",
            file.indexOf("craftsmanClientHint", craftsman) > elseAt
        )
    }

    @Test
    fun `the craftsman form stacks its fields and sizes the description`() {
        val file = source()
        val start = file.indexOf("private fun CraftsmanSection(")
        assertTrue("CraftsmanSection must exist", start > 0)
        val end = file.indexOf("private fun AppearanceSection(", start)
        val body = file.substring(start, end)
        assertFalse(
            "wilaya and commune used to share one row, truncating both on a 360dp phone",
            body.contains("modifier = Modifier.weight(1f)")
        )
        assertFalse(
            "a fixed 70dp description box cuts the third line at a large font scale",
            body.contains("height(70.dp)")
        )
        assertTrue("the description needs room for its lines", body.contains("minLines = 3"))
        assertTrue(
            "the phone field should offer the phone keyboard",
            body.contains("keyboardType = KeyboardType.Phone")
        )
    }
}
