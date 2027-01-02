package com.example.ui.components

import com.example.player.BeatWindow
import org.junit.Assert.*
import org.junit.Test

class WaveMotionTest {
    private val hit = BeatWindow(0L, FloatArray(100) { 1f })

    @Test fun outerEdgeFollowsTheInnerEdgeAndReleasesSmoothly() {
        val motion = WaveMotion()
        fun frame(window: BeatWindow?) = motion.advance(motion.elapsed, motion.elapsed + 16_000_000L, window)

        frame(hit)
        assertTrue(motion.pulse in 0.1f..0.5f)
        assertTrue(motion.outerPulse > 0f && motion.outerPulse < motion.pulse)
        repeat(12) { frame(hit) }
        val before = motion.outerPulse
        frame(null)
        assertTrue(motion.outerPulse < before && motion.outerPulse > .8f)
        assertTrue(motion.pulse < motion.outerPulse)
        repeat(19) { frame(null) }
        assertEquals(0f, motion.outerPulse, .001f)
    }

    @Test fun sameTravelTimeAtDifferentFrameRates() {
        fun at100ms(frames: Int): WaveMotion {
            val motion = WaveMotion()
            for (i in 1..frames) {
                motion.advance((i - 1) * 100_000_000L / frames, i * 100_000_000L / frames, hit)
            }
            return motion
        }
        val reference = at100ms(6)
        for (frames in listOf(3, 9, 12)) {
            val motion = at100ms(frames)
            assertEquals(reference.elapsed, motion.elapsed)
            assertEquals(reference.pulse, motion.pulse, .001f)
            assertEquals(reference.outerPulse, motion.outerPulse, .001f)
        }
    }
}
