package com.example.ui.components

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The requests list sized itself with `Modifier.height(360.dp)`.
 *
 * With one request that left a blank 360dp block above Close, and inside an
 * `AlertDialog` on a short screen the fixed height could not shrink, so the
 * list pushed the action row out of view. `heightIn(max = …)` keeps the cap
 * while letting the list take only the height its rows need.
 */
class ServiceRequestsDialogLayoutTest {

    private fun source(): String {
        val candidates = listOf(
            java.io.File("src/main/java/com/example/ui/components/ServiceRequestsDialog.kt"),
            java.io.File("../app/src/main/java/com/example/ui/components/ServiceRequestsDialog.kt"),
            java.io.File("app/src/main/java/com/example/ui/components/ServiceRequestsDialog.kt")
        )
        return candidates.first { it.exists() }.readText().replace("\r\n", "\n")
    }

    @Test
    fun `the list is capped, not fixed`() {
        val file = source()
        assertFalse(
            "a fixed height leaves blank space with few rows and cannot shrink on a short screen",
            file.contains("LazyColumn(modifier = Modifier.height(360.dp)")
        )
        assertTrue(
            "the list still needs an upper bound so a long history stays inside the dialog",
            file.contains("LazyColumn(modifier = Modifier.heightIn(max = 360.dp)")
        )
    }
}
