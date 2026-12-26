package com.omnilab.touch.midi

import org.junit.Assert.assertEquals
import org.junit.Test

class MidiProtocolTest {

    @Test
    fun pitchBend14BitEncodesCenterBoundsAndClamps() {
        assertEquals(8192, MidiOutputEngine.encodePitchBend14Bit(0f))
        assertEquals(16383, MidiOutputEngine.encodePitchBend14Bit(1f))
        assertEquals(1, MidiOutputEngine.encodePitchBend14Bit(-1f))
        assertEquals(16383, MidiOutputEngine.encodePitchBend14Bit(5f))
        assertEquals(1, MidiOutputEngine.encodePitchBend14Bit(-5f))
    }

    @Test
    fun parseBleMidiPacketDecodesSingleAndMultiNoteEvents() {
        // BLE MIDI packet with 2 Note On messages (C4=60 vel 100, E4=64 vel 90)
        val packet = byteArrayOf(
            0x80.toByte(), // Header
            0x81.toByte(), 0x90.toByte(), 60, 100, // Timestamp + Note On C4
            0x82.toByte(), 0x90.toByte(), 64, 90   // Timestamp + Note On E4
        )
        val decoded = ArrayList<Triple<Int, Int, Int>>()
        MidiOutputEngine.parseBleMidiPacket(packet) { st, d1, d2 ->
            decoded.add(Triple(st, d1, d2))
        }

        assertEquals(2, decoded.size)
        assertEquals(Triple(0x90, 60, 100), decoded[0])
        assertEquals(Triple(0x90, 64, 90), decoded[1])
    }

    @Test
    fun parseBleMidiPacketHandlesRunningStatus() {
        val packet = byteArrayOf(
            0x80.toByte(),
            0x80.toByte(), 0x90.toByte(), 60, 100,
            64, 95, // Running status without repeated timestamp/status
            67, 88
        )
        val decoded = ArrayList<Triple<Int, Int, Int>>()
        MidiOutputEngine.parseBleMidiPacket(packet) { st, d1, d2 ->
            decoded.add(Triple(st, d1, d2))
        }

        assertEquals(3, decoded.size)
        assertEquals(Triple(0x90, 60, 100), decoded[0])
        assertEquals(Triple(0x90, 64, 95), decoded[1])
        assertEquals(Triple(0x90, 67, 88), decoded[2])
    }
}
