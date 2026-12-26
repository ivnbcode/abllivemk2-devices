package com.omnilab.touch.audio

import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.tanh

/**
 * Zero-allocation Vintage Grit DSP Processor for the OM-84 Rhythm & Auto-Bass section.
 *
 * Modes:
 * - [MODE_OFF]: Clean analog drums & bass passthrough
 * - [MODE_BITCRUSH]: Vintage 8-bit/12-bit sample-rate decimation + bit-depth quantization + warm DAC filter
 * - [MODE_FUZZ]: Asymmetric transistor/diode analog fuzz saturation + DC blocker + vintage cabinet roll-off
 * - [MODE_CRUSH_FUZZ]: Lo-fi bitcrusher feeding into warm analog fuzz for dusty cassette/beatbox grit
 */
class RhythmVintageFx {

    companion object {
        const val MODE_OFF = 0
        const val MODE_BITCRUSH = 1
        const val MODE_FUZZ = 2
        const val MODE_CRUSH_FUZZ = 3

        val MODE_NAMES = arrayOf("OFF", "BITCRUSH", "FUZZ", "CRUSH+FUZZ")
    }

    private var holdCounter = 0
    private var heldSample = 0f
    private var dcPrevIn = 0f
    private var dcPrevOut = 0f
    private var toneLpState = 0f

    fun reset() {
        holdCounter = 0
        heldSample = 0f
        dcPrevIn = 0f
        dcPrevOut = 0f
        toneLpState = 0f
    }

    /**
     * Processes a single mono rhythm sample without allocating memory.
     */
    fun processSample(input: Float, mode: Int, amount: Float): Float {
        if (mode == MODE_OFF || amount <= 0.01f) {
            return input
        }
        val amt = amount.coerceIn(0f, 1f)
        var wet = input

        // Stage 1: Vintage Bitcrusher (Sample-and-Hold decimation + Bit quantization)
        if (mode == MODE_BITCRUSH || mode == MODE_CRUSH_FUZZ) {
            val holdPeriod = 1 + (amt * amt * 13f).toInt()
            if (holdCounter <= 0) {
                // Smoothly crush from ~10 bits down to ~3.2 bits
                val bits = 10.0f - amt * 6.8f
                val stepScale = 2.0f.pow(bits - 1.0f)
                val quantized = floor((wet * stepScale) + 0.5f) / stepScale
                heldSample = quantized
                holdCounter = holdPeriod
            }
            holdCounter--
            wet = heldSample
        }

        // Stage 2: Vintage Analog Transistor/Diode Fuzz (Asymmetric waveshaper + DC blocker)
        if (mode == MODE_FUZZ || mode == MODE_CRUSH_FUZZ) {
            val drive = 1.4f + amt * 11.5f
            val biased = wet * drive + (0.06f * amt)
            val shaped = if (biased >= 0f) {
                tanh(biased.toDouble()).toFloat()
            } else {
                // Slightly harder negative knee for warm even-order tube/transistor harmonics
                tanh((biased * 1.25f).toDouble()).toFloat() * 0.88f
            }

            // 1-pole DC blocker (removes asymmetry DC offset)
            val dcBlocked = shaped - dcPrevIn + 0.995f * dcPrevOut
            dcPrevIn = shaped
            dcPrevOut = dcBlocked

            // Automatic level compensation so fuzz sits cleanly in the mix
            val compGain = 1.0f / (1.0f + amt * 0.55f)
            wet = dcBlocked * compGain * 1.15f
        }

        // Warm vintage DAC / speaker lowpass filter to tame harsh aliasing
        val lpAlpha = (0.68f - amt * 0.30f).coerceIn(0.28f, 0.75f)
        toneLpState += lpAlpha * (wet - toneLpState)

        // Dry/wet blend keeps low-end punch intact even at high grit settings
        val dryMix = (1.0f - amt * 0.85f).coerceIn(0.15f, 1.0f)
        val wetMix = (amt * 0.92f).coerceIn(0.08f, 0.95f)
        return (input * dryMix + toneLpState * wetMix).coerceIn(-1.2f, 1.2f)
    }
}
