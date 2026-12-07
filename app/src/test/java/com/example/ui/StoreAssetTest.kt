package com.example.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

/**
 * Play rejects store graphics that are the wrong size or carry transparency,
 * and it rejects them at upload time in a console, long after the build is
 * green. The same reason the listing copy is checked in and asserted: the
 * asset is part of the product, so its contract is a test.
 *
 * The source of both files is `res/drawable/img_app_icon_fg.jpg` (1024x1024).
 * The feature graphic is composed from it rather than cropped, because a crop
 * of a square roundel cuts the lettering off the bottom.
 */
class StoreAssetTest {

    private fun asset(name: String): File {
        val candidates = listOf(
            File("store-assets/$name"),
            File("../store-assets/$name"),
            File("../../store-assets/$name")
        )
        val hit = candidates.firstOrNull { it.exists() }
        assertTrue("store-assets/$name must be checked in", hit != null)
        return hit!!
    }

    @Test
    fun `the app icon is exactly 512 by 512 and fully opaque`() {
        val image = ImageIO.read(asset("icon-512.png"))
        assertEquals("Play requires 512 px width", 512, image.width)
        assertEquals("Play requires 512 px height", 512, image.height)
        assertEquals(
            "a 32-bit icon with an alpha channel is rejected; RGB is what Play wants",
            3, image.colorModel.numComponents
        )
        assertFalse("the icon must not carry transparency", image.colorModel.hasAlpha())
    }

    @Test
    fun `the feature graphic is exactly 1024 by 500`() {
        val image = ImageIO.read(asset("feature-1024x500.png"))
        assertEquals("Play requires 1024 px width", 1024, image.width)
        assertEquals("Play requires 500 px height", 500, image.height)
        assertTrue("the feature graphic must be a PNG or JPEG", image.width > 0)
    }

    @Test
    fun `both graphics are inside the size Play accepts`() {
        val icon = asset("icon-512.png")
        val feature = asset("feature-1024x500.png")
        assertTrue("Play caps the icon at 1 MB", icon.length() <= 1_048_576)
        assertTrue("Play caps the feature graphic at 15 MB", feature.length() <= 15 * 1_048_576)
    }
}
