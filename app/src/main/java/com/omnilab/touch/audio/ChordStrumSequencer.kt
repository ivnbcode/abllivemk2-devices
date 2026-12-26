package com.omnilab.touch.audio

/**
 * Zero-allocation, BPM-synchronized Chord & Strum Programmer/Sequencer for OMNI-TOUCH MkII.
 *
 * Allows users to program 4 or 8 musical steps, each with:
 * - Chord root (0..11 in Circle-of-Fifths order) and chord type (0..7)
 * - Beat duration (1, 2, or 4 beats)
 * - Individual strum/rasgueo pattern (HOLD, UP, DOWN, ALT, PULSE, ARP 1/8, PAUSE)
 *
 * Pure Kotlin with deterministic timestamp-based ticking so it is 100% unit-testable
 * and stays tightly synchronized with the synth, MIDI output, and Strumplate glow animations.
 */
class ChordStrumSequencer {

    companion object {
        const val MAX_STEPS = 8

        const val STRUM_HOLD = 0
        const val STRUM_UP = 1
        const val STRUM_DOWN = 2
        const val STRUM_ALT = 3
        const val STRUM_PULSE = 4
        const val STRUM_ARP = 5
        const val STRUM_MUTE = 6
        const val NUM_STRUM_PATTERNS = 7

        val STRUM_SHORT_NAMES = arrayOf(
            "HOLD",
            "↑ SUB",
            "↓ BAJ",
            "⇅ ALT",
            "♫ PUL",
            "✦ ARP",
            "⊘ OFF"
        )

        val STRUM_FULL_NAMES = arrayOf(
            "SOLO ACORDE",
            "↑ SUBIR",
            "↓ BAJAR",
            "⇅ VAIVÉN",
            "♫ PULSO",
            "✦ ARPA 1/8",
            "⊘ PAUSA"
        )

        val VALID_BEATS = intArrayOf(1, 2, 4)

        val GLOBAL_STYLE_NAMES = arrayOf(
            "POP ⇅",
            "BALADA ↑",
            "ACÚSTICO ♫",
            "ARPEGIO ✦",
            "SOLO ACORDE"
        )

        private const val SWEEP_STEP_MS = 18L
    }

    data class Step(
        var rootIdx: Int,
        var typeIdx: Int,
        var beats: Int = 4,
        var strumPattern: Int = STRUM_UP
    )

    // Default 8-step sequence (C - G - Am - F - Dm - Em - G7 - CM7) with musical strums
    val steps: Array<Step> = arrayOf(
        Step(5, 0, 4, STRUM_UP),    // 1: C
        Step(6, 0, 4, STRUM_ALT),   // 2: G
        Step(8, 1, 4, STRUM_UP),    // 3: Am
        Step(4, 0, 4, STRUM_PULSE), // 4: F
        Step(7, 1, 4, STRUM_UP),    // 5: Dm
        Step(9, 1, 4, STRUM_ALT),   // 6: Em
        Step(6, 2, 4, STRUM_DOWN),  // 7: G7
        Step(5, 3, 4, STRUM_UP)     // 8: CM7
    )

    var stepCount: Int = 4
        set(value) {
            field = if (value >= 8) 8 else 4
            if (selectedStep >= field) selectedStep = field - 1
            if (currentPlayStep >= field) currentPlayStep = 0
        }

    var selectedStep: Int = 0
        set(value) {
            field = value.coerceIn(0, MAX_STEPS - 1)
        }

    var isPlaying: Boolean = false
        private set

    var currentPlayStep: Int = 0
        private set

    var currentBeatInStep: Int = 0
        private set

    var globalStyleIndex: Int = 0
        private set

    // Internal playback timing state (zero allocation)
    private var nextSubBeatMs: Long = 0L
    private var subBeatInStep: Int = 0 // 1/8th note counter (0 .. beats*2 - 1)
    private var altFlip: Boolean = false

    // Active strum sweep state (can run during playback OR during single-step preview)
    private var sweepActive: Boolean = false
    private var sweepCurrentString: Int = 0
    private var sweepEndString: Int = 0
    private var sweepDirection: Int = 1
    private var sweepVelocity: Float = 0.82f
    private var sweepNextMs: Long = 0L

    fun start(nowMs: Long) {
        isPlaying = true
        currentPlayStep = 0
        currentBeatInStep = 0
        subBeatInStep = 0
        nextSubBeatMs = nowMs
        sweepActive = false
    }

    fun stop() {
        isPlaying = false
        sweepActive = false
        subBeatInStep = 0
        currentBeatInStep = 0
    }

