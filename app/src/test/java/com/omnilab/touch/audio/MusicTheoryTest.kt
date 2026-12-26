package com.omnilab.touch.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicTheoryTest {

    @Test
    fun circleOfFifthsLayoutHasAllTwelveUniqueSemitones() {
        assertEquals(MusicTheory.NUM_ROOTS, MusicTheory.DISPLAY_ROOTS.size)
        val semitones = MusicTheory.DISPLAY_ROOTS.map { it.semitone }.toSet()
        assertEquals(12, semitones.size)
        assertEquals("C", MusicTheory.DISPLAY_ROOTS[5].name)
        assertEquals(0, MusicTheory.DISPLAY_ROOTS[5].semitone)
    }

    @Test
    fun midiFrequencyTableMatchesEqualTemperament() {
        assertEquals(440.0f, MusicTheory.MIDI_FREQS[69], 0.01f) // A4
        assertEquals(261.63f, MusicTheory.MIDI_FREQS[60], 0.05f) // C4
        assertEquals(880.0f, MusicTheory.MIDI_FREQS[81], 0.05f) // A5
        assertEquals("A4", MusicTheory.MIDI_NOTE_LABELS[69])
        assertEquals("C4", MusicTheory.MIDI_NOTE_LABELS[60])
    }

    @Test
    fun chordMetadataTablesCoverAll96ChordsAndClampOutOfRange() {
        assertEquals(96, MusicTheory.CHORD_SYMBOLS.size)
        assertEquals(96, MusicTheory.CHORD_FULL_NAMES.size)
        assertEquals(96, MusicTheory.CHORD_NOTES_SUMMARY.size)

        assertEquals("C", MusicTheory.getChordSymbol(5, 0))
        assertEquals("Cm", MusicTheory.getChordSymbol(5, 1))
        assertEquals("G7", MusicTheory.getChordSymbol(6, 2))
        assertEquals("CM7", MusicTheory.getChordSymbol(5, 3))
        assertEquals("C Major", MusicTheory.getChordFullName(5, 0))
        assertEquals("C · E · G", MusicTheory.getChordNotesSummary(5, 0))

        // Out-of-bounds indices clamp safely instead of throwing
        assertEquals(MusicTheory.getChordSymbol(0, 0), MusicTheory.getChordSymbol(-5, -1))
        assertEquals(MusicTheory.getChordSymbol(11, 7), MusicTheory.getChordSymbol(99, 99))
    }

    @Test
    fun strumPlateNotesSpan16StringsInAscendingPitchOrder() {
        val midi = IntArray(MusicTheory.NUM_STRINGS)
        val freqs = FloatArray(MusicTheory.NUM_STRINGS)

        // C Major starting at octave 3 (C3 = MIDI 48)
        MusicTheory.fillStrumPlateNotes(
            rootSemitone = 0,
            chordTypeIdx = 0,
            baseOctave = 3,
            outMidi = midi,
            outFreqs = freqs
        )

        val expectedFirstSix = intArrayOf(48, 52, 55, 60, 64, 67)
        assertArrayEquals(expectedFirstSix, midi.sliceArray(0 until 6))

        for (i in 1 until MusicTheory.NUM_STRINGS) {
            assertTrue("String $i should be strictly higher than string ${i - 1}", midi[i] > midi[i - 1])
            assertTrue("Freq $i should be strictly higher than freq ${i - 1}", freqs[i] > freqs[i - 1])
        }
    }

    @Test
    fun chordVoicingReturnsFourVoicesForTriadsAndFiveForSevenths() {
        val freqs = FloatArray(5)
        val midi = IntArray(5)

        val triadCount = MusicTheory.fillChordVoicingFreqs(
            rootSemitone = 0, // C
            chordTypeIdx = 0, // Major
            outFreqs = freqs,
            outMidi = midi
        )
        assertEquals(4, triadCount)
        assertArrayEquals(intArrayOf(36, 48, 52, 55), midi.sliceArray(0 until triadCount))

        val seventhCount = MusicTheory.fillChordVoicingFreqs(
            rootSemitone = 7, // G
            chordTypeIdx = 2, // Dominant 7th
            outFreqs = freqs,
            outMidi = midi
        )
        assertEquals(5, seventhCount)
        assertArrayEquals(intArrayOf(43, 55, 59, 62, 65), midi.sliceArray(0 until seventhCount))
    }
}
