package com.example.player.localai

import org.junit.Assert.assertArrayEquals
import org.junit.Test

class EmbeddingMeanTest {
    @Test
    fun averagesBeforeNormalization() {
        val mean = EmbeddingMean()
        mean.add(FloatArray(200).apply { this[0] = 3f })
        mean.add(FloatArray(200).apply { this[1] = 4f })
        assertArrayEquals(FloatArray(200).apply { this[0] = .6f; this[1] = .8f }, mean.normalized(), 1e-6f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNonFinitePatch() {
        EmbeddingMean().add(FloatArray(200).apply { this[0] = Float.NaN })
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsZeroNormAfterAveraging() {
        EmbeddingMean().apply {
            add(FloatArray(200) { 1f })
            add(FloatArray(200) { -1f })
        }.normalized()
    }
}
