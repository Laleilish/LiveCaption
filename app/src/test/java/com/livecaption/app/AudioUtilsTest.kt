package com.livecaption.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class AudioUtilsTest {

    @Test
    fun resample16kTo24k_producesExactThreeToTwoByteLength() {
        val input = ByteArray(1280) // 640 samples (40ms at 16kHz)
        val output = AudioUtils.resample16kTo24k(input)
        assertEquals(1920, output.size) // 960 samples (40ms at 24kHz)
    }

    @Test
    fun resample16kTo24k_handlesEmptyAndSingleByteSafely() {
        assertEquals(0, AudioUtils.resample16kTo24k(ByteArray(0)).size)
        assertEquals(0, AudioUtils.resample16kTo24k(ByteArray(1)).size)
    }

    @Test
    fun resample16kTo24k_preservesSilence() {
        val silence = ByteArray(160)
        val output = AudioUtils.resample16kTo24k(silence)
        assertArrayEquals(ByteArray(240), output)
    }

    @Test
    fun resample16kTo24k_interpolatesLinearSamples() {
        // Two 16-bit samples: 0 and 3000 -> 3 output samples at pos 0.0 (0), 0.6667 (2000), 1.3333 (3000)
        val input = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(0)
            .putShort(3000)
            .array()

        val output = AudioUtils.resample16kTo24k(input)
        assertEquals(6, output.size)

        val outBuf = ByteBuffer.wrap(output).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0, outBuf.getShort(0).toInt())
        assertEquals(2000, outBuf.getShort(2).toInt())
        assertEquals(3000, outBuf.getShort(4).toInt())
    }

    @Test
    fun pcm16ToWav_writesValidRiffWaveHeaderAndPayload() {
        val pcm = byteArrayOf(0x01, 0x02, 0x03, 0x04)
        val wav = AudioUtils.pcm16ToWav(pcm, sampleRate = 16000, channels = 1, bitsPerSample = 16)

        assertEquals(44 + pcm.size, wav.size)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
        assertEquals("fmt ", String(wav, 12, 4, Charsets.US_ASCII))
        assertEquals("data", String(wav, 36, 4, Charsets.US_ASCII))

        val header = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(36 + pcm.size, header.getInt(4))
        assertEquals(16, header.getInt(16)) // PCM subchunk size
        assertEquals(1, header.getShort(20).toInt()) // PCM format
        assertEquals(1, header.getShort(22).toInt()) // mono
        assertEquals(16000, header.getInt(24)) // sample rate
        assertEquals(32000, header.getInt(28)) // byte rate
        assertEquals(2, header.getShort(32).toInt()) // block align
        assertEquals(16, header.getShort(34).toInt()) // bits per sample
        assertEquals(pcm.size, header.getInt(40)) // data size

        assertArrayEquals(pcm, wav.copyOfRange(44, wav.size))
    }
}
