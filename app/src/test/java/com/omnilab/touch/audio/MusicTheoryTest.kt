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

    @Test
    fun transposeShiftsStrumPlateAndChordVoicingAccurately() {
        val midiNormal = IntArray(MusicTheory.NUM_STRINGS)
        val midiUp3 = IntArray(MusicTheory.NUM_STRINGS)
        val freqs = FloatArray(MusicTheory.NUM_STRINGS)

        MusicTheory.fillStrumPlateNotes(0, 0, 3, midiNormal, freqs, transposeSemitones = 0)
        MusicTheory.fillStrumPlateNotes(0, 0, 3, midiUp3, freqs, transposeSemitones = 3)

        for (i in 0 until MusicTheory.NUM_STRINGS) {
            assertEquals(midiNormal[i] + 3, midiUp3[i])
        }
    }

    @Test
    fun autoBassGeneratesValidPatternNotesAndRespectsSilenceSteps() {
        // Disco pattern hits root on 0 and octave on 2
        val rootStep = MusicTheory.getAutoBassMidi(0, 0, step = 0, pattern = 3, transposeSemitones = 0)
        val octStep = MusicTheory.getAutoBassMidi(0, 0, step = 2, pattern = 3, transposeSemitones = 0)
        val silentStep = MusicTheory.getAutoBassMidi(0, 0, step = 1, pattern = 3, transposeSemitones = 0)

        assertEquals(36, rootStep) // C2
        assertEquals(48, octStep) // C3
        assertEquals(-1, silentStep)
        assertEquals(-1, MusicTheory.getAutoBassMidi(0, 0, step = 0, pattern = 0))
    }

    @Test
    fun midiChordDetectorRecognizesTriadsSeventhsAndSingleNotes() {
        val held = BooleanArray(128)

        // Empty -> -1
        assertEquals(-1, MusicTheory.detectChordFromMidiNotes(held))

        // C Major (C4=60, E4=64, G4=67) -> rootIdx=5 (C), typeIdx=0 (Major)
        held[60] = true; held[64] = true; held[67] = true
        val cMaj = MusicTheory.detectChordFromMidiNotes(held)
        assertEquals("C", MusicTheory.getChordSymbol(cMaj ushr 4, cMaj and 0x0F))

        // G7 (G3=55, B3=59, D4=62, F4=65)
        held.fill(false)
        held[55] = true; held[59] = true; held[62] = true; held[65] = true
        val g7 = MusicTheory.detectChordFromMidiNotes(held)
        assertEquals("G7", MusicTheory.getChordSymbol(g7 ushr 4, g7 and 0x0F))

        // A Minor (A3=57, C4=60, E4=64)
        held.fill(false)
        held[57] = true; held[60] = true; held[64] = true
        val am = MusicTheory.detectChordFromMidiNotes(held)
        assertEquals("Am", MusicTheory.getChordSymbol(am ushr 4, am and 0x0F))

        // Single F note with fallback Minor -> Fm
        held.fill(false)
        held[53] = true
        val singleF = MusicTheory.detectChordFromMidiNotes(held, fallbackTypeIdx = 1)
        assertEquals("Fm", MusicTheory.getChordSymbol(singleF ushr 4, singleF and 0x0F))
    }

    @Test
    fun popularProgressionsHaveValidIndicesAndChordPreviews() {
        assertEquals(12, MusicTheory.POPULAR_PROGRESSIONS.size)
        for (preset in MusicTheory.POPULAR_PROGRESSIONS) {
            assertEquals("Progression ${preset.id} must have 8 roots", 8, preset.roots.size)
            assertEquals("Progression ${preset.id} must have 8 types", 8, preset.types.size)
            for (i in 0 until 8) {
                assertTrue(preset.roots[i] in 0 until MusicTheory.NUM_ROOTS)
                assertTrue(preset.types[i] in 0 until MusicTheory.NUM_CHORD_TYPES)
            }
            assertTrue(preset.chordPreview().isNotBlank())
        }
        assertEquals("C · G · Am · F", MusicTheory.POPULAR_PROGRESSIONS[0].chordPreview())
    }
}
