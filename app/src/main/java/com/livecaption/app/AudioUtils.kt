package com.livecaption.app

import java.io.ByteArrayOutputStream
import kotlin.math.floor
import kotlin.math.roundToInt

object AudioUtils {

    /**
     * Resamples 16-bit signed little-endian mono PCM from 16kHz to 24kHz (3:2 ratio)
     * using linear interpolation.
     */
    fun resample16kTo24k(pcm16k: ByteArray): ByteArray {
        val inputSamples = pcm16k.size / 2
        if (inputSamples <= 0) return ByteArray(0)

        val outputSamples = (inputSamples * 3) / 2
        val out = ByteArray(outputSamples * 2)

        for (i in 0 until outputSamples) {
            val srcPos = i * 2.0 / 3.0
            val idx0 = floor(srcPos).toInt().coerceIn(0, inputSamples - 1)
            val idx1 = (idx0 + 1).coerceIn(0, inputSamples - 1)
            val frac = srcPos - idx0

            val s0 = readSampleLE(pcm16k, idx0)
            val s1 = readSampleLE(pcm16k, idx1)
            val interpolated = (s0 + (s1 - s0) * frac).roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())

            out[i * 2] = (interpolated and 0xFF).toByte()
            out[i * 2 + 1] = ((interpolated shr 8) and 0xFF).toByte()
        }
        return out
    }

    /**
     * Wraps raw PCM16 little-endian audio bytes in a standard 44-byte RIFF/WAVE header.
     */
    fun pcm16ToWav(
        pcmData: ByteArray,
        sampleRate: Int = 16000,
        channels: Int = 1,
        bitsPerSample: Int = 16
    ): ByteArray {
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8
        val dataSize = pcmData.size
        val chunkSize = 36 + dataSize

        val out = ByteArrayOutputStream(44 + dataSize)
        out.write(byteArrayOf('R'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 'F'.code.toByte()))
        writeIntLE(out, chunkSize)
        out.write(byteArrayOf('W'.code.toByte(), 'A'.code.toByte(), 'V'.code.toByte(), 'E'.code.toByte()))
        out.write(byteArrayOf('f'.code.toByte(), 'm'.code.toByte(), 't'.code.toByte(), ' '.code.toByte()))
        writeIntLE(out, 16) // Subchunk1Size for PCM
        writeShortLE(out, 1) // AudioFormat = 1 (PCM)
        writeShortLE(out, channels)
        writeIntLE(out, sampleRate)
        writeIntLE(out, byteRate)
        writeShortLE(out, blockAlign)
        writeShortLE(out, bitsPerSample)
        out.write(byteArrayOf('d'.code.toByte(), 'a'.code.toByte(), 't'.code.toByte(), 'a'.code.toByte()))
        writeIntLE(out, dataSize)
        out.write(pcmData)
        return out.toByteArray()
    }

    private fun readSampleLE(pcm: ByteArray, sampleIndex: Int): Int {
        val byteIndex = sampleIndex * 2
        val lo = pcm[byteIndex].toInt() and 0xFF
        val hi = pcm[byteIndex + 1].toInt() shl 8
        return (lo or hi).toShort().toInt()
    }

    private fun writeIntLE(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value shr 8) and 0xFF)
        out.write((value shr 16) and 0xFF)
        out.write((value shr 24) and 0xFF)
    }

    private fun writeShortLE(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value shr 8) and 0xFF)
    }
}