    /**
     * Triggers an immediate one-shot strum sweep for the given step (useful while editing).
     */
    fun triggerStepPreview(stepIdx: Int, nowMs: Long) {
        val step = steps[stepIdx.coerceIn(0, MAX_STEPS - 1)]
        when (step.strumPattern) {
            STRUM_UP, STRUM_ARP -> startSweep(0, MusicTheory.NUM_STRINGS - 1, 0.84f, nowMs)
            STRUM_DOWN -> startSweep(MusicTheory.NUM_STRINGS - 1, 0, 0.84f, nowMs)
            STRUM_ALT -> {
                val goDown = altFlip
                altFlip = !altFlip
                if (goDown) startSweep(MusicTheory.NUM_STRINGS - 1, 0, 0.82f, nowMs)
                else startSweep(0, MusicTheory.NUM_STRINGS - 1, 0.82f, nowMs)
            }
            STRUM_PULSE -> startSweep(MusicTheory.NUM_STRINGS - 1, 2, 0.86f, nowMs)
            else -> sweepActive = false
        }
    }

    fun importFromBank(roots: IntArray, types: IntArray, baseOffset: Int) {
        for (i in 0 until MAX_STEPS) {
            val idx = baseOffset + i
            if (idx in roots.indices && idx in types.indices) {
                steps[i].rootIdx = roots[idx].coerceIn(0, MusicTheory.NUM_ROOTS - 1)
                steps[i].typeIdx = types[idx].coerceIn(0, MusicTheory.NUM_CHORD_TYPES - 1)
            }
        }
    }

    fun cycleGlobalStrumStyle(): String {
        globalStyleIndex = (globalStyleIndex + 1) % GLOBAL_STYLE_NAMES.size
        applyGlobalStrumStyle(globalStyleIndex)
        return GLOBAL_STYLE_NAMES[globalStyleIndex]
    }

    fun applyGlobalStrumStyle(styleIdx: Int) {
        val safeStyle = styleIdx.coerceIn(0, GLOBAL_STYLE_NAMES.lastIndex)
        globalStyleIndex = safeStyle
        for (i in 0 until MAX_STEPS) {
            steps[i].strumPattern = when (safeStyle) {
                0 -> if (i % 2 == 0) STRUM_UP else STRUM_ALT      // POP ⇅
                1 -> STRUM_UP                                      // BALADA ↑
                2 -> STRUM_PULSE                                   // ACÚSTICO ♫
                3 -> STRUM_ARP                                     // ARPEGIO ✦
                else -> STRUM_HOLD                                 // SOLO ACORDE
            }
        }
    }

    fun cycleStepRoot(stepIdx: Int, delta: Int = 1) {
        val s = steps[stepIdx.coerceIn(0, MAX_STEPS - 1)]
        s.rootIdx = ((s.rootIdx + delta) % MusicTheory.NUM_ROOTS + MusicTheory.NUM_ROOTS) % MusicTheory.NUM_ROOTS
    }

    fun cycleStepType(stepIdx: Int, delta: Int = 1) {
        val s = steps[stepIdx.coerceIn(0, MAX_STEPS - 1)]
        s.typeIdx = ((s.typeIdx + delta) % MusicTheory.NUM_CHORD_TYPES + MusicTheory.NUM_CHORD_TYPES) % MusicTheory.NUM_CHORD_TYPES
    }

    fun cycleStepBeats(stepIdx: Int) {
        val s = steps[stepIdx.coerceIn(0, MAX_STEPS - 1)]
        s.beats = when (s.beats) {
            1 -> 2
            2 -> 4
            else -> 1
        }
    }

    fun cycleStepStrum(stepIdx: Int) {
        val s = steps[stepIdx.coerceIn(0, MAX_STEPS - 1)]
        s.strumPattern = (s.strumPattern + 1) % NUM_STRUM_PATTERNS
    }

    fun setStepChord(stepIdx: Int, rootIdx: Int, typeIdx: Int) {
        val s = steps[stepIdx.coerceIn(0, MAX_STEPS - 1)]
        s.rootIdx = rootIdx.coerceIn(0, MusicTheory.NUM_ROOTS - 1)
        s.typeIdx = typeIdx.coerceIn(0, MusicTheory.NUM_CHORD_TYPES - 1)
    }

    /**
     * Advances the sequencer and any active strum sweep.
     * Returns true if animation frames should continue to be requested.
     */
    fun tick(
        nowMs: Long,
        bpm: Float,
        onChordChanged: (stepIdx: Int, rootIdx: Int, typeIdx: Int, gateActive: Boolean) -> Unit,
        onPluckString: (stringIdx: Int, velocity: Float) -> Unit
    ): Boolean {
        val safeBpm = bpm.coerceIn(70f, 160f)
        val eighthMs = (30_000f / safeBpm).toLong().coerceAtLeast(90L)

        if (isPlaying && nowMs >= nextSubBeatMs) {
            val step = steps[currentPlayStep]
            val totalSubBeats = (step.beats.coerceIn(1, 4)) * 2

            if (subBeatInStep == 0) {
                val gateOn = step.strumPattern != STRUM_MUTE
                onChordChanged(currentPlayStep, step.rootIdx, step.typeIdx, gateOn)
            }

            currentBeatInStep = subBeatInStep / 2
            handleStepSubBeat(step, subBeatInStep, totalSubBeats, nowMs, onPluckString)

            subBeatInStep++
            if (subBeatInStep >= totalSubBeats) {
                subBeatInStep = 0
                currentPlayStep = (currentPlayStep + 1) % stepCount
            }
            nextSubBeatMs = nowMs + eighthMs
        }

        if (sweepActive && nowMs >= sweepNextMs) {
            onPluckString(sweepCurrentString, sweepVelocity)
            if (sweepCurrentString == sweepEndString) {
                sweepActive = false
            } else {
                sweepCurrentString += sweepDirection
                sweepNextMs = nowMs + SWEEP_STEP_MS
            }
        }

        return isPlaying || sweepActive
    }

