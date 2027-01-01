package com.example.player

import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class PlaybackBeatsTest {
    private val start = 1_234_567_890_000_000L
    private fun BeatWindow.at(ms: Int) = pulseAt(start + ms * 1_000_000L)

    private fun quantizedTone(gainAt: (Int) -> Double): BeatWindow {
        val rate = 16_000
        val pcm = FloatArray(2 * rate) { frame ->
            val sample = gainAt(frame / 16) * sin(2 * PI * 100 * frame / rate)
            (sample * 32768).roundToInt() / 32768f
        }
        return analyzeBeats(pcm, pcm.size, rate, start)
    }

    @Test fun quietPeaksKeepTheirStrengthRelativeToTheLocalBackground() {
        val levels = listOf(1, 100, 1000).map { attenuation ->
            val beats = quantizedTone { ms ->
                val factor = when (ms) {
                    in 500..579 -> 2
                    in 1100..1179 -> 4
                    else -> 1
                }
                .18 * factor / attenuation
            }
            assertEquals(0f, beats.at(490), .01f)
            assertEquals(0f, beats.at(1000), .01f)
            val soft = beats.at(540)
            val strong = beats.at(1140)
            assertTrue("Потерян тихий пик при ослаблении в $attenuation раз", soft > .45f)
            assertTrue("Пропала разница между пиками", strong > soft + .15f)
            soft
        }
        assertTrue(levels.max() - levels.min() < .07f)
    }

    @Test fun firstQuietPeakAfterALargeVolumeDropIsVisible() {
        val beats = quantizedTone { ms ->
            when (ms) {
                in 0..399 -> .4
                in 600..669 -> .0008
                else -> .0004
            }
        }
        assertEquals(0f, beats.at(590), .01f)
        assertTrue(beats.at(640) > .4f)
        assertTrue((600..640).all { beats.at(it) >= beats.at(it - 1) })
        assertTrue((641..920).all { beats.at(it) <= beats.at(it - 1) })
        assertEquals(0f, beats.at(920), .01f)
    }

    @Test fun quietSteadyNoiseDoesNotPumpTheWaves() {
        val random = Random(42)
        val pcm = FloatArray(48_000 * 3) { random.nextInt(-24, 25) / 32768f }
        val beats = analyzeBeats(pcm, pcm.size, 48_000, start)
        assertTrue((0..2990 step 10).maxOf { beats.at(it) } < .3f)
    }

    @Test fun aFaintAttackDoesNotHideAStrongerHitImmediatelyAfterIt() {
        val beats = quantizedTone { ms ->
            when (ms) {
                in 500..519 -> .0006
                in 560..649 -> .0024
                else -> .0004
            }
        }
        assertTrue(beats.at(600) > .8f)
        assertTrue(beats.at(600) > beats.at(540))
    }

    @Test fun followsUnevenBassHitsOverASustainedToneAtDifferentRates() {
        for (rate in listOf(8000, 22050, 44100, 48000, 96000)) {
            val hits = listOf(180, 640, 980, 1570)
            val pcm = FloatArray(2 * rate) { frame ->
                val t = frame.toDouble() / rate
                val gain = if (hits.any { t >= it / 1000.0 && t < (it + 90) / 1000.0 }) .55 else 0.0
                (.12 * sin(2 * PI * 440 * t) + gain * sin(2 * PI * 70 * t)).toFloat()
            }
            val beats = analyzeBeats(pcm, pcm.size, rate, start)
            for (hit in hits) {
                assertTrue("До удара $hit мс на $rate Гц", beats.at(hit - 10) < .24f)
                assertTrue("Пропущен удар $hit мс на $rate Гц", beats.at(hit + 30) > .72f)
                assertTrue("Нет спада после $hit мс на $rate Гц", beats.at(hit + 245) < .2f)
            }
        }
    }

    @Test fun sustainedNotesAndSilenceDoNotInventBeats() {
        for (frequency in listOf(0, 20, 33, 55, 80, 440, 2700)) {
            val pcm = FloatArray(48000) { (.25 * sin(2 * PI * frequency * it / 48000)).toFloat() }
            val beats = analyzeBeats(pcm, pcm.size, 48000, start)
            assertTrue("Ложные удары на $frequency Гц", (350..990).all { beats.at(it) < .08f })
        }
    }

    @Test fun percussionTriggersAPulseAndExpiredAudioDoesNotLeakIntoNextWindow() {
        val pcm = FloatArray(48000) { if (it >= 4800) (.25 * sin(2 * PI * 2700 * it / 48000)).toFloat() else 0f }
        val beats = analyzeBeats(pcm, 7200, 48000, start)
        assertEquals(0f, beats.at(-1), 0f)
        assertEquals(0f, beats.at(100), 0f)
        assertTrue(beats.at(130) > .45f)
        assertEquals((beats.at(110) + beats.at(120)) / 2, beats.at(115), .0001f)
        assertEquals(0f, beats.at(151), 0f)
        assertEquals(0f, beats.at(250), 0f)
        assertEquals(0f, analyzeBeats(pcm, 0, 48000, start).at(0), 0f)
    }
}
