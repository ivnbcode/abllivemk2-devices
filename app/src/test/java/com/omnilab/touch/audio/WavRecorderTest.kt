package com.omnilab.touch.audio

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WavRecorderTest {

    @Test
    fun buildWavHeaderProducesValid44ByteStereoPcmHeader() {
        val sampleRate = 48000
        val channels = 2
        val dataBytes = 192000 // 1 second of 48kHz 16-bit stereo

        val header = WavRecorder.buildWavHeader(sampleRate, channels, dataBytes)
        assertEquals(44, header.size)

        val buf = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("RIFF", String(header, 0, 4, Charsets.US_ASCII))
        assertEquals(36 + dataBytes, buf.getInt(4))
        assertEquals("WAVE", String(header, 8, 4, Charsets.US_ASCII))
        assertEquals("fmt ", String(header, 12, 4, Charsets.US_ASCII))
        assertEquals(16, buf.getInt(16)) // PCM chunk size
        assertEquals(1.toShort(), buf.getShort(20)) // AudioFormat = PCM
        assertEquals(channels.toShort(), buf.getShort(22))
        assertEquals(sampleRate, buf.getInt(24))
        assertEquals(sampleRate * channels * 2, buf.getInt(28)) // byteRate
        assertEquals((channels * 2).toShort(), buf.getShort(32)) // blockAlign
        assertEquals(16.toShort(), buf.getShort(34)) // bitsPerSample
        assertEquals("data", String(header, 36, 4, Charsets.US_ASCII))
        assertEquals(dataBytes, buf.getInt(40))
    }
}
