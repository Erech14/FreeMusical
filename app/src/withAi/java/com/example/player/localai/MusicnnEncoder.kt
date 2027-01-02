package com.example.player.localai

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import com.example.data.Track
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

class MusicnnEncoder(context: Context) : Closeable {
    companion object {
        const val VERSION = "msd-musicnn-1/onnx-e9347e05/mel-v1/mean12"
        const val DIMENSION = 200
        const val INPUT = "model/Placeholder:0"
        const val OUTPUT = "model/dense/BiasAdd:0"
        private val environment by lazy { OrtEnvironment.getEnvironment().apply { setTelemetry(false) } }
    }

    private val decoder = AudioDecoder(context)
    private val buffer = ByteBuffer.allocateDirect(187 * 96 * Float.SIZE_BYTES)
        .order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val session = OrtSession.SessionOptions().use { options ->
        options.setIntraOpNumThreads(1)
        options.setInterOpNumThreads(1)
        val bytes = context.assets.open("msd-musicnn-1.onnx").use { it.readBytes() }
        val opened = environment.createSession(bytes, options)
        try {
            checkTensor(opened.inputInfo.getValue(INPUT).info as TensorInfo, 187, 96)
            checkTensor(opened.outputInfo.getValue(OUTPUT).info as TensorInfo, DIMENSION.toLong())
            opened
        } catch (error: Exception) {
            opened.close()
            throw error
        }
    }

    private fun checkTensor(info: TensorInfo, vararg dimensions: Long) {
        require(info.type == OnnxJavaType.FLOAT && info.shape.first() in listOf(-1L, 1L) &&
            info.shape.drop(1) == dimensions.toList())
    }

    internal fun infer(mel: FloatArray): FloatArray {
        require(mel.size == buffer.capacity() && mel.all { it.isFinite() })
        buffer.clear()
        buffer.put(mel)
        buffer.flip()
        OnnxTensor.createTensor(environment, buffer, longArrayOf(1, 187, 96)).use { input ->
            session.run(mapOf(INPUT to input), setOf(OUTPUT)).use { results ->
                val output = results[0] as OnnxTensor
                require(output.info.shape.contentEquals(longArrayOf(1, DIMENSION.toLong())))
                return FloatArray(DIMENSION).also { output.floatBuffer.get(it) }
            }
        }
    }

    suspend fun encode(track: Track): FloatArray {
        val mean = EmbeddingMean()
        decoder.forEachPatch(track) { mean.add(infer(it)) }
        return mean.normalized()
    }

    override fun close() = session.close()
}

internal class EmbeddingMean {
    private val sum = DoubleArray(MusicnnEncoder.DIMENSION)
    private var count = 0

    fun add(values: FloatArray) {
        require(values.size == sum.size && values.all { it.isFinite() } && values.any { it != 0f })
        for (index in sum.indices) sum[index] += values[index].toDouble()
        count++
    }

    fun normalized(): FloatArray {
        require(count > 0)
        val norm = sqrt(sum.sumOf { it * it })
        require(norm.isFinite() && norm > 0)
        return FloatArray(sum.size) { (sum[it] / norm).toFloat() }
    }
}
