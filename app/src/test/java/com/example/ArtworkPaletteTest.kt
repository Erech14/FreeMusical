package com.example

import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.graphics.ColorUtils
import com.example.ui.components.ArtworkPalette
import com.example.ui.components.artworkPalette
import com.example.ui.components.paletteFromPixels
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class ArtworkPaletteTest {
    private fun hsl(color: Int) = FloatArray(3).also { ColorUtils.colorToHSL(color, it) }

    @Test fun smallColoredDetailSurvivesBlackWhiteAndTransparentBackgrounds() {
        for (background in listOf(Color.BLACK, Color.WHITE, Color.TRANSPARENT)) {
            val pixels = IntArray(100) { background }
            pixels[0] = Color.GREEN
            assertEquals(120f, hsl(paletteFromPixels(pixels, dark = true).dominant)[0], 1f)
        }
    }

    @Test fun achromaticArtStaysNeutralAndEmptyArtUsesVinylColors() {
        for (color in listOf(Color.WHITE, Color.GRAY, Color.BLACK)) {
            val palette = paletteFromPixels(intArrayOf(color), dark = true)
            for (tone in listOf(palette.dominant, palette.accent, palette.detail)) {
                assertTrue(hsl(tone)[1] < .2f)
            }
            assertNotEquals(palette.dominant, palette.accent)
        }
        assertEquals(ArtworkPalette.Vinyl, paletteFromPixels(intArrayOf(Color.TRANSPARENT), dark = true))
    }

    @Test fun distinctHuesStaySeparateAndRedsAcrossZeroAverageToRed() {
        val pixels = intArrayOf(0xffff0010.toInt(), 0xffff1000.toInt(), Color.BLUE, Color.GREEN, Color.BLUE)
        val palette = paletteFromPixels(pixels, dark = true)
        val hues = listOf(palette.dominant, palette.accent, palette.detail).map { hsl(it)[0] }.sorted()
        assertEquals(0f, hues[0], 1f)
        assertEquals(120f, hues[1], 1f)
        assertEquals(240f, hues[2], 1f)
    }

    @Test fun centerCropIgnoresPanoramaEdgesAndKeepsTheCachedBitmapIntact() {
        val art = Bitmap.createBitmap(120, 40, Bitmap.Config.RGB_565)
        art.eraseColor(Color.RED)
        art.setPixels(IntArray(40 * 40) { Color.BLUE }, 0, 40, 40, 0, 40, 40)
        val original = art.copy(Bitmap.Config.RGB_565, false)
        val dark = hsl(artworkPalette(art, dark = true).dominant)
        val light = hsl(artworkPalette(art, dark = false).dominant)
        assertEquals(240f, dark[0], 1f)
        assertEquals(dark[0], light[0], 1f)
        assertTrue(dark[2] > light[2])
        assertTrue(art.sameAs(original))
    }
}
