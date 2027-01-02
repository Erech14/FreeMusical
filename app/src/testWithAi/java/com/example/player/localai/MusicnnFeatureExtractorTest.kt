package com.example.player.localai

import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicnnFeatureExtractorTest {
    private val extractor = MusicnnFeatureExtractor()

    @Test
    fun matchesEssentiaAcrossFramesAndSlaneyBands() {
        // Эталон Essentia 2.1b6.dev1389, PCM float32 из формулы ниже:
        // tf = essentia.standard.TensorflowInputMusiCNN()
        // mel = np.array([tf(f) for f in essentia.standard.FrameGenerator(
        //     pcm, frameSize=512, hopSize=256, startFromZero=False)][:187])
        val pcm = FloatArray(48000) { i -> ((i * 7919L + i * 13L * i) % 65536 - 32768) / 65536f }
        val mel = extractor.extract(pcm)
        assertEquals(187 * 96, mel.size)
        assertTrue(mel.all { it.isFinite() && it >= 0f })
        assertEquals(3.3427244087, mel.average(), 1e-6)
        val bands = intArrayOf(0, 1, 12, 31, 32, 55, 80, 95)
        fun checkFrame(frame: Int, vararg expected: Float) {
            val actual = FloatArray(bands.size) { mel[frame * 96 + bands[it]] }
            assertArrayEquals("Кадр $frame", expected, actual, 3e-5f)
        }
        checkFrame(0, 2.1735215f, 0.9420567f, 3.299296f, 2.0015361f, 2.0745637f, 4.3097343f, 3.337825f, 2.8831272f)
        checkFrame(1, 2.482696f, 2.595723f, 3.3274312f, 2.5004625f, 2.6112666f, 3.198377f, 3.2382405f, 3.6561124f)
        checkFrame(93, 1.7695457f, 3.3493237f, 3.2870293f, 3.2971523f, 3.6737654f, 3.445028f, 3.124708f, 3.799863f)
        checkFrame(186, 4.199391f, 4.073196f, 4.866042f, 4.490158f, 3.8669832f, 3.3918877f, 2.5574765f, 2.639789f)
    }

    @Test
    fun oneKhzToneMatchesEssentiaIncludingBothPaddedEdges() {
        val pcm = FloatArray(186 * 256) { (0.5 * sin(2 * PI * it / 16)).toFloat() }
        val mel = extractor.extract(pcm)
        assertEquals(5.4822187f, mel[31], 2e-5f)
        assertEquals(6.057387f, mel[96 + 31], 2e-5f)
        assertEquals(5.488844f, mel[186 * 96 + 31], 2e-5f)
        assertEquals(0.25421092f, mel.last(), 2e-5f)
    }

    @Test
    fun overlappingPatchesUseTheSameRealSamplesAtTheSeam() {
        val pcm = FloatArray(72000) { (it % 47 - 23) / 24f }
        val first = extractor.extract(pcm)
        val second = extractor.extract(pcm.copyOfRange(92 * 256, pcm.size), firstCenter = 256)
        assertArrayEquals(first.copyOfRange(93 * 96, first.size), second.copyOfRange(0, 94 * 96), 0f)
    }

    @Test
    fun shortSignalRepeatsCompleteMelFramesAfterPadding() {
        val mel = extractor.extract(floatArrayOf(1f))
        assertEquals(2.5064864f, mel[0], 1e-6f)
        assertEquals(2.5062966f, mel[95], 1e-6f)
        assertTrue((96 until 192).all { mel[it] == 0f })
        for (i in 192 until mel.size) assertEquals(mel[i % 192], mel[i], 0f)
        assertTrue(extractor.extract(FloatArray(1234)).all { it == 0f })
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsMissingAudio() {
        extractor.extract(floatArrayOf())
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNonFiniteAudio() {
        extractor.extract(floatArrayOf(Float.NaN))
    }
}
