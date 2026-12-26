package com.omnilab.touch.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChordStrumSequencerTest {

    @Test
    fun defaultStepsAreValidAndStepCountClampsToFourOrEight() {
        val seq = ChordStrumSequencer()
        assertEquals(4, seq.stepCount)
        assertEquals(ChordStrumSequencer.MAX_STEPS, seq.steps.size)

        for (st in seq.steps) {
            assertTrue(st.rootIdx in 0 until MusicTheory.NUM_ROOTS)
            assertTrue(st.typeIdx in 0 until MusicTheory.NUM_CHORD_TYPES)
            assertTrue(st.beats in ChordStrumSequencer.VALID_BEATS)
            assertTrue(st.strumPattern in 0 until ChordStrumSequencer.NUM_STRUM_PATTERNS)
        }

        seq.stepCount = 8
        assertEquals(8, seq.stepCount)
        seq.selectedStep = 7
        seq.stepCount = 4
        assertEquals(4, seq.stepCount)
        assertEquals(3, seq.selectedStep)
    }

    @Test
    fun stepEditingAndBankImportWorkAccurately() {
        val seq = ChordStrumSequencer()
        seq.setStepChord(0, 5, 0) // C Major
        seq.cycleStepRoot(0, -1)
        assertEquals(4, seq.steps[0].rootIdx) // F
        seq.cycleStepType(0, +1)
        assertEquals(1, seq.steps[0].typeIdx) // Minor

        seq.steps[0].beats = 1
        seq.cycleStepBeats(0)
        assertEquals(2, seq.steps[0].beats)
        seq.cycleStepBeats(0)
        assertEquals(4, seq.steps[0].beats)
        seq.cycleStepBeats(0)
        assertEquals(1, seq.steps[0].beats)

        val roots = intArrayOf(0, 1, 2, 3, 4, 5, 6, 7)
        val types = intArrayOf(7, 6, 5, 4, 3, 2, 1, 0)
        seq.importFromBank(roots, types, baseOffset = 0)
        for (i in 0 until 8) {
            assertEquals(roots[i], seq.steps[i].rootIdx)
            assertEquals(types[i], seq.steps[i].typeIdx)
        }

        seq.applyGlobalStrumStyle(3) // ARPEGIO
        for (st in seq.steps) {
            assertEquals(ChordStrumSequencer.STRUM_ARP, st.strumPattern)
        }
    }

    @Test
    fun playbackLoopAdvancesChordsTriggersStrumsAndRespectsMute() {
        val seq = ChordStrumSequencer()
        seq.stepCount = 4
        seq.steps[0].apply { rootIdx = 5; typeIdx = 0; beats = 1; strumPattern = ChordStrumSequencer.STRUM_UP }
        seq.steps[1].apply { rootIdx = 6; typeIdx = 0; beats = 1; strumPattern = ChordStrumSequencer.STRUM_DOWN }
        seq.steps[2].apply { rootIdx = 8; typeIdx = 1; beats = 1; strumPattern = ChordStrumSequencer.STRUM_MUTE }
        seq.steps[3].apply { rootIdx = 4; typeIdx = 0; beats = 1; strumPattern = ChordStrumSequencer.STRUM_ARP }

        val chordEvents = mutableListOf<Triple<Int, Int, Boolean>>()
        val pluckedStrings = mutableListOf<Int>()

        // At 120 BPM, 1 eighth note = 250ms, 1 beat = 500ms, full 4-step loop = 2000ms
        seq.start(0L)
        var t = 0L
        while (t <= 2100L) {
            seq.tick(
                nowMs = t,
                bpm = 120f,
                onChordChanged = { stepIdx, rIdx, _, gateOn ->
                    chordEvents.add(Triple(stepIdx, rIdx, gateOn))
                },
                onPluckString = { strIdx, _ ->
                    pluckedStrings.add(strIdx)
                }
            )
            t += 10L
        }

        // Expect steps 0, 1, 2, 3, and wrap back to 0
        assertTrue("Expected at least 5 chord changes, got ${chordEvents.size}", chordEvents.size >= 5)
        assertEquals(Triple(0, 5, true), chordEvents[0])
        assertEquals(Triple(1, 6, true), chordEvents[1])
        assertEquals(Triple(2, 8, false), chordEvents[2]) // Mute step -> gate false
        assertEquals(Triple(3, 4, true), chordEvents[3])
        assertEquals(Triple(0, 5, true), chordEvents[4])  // Looped back to step 0

        // Step 0 swept up from 0..15, Step 1 swept down from 15..0
        assertEquals(0, pluckedStrings.first())
        assertTrue(pluckedStrings.contains(15))
        seq.stop()
        assertFalse(seq.isPlaying)
    }

    @Test
    fun singleStepPreviewSweepsWithoutLoopPlaying() {
        val seq = ChordStrumSequencer()
        seq.steps[0].strumPattern = ChordStrumSequencer.STRUM_DOWN
        assertFalse(seq.isPlaying)

        val plucked = mutableListOf<Int>()
        seq.triggerStepPreview(0, nowMs = 100L)
        var t = 100L
        while (t <= 600L) {
            seq.tick(
                nowMs = t,
                bpm = 112f,
                onChordChanged = { _, _, _, _ -> },
                onPluckString = { s, _ -> plucked.add(s) }
            )
            t += 10L
        }

        assertEquals(MusicTheory.NUM_STRINGS, plucked.size)
        assertEquals(15, plucked.first())
        assertEquals(0, plucked.last())
    }

    @Test
    fun serializeAndDeserializeRoundTripAndResilience() {
        val original = ChordStrumSequencer()
        original.stepCount = 8
        original.steps[0] = ChordStrumSequencer.Step(2, 3, 2, ChordStrumSequencer.STRUM_PULSE)
        original.steps[7] = ChordStrumSequencer.Step(11, 7, 1, ChordStrumSequencer.STRUM_MUTE)

        val encoded = original.serialize()
        val restored = ChordStrumSequencer()
        restored.deserialize(encoded)

        assertEquals(8, restored.stepCount)
        for (i in 0 until ChordStrumSequencer.MAX_STEPS) {
            assertEquals(original.steps[i], restored.steps[i])
        }

        // Malformed input must not throw or corrupt state
        restored.deserialize("garbage;data,here")
        assertEquals(8, restored.stepCount)
    }
}