    private fun handleStepSubBeat(
        step: Step,
        subBeat: Int,
        totalSubBeats: Int,
        nowMs: Long,
        onPluckString: (stringIdx: Int, velocity: Float) -> Unit
    ) {
        when (step.strumPattern) {
            STRUM_UP -> {
                if (subBeat == 0) {
                    startSweep(0, MusicTheory.NUM_STRINGS - 1, 0.84f, nowMs)
                }
            }
            STRUM_DOWN -> {
                if (subBeat == 0) {
                    startSweep(MusicTheory.NUM_STRINGS - 1, 0, 0.84f, nowMs)
                }
            }
            STRUM_ALT -> {
                val midSubBeat = totalSubBeats / 2
                if (subBeat == 0) {
                    if (step.beats == 1) {
                        val goDown = altFlip
                        altFlip = !altFlip
                        if (goDown) startSweep(MusicTheory.NUM_STRINGS - 1, 0, 0.82f, nowMs)
                        else startSweep(0, MusicTheory.NUM_STRINGS - 1, 0.82f, nowMs)
                    } else {
                        startSweep(0, MusicTheory.NUM_STRINGS - 1, 0.84f, nowMs)
                    }
                } else if (step.beats >= 2 && subBeat == midSubBeat) {
                    startSweep(MusicTheory.NUM_STRINGS - 1, 2, 0.76f, nowMs)
                }
            }
            STRUM_PULSE -> {
                if (subBeat % 2 == 0) {
                    val beatIdx = subBeat / 2
                    if (beatIdx % 2 == 0) {
                        startSweep(MusicTheory.NUM_STRINGS - 1, 2, 0.86f, nowMs)
                    } else {
                        startSweep(4, MusicTheory.NUM_STRINGS - 3, 0.68f, nowMs)
                    }
                }
            }
            STRUM_ARP -> {
                val strIdx = (subBeat * 2) % MusicTheory.NUM_STRINGS
                onPluckString(strIdx, 0.78f)
            }
            else -> {
                // STRUM_HOLD and STRUM_MUTE do not trigger strums
            }
        }
    }

    private fun startSweep(startIdx: Int, endIdx: Int, velocity: Float, nowMs: Long) {
        sweepCurrentString = startIdx.coerceIn(0, MusicTheory.NUM_STRINGS - 1)
        sweepEndString = endIdx.coerceIn(0, MusicTheory.NUM_STRINGS - 1)
        sweepDirection = if (sweepEndString >= sweepCurrentString) 1 else -1
        sweepVelocity = velocity.coerceIn(0.2f, 1.0f)
        sweepNextMs = nowMs
        sweepActive = true
    }

    /**
     * Compact, version-safe serialization for SharedPreferences persistence.
     * Format: "<stepCount>;r,t,b,s|r,t,b,s|..."
     */
    fun serialize(): String {
        val sb = StringBuilder(96)
        sb.append(stepCount).append(';')
        for (i in 0 until MAX_STEPS) {
            if (i > 0) sb.append('|')
            val st = steps[i]
            sb.append(st.rootIdx).append(',')
                .append(st.typeIdx).append(',')
                .append(st.beats).append(',')
                .append(st.strumPattern)
        }
        return sb.toString()
    }

    fun deserialize(raw: String?) {
        if (raw.isNullOrBlank()) return
        val parts = raw.split(';')
        if (parts.size != 2) return
        val parsedCount = parts[0].toIntOrNull()
        if (parsedCount != null) {
            stepCount = if (parsedCount >= 8) 8 else 4
        }
        val stepTokens = parts[1].split('|')
        val limit = minOf(MAX_STEPS, stepTokens.size)
        for (i in 0 until limit) {
            val fields = stepTokens[i].split(',')
            if (fields.size == 4) {
                val r = fields[0].toIntOrNull()
                val t = fields[1].toIntOrNull()
                val b = fields[2].toIntOrNull()
                val s = fields[3].toIntOrNull()
                if (r != null && t != null && b != null && s != null) {
                    steps[i].rootIdx = r.coerceIn(0, MusicTheory.NUM_ROOTS - 1)
                    steps[i].typeIdx = t.coerceIn(0, MusicTheory.NUM_CHORD_TYPES - 1)
                    steps[i].beats = when (b) {
                        1, 2, 4 -> b
                        else -> 4
                    }
                    steps[i].strumPattern = s.coerceIn(0, NUM_STRUM_PATTERNS - 1)
                }
            }
        }
    }
}
