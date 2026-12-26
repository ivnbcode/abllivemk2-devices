package com.omnilab.touch.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class RhythmVintageFxTest {

    @Test
    fun offModeAndZeroAmountAreBitExactPassthrough() {
        val fx = RhythmVintageFx()
        val samples = floatArrayOf(0f, 0.25f, -0.5f, 0.88f, -0.95f)
        for (s in samples) {
            assertEquals(s, fx.processSample(s, RhythmVintageFx.MODE_OFF, 0.8f), 0.0f)
            assertEquals(s, fx.processSample(s, RhythmVintageFx.MODE_BITCRUSH, 0.0f), 0.0f)
            assertEquals(s, fx.processSample(s, RhythmVintageFx.MODE_FUZZ, 0.0f), 0.0f)
        }
    }

    @Test
    fun bitcrushProducesFiniteBoundedGritDifferentFromCleanSignal() {
        val fx = RhythmVintageFx()
        var diffSum = 0f
        for (i in 0 until 256) {
            val input = sin(i * 2.0 * PI / 32.0).toFloat() * 0.7f
            val out = fx.processSample(input, RhythmVintageFx.MODE_BITCRUSH, 0.75f)
            assertTrue("Output must be finite", out.isFinite())
            assertTrue("Output must stay within [-1.2, 1.2]", abs(out) <= 1.2f)
            diffSum += abs(out - input)
        }
        assertTrue("Bitcrush must measurably alter the waveform", diffSum > 1.0f)
    }

    @Test
    fun analogFuzzAndCrushFuzzStayBoundedAndSaturateSignal() {
        for (mode in intArrayOf(RhythmVintageFx.MODE_FUZZ, RhythmVintageFx.MODE_CRUSH_FUZZ)) {
            val fx = RhythmVintageFx()
            var peak = 0f
            var diffSum = 0f
            for (i in 0 until 512) {
                val input = sin(i * 2.0 * PI / 48.0).toFloat() * 0.6f
                val out = fx.processSample(input, mode, 0.85f)
                assertTrue("Mode $mode output must be finite", out.isFinite())
                assertTrue("Mode $mode output must stay bounded", abs(out) <= 1.2f)
                if (abs(out) > peak) peak = abs(out)
                diffSum += abs(out - input)
            }
            assertTrue("Mode $mode should produce audible energy", peak > 0.1f)
            assertNotEquals(0f, diffSum, 0.001f)
        }
    }
}
