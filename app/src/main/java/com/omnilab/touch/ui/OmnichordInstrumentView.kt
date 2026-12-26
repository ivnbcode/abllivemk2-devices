package com.omnilab.touch.ui

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import com.omnilab.touch.audio.ChordStrumSequencer
import com.omnilab.touch.audio.MusicTheory
import com.omnilab.touch.audio.OmnichordSynthEngine
import com.omnilab.touch.audio.RhythmVintageFx
import com.omnilab.touch.audio.WavRecorder
import com.omnilab.touch.midi.MidiOutputEngine
import com.omnilab.touch.update.AppUpdateChecker
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Hardware-accelerated, zero-allocation Multi-Touch Custom View for OMNI-TOUCH MkII (v2.3).
 *
 * Adapts automatically to Phone Landscape, Tablet Landscape, and Phone/Tablet Portrait.
 * Supports:
 * - 4 selectable Sonic Strings timbres, OM-84 Auto-Bass, Transpose (-6..+6), and Horizontal Pitch Bend
 * - 4 Memory Banks x 8 Quick Chord Pads (32 presets), 48/96 Chord Matrix, BPM Arpeggiator & Directional Auto-Strum
 * - Programmable 4/8-Step Chord & Strum Sequencer with per-step strum patterns and beat durations
 * - Lock-free 16-bit Stereo WAV Recording, 3 Studio Visual Themes, and Bidirectional BLE/USB MIDI (TX + RX)
 * - Built-in On-Demand In-App Update Checker
 */
class OmnichordInstrumentView(
    context: Context,
    private val synth: OmnichordSynthEngine,
    private val midi: MidiOutputEngine,
    private val wavRecorder: WavRecorder,
    private val updateChecker: AppUpdateChecker,
    private val onToggleOrientation: () -> Unit,
    private val onRequestToggleBleMidi: () -> Unit,
    private val onLocalAudioModeChanged: (Boolean) -> Unit,
    private val onRequestCheckUpdate: () -> Unit,
    private val onRequestOpenUpdateUrl: (String) -> Unit
) : View(context) {

    companion object {
        private const val NUM_BANKS = 4
        private const val PADS_PER_BANK = 8
        private const val TOTAL_PADS = NUM_BANKS * PADS_PER_BANK
    }

    private val prefs: SharedPreferences =
        context.getSharedPreferences("omnitouch_prefs", Context.MODE_PRIVATE)

    // Musical & UI State
    private var activeRootIdx: Int = 5 // C (index 5 in Circle of Fifths)
    private var activeTypeIdx: Int = 0 // Major
    private var lastManualRootIdx: Int = 5
    private var lastManualTypeIdx: Int = 0
    private var baseOctave: Int = 3
    private var transposeSemitones: Int = 0 // -6..+6
    private var chordHoldLatch: Boolean = true
    private var showExtendedChords: Boolean = false
    private var showSynthDrawer: Boolean = false
    private var showProgressionPicker: Boolean = false
    private var showSequencerModal: Boolean = false
    private var drawerTab: Int = 0 // 0 = SÍNTESIS, 1 = MIDI, 2 = PRO, 3 = APP
    private var assigningPadMode: Boolean = false
    private var localAudioEnabled: Boolean = true
    private var autoStrumMode: Int = 0 // 0=UP, 1=DOWN, 2=ALT, 3=RANDOM
    private var arpMode: Int = 0 // 0=OFF, 1=1/8, 2=1/16
    private var activeBank: Int = 0 // 0..3 -> B1..B4
    private var themeIndex: Int = 0
    private var theme: OmnichordTheme = OmnichordTheme.DARK_STUDIO
    private val haptics = HapticFeedbackEngine(context)
    private val sequencer = ChordStrumSequencer()

    // Pre-allocated audio & MIDI frequency/note arrays
    private val stringMidiNotes = IntArray(MusicTheory.NUM_STRINGS)
    private val stringFreqs = FloatArray(MusicTheory.NUM_STRINGS)
    private val padVoicingFreqs = FloatArray(5)
    private val padVoicingMidi = IntArray(5)
    private var activePadVoiceCount: Int = 4

    // 4 Banks x 8 Programmable Quick-Access Chord Pads (32 total)
    private val quickPadRoots = intArrayOf(
        // Bank 1 (Pop/Classic): C, G, Am, F, Dm, Em, G7, CM7
        5, 6, 8, 4, 7, 9, 6, 5,
        // Bank 2 (Jazz/Neo-Soul): Dm7, G7, CM7, Am7, Fm7, Bb7, EbM7, A7
        7, 6, 5, 8, 4, 3, 2, 8,
        // Bank 3 (Dream/Ambient): FM7, CM7, Em7, Am7, Dm7, Gsus4, BbM7, Asus4
        4, 5, 9, 8, 7, 6, 3, 8,
        // Bank 4 (Minor/Cinematic): Am, F, C, G, Dm, E7, Fm, Bdim
        8, 4, 5, 6, 7, 9, 4, 10
    )
    private val quickPadTypes = intArrayOf(
        0, 0, 1, 0, 1, 1, 2, 3,
        4, 2, 3, 4, 4, 2, 3, 2,
        3, 3, 4, 4, 4, 7, 3, 7,
        1, 0, 0, 0, 1, 2, 1, 5
    )

    // String visual glow levels (0f..1f)
    private val stringGlow = FloatArray(MusicTheory.NUM_STRINGS)
    private var lastFrameTimeMs: Long = SystemClock.uptimeMillis()

    // Multi-touch pointer tracking (up to 10 simultaneous fingers)
    private val maxPointers = 10
    private val pointerRole = IntArray(maxPointers) // 0=NONE, 1=STRUM, 2=MATRIX, 3=SLIDER
    private val pointerLastString = IntArray(maxPointers) { -1 }
    private val pointerDownX = FloatArray(maxPointers)
    private val pointerLastY = FloatArray(maxPointers)
    private val pointerLastTime = LongArray(maxPointers)
    private val pointerActiveSlider = IntArray(maxPointers) { -1 }
    private var activeMatrixPointers = 0
    private var activeStrumPointers = 0
    private var currentPitchBendNorm = 0f

    // Responsive Layout Metrics
    private var dp = resources.displayMetrics.density
    private var isLandscape = true
    private var isTablet = false

    // Pre-allocated UI Rectangles (Zero allocation in onDraw)
    private val topBarRect = RectF()
    private val oledRect = RectF()
    private val btnHoldRect = RectF()
    private val btnOrganRect = RectF()
    private val btnExtRect = RectF()
    private val btnRhythmRect = RectF()
    private val btnMidiRect = RectF()
    private val btnSynthRect = RectF()
    private val btnOrientRect = RectF()

    private val matrixAreaRect = RectF()
    private val chordBtnRects = Array(MusicTheory.NUM_CHORD_TYPES * MusicTheory.NUM_ROOTS) { RectF() }

    private val quickPadsBarRect = RectF()
    private val btnBankRect = RectF()
    private val btnAssignPadRect = RectF()
    private val quickPadRects = Array(PADS_PER_BANK) { RectF() }

    // Popular Progressions & Banks Picker Overlay Rectangles
    private val progPickerRect = RectF()
    private val progBankRects = Array(NUM_BANKS) { RectF() }
    private val progCloseRect = RectF()
    private val progCardRects = Array(MusicTheory.POPULAR_PROGRESSIONS.size) { RectF() }
    private val progCardPreviews = Array(MusicTheory.POPULAR_PROGRESSIONS.size) { idx ->
        MusicTheory.POPULAR_PROGRESSIONS[idx].chordPreview()
    }

    private val strumHousingRect = RectF()
    private val strumSurfaceRect = RectF()
    private val stringRects = Array(MusicTheory.NUM_STRINGS) { RectF() }
    private val btnAutoStrumRect = RectF()
    private val btnSequencerRect = RectF()
    private val btnStopSustainedRect = RectF()

    // Chord & Strum Sequencer Modal Rectangles
    private val seqModalRect = RectF()
    private val seqPlayBtnRect = RectF()
    private val seqLenBtnRect = RectF()
    private val seqImportBankRect = RectF()
    private val seqBpmMinusRect = RectF()
    private val seqBpmPlusRect = RectF()
    private val seqCloseBtnRect = RectF()
    private val seqStepRects = Array(ChordStrumSequencer.MAX_STEPS) { RectF() }
    private val seqEditorBoxRect = RectF()
    private val seqRootPrevRect = RectF()
    private val seqRootNextRect = RectF()
    private val seqTypeBtnRect = RectF()
    private val seqUseCurrentRect = RectF()
    private val seqStrumBtnRect = RectF()
    private val seqBeatsBtnRect = RectF()
    private val seqGlobalStyleRect = RectF()
    private val seqPreviewStepRect = RectF()

    // Collapsible 4-Tab Drawer Overlay Rectangles
    private val synthDrawerRect = RectF()
    private val drawerTabSynthRect = RectF()
    private val drawerTabMidiRect = RectF()
    private val drawerTabProRect = RectF()
    private val drawerTabAppRect = RectF()
    private val synthCloseBtnRect = RectF()
    private val sliderRects = Array(12) { RectF() }

    // Tab 1 (MIDI DAW) Rectangles
    private val midiStatusBoxRect = RectF()
    private val btnBleMidiToggleRect = RectF()
    private val btnUsbMidiScanRect = RectF()
    private val btnLocalAudioToggleRect = RectF()
    private val btnMidiChordsToggleRect = RectF()
    private val btnMidiStrChRect = RectF()
    private val btnMidiChdChRect = RectF()
    private val btnMidiClockRect = RectF()
    private val btnMidiPanicRect = RectF()

    // Tab 2 (PRO: Voices, Auto-Bass, Rhythm Vintage FX, Strum, Arp, WAV Recorder) Rectangles
    private val proStatusBoxRect = RectF()
    private val btnVoiceModeRect = RectF()
    private val btnAutoBassRect = RectF()
    private val btnRhythmFxRect = RectF()
    private val btnAutoStrumModeRect = RectF()
    private val btnArpModeRect = RectF()
    private val btnWavRecordRect = RectF()

    // Tab 3 (APP: Theme, Haptics, In-App Updater) Rectangles
    private val updateStatusBoxRect = RectF()
    private val btnThemeRect = RectF()
    private val btnHapticsToggleRect = RectF()
    private val btnCheckUpdateRect = RectF()
    private val btnDownloadUpdateRect = RectF()

    private val waveformPath = Path()
    private val tempRect = RectF()

    // Labels
    private val rhythmNames = arrayOf("RITMO: OFF", "ROCK", "BOSSA", "DISCO", "WALTZ", "SLOW")
    private val autoStrumModeNames = arrayOf("↑ SUBIR", "↓ BAJAR", "⇅ ALT", "🎲 RND")
    private val arpModeNames = arrayOf("ARP: OFF", "ARP: 1/8", "ARP: 1/16")

    // Paints
    private val panelPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * dp
    }
    private val oledBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val oledWavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.0f * dp
    }
    private val textBoldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val textMonoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
    }
    private val buttonPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stringPlatePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stringTracePaint = Paint(Paint.ANTI_ALIAS_FLAG)

    // Auto-strum & BPM Arpeggiator state
    private var autoStrumActive = false
    private var autoStrumIndex = 0
    private var autoStrumDirection = 1
    private var autoStrumFlipNext = false
    private var autoStrumNextMs = 0L
    private var arpStepIndex = 0
    private var arpDirection = 1
    private var arpNextMs = 0L
    private var rngState = 0x5EED1234

    init {
        isFocusable = true
        isClickable = true
        isHapticFeedbackEnabled = true
        loadSavedState()
        applyThemeColors()
        recalculateChordAudio(triggerPad = false)
    }

    fun isLocalAudioEnabled(): Boolean = localAudioEnabled

    /**
     * Called on UI thread when an external USB-OTG or BLE MIDI keyboard plays a chord.
     */
    fun applyExternalMidiChord(rootIdx: Int, typeIdx: Int) {
        val safeR = rootIdx.coerceIn(0, MusicTheory.NUM_ROOTS - 1)
        val safeT = typeIdx.coerceIn(0, MusicTheory.NUM_CHORD_TYPES - 1)
        if (safeR == activeRootIdx && safeT == activeTypeIdx && synth.chordGateActive) return
        activeRootIdx = safeR
        activeTypeIdx = safeT
        synth.chordGateActive = true
        recalculateChordAudio(triggerPad = true)
    }

    /**
     * Stops sustained Chord Hold, rhythm box, auto-strum, arpeggiator, sequencer, pitch bend, and MIDI notes immediately.
     */
    fun stopSustainedPlayback() {
        autoStrumActive = false
        arpMode = 0
        sequencer.stop()
        currentPitchBendNorm = 0f
        synth.stopAllSustained()
        midi.setMidiClockState(false, synth.rhythmBpm)
        midi.updateChordNotes(padVoicingMidi, activePadVoiceCount, false)
        midi.sendAllNotesOff()
        invalidate()
    }

    private fun applyThemeColors() {
        theme = OmnichordTheme.byIndex(themeIndex)
        panelPaint.color = theme.panelBg
        borderPaint.color = theme.borderColor
        oledBgPaint.color = theme.oledBg
        oledWavePaint.color = theme.oledTextPrimary
        stringPlatePaint.color = theme.strumPlateBg
    }

    private fun loadProgressionIntoActiveBank(presetIdx: Int) {
        val preset = MusicTheory.POPULAR_PROGRESSIONS[presetIdx.coerceIn(0, MusicTheory.POPULAR_PROGRESSIONS.lastIndex)]
        val baseOffset = activeBank * PADS_PER_BANK
        for (i in 0 until PADS_PER_BANK) {
            quickPadRoots[baseOffset + i] = preset.roots[i % preset.roots.size]
            quickPadTypes[baseOffset + i] = preset.types[i % preset.types.size]
        }
        activeRootIdx = preset.roots[0]
        activeTypeIdx = preset.types[0]
        lastManualRootIdx = activeRootIdx
        lastManualTypeIdx = activeTypeIdx
        saveQuickPads()
        saveSynthPrefs()
        recalculateChordAudio(triggerPad = false)
        haptics.heavyAction(this)
    }

    private fun nextPseudoRandomString(): Int {
        rngState = rngState xor (rngState shl 13)
        rngState = rngState xor (rngState ushr 17)
        rngState = rngState xor (rngState shl 5)
        return (rngState and 0x7FFFFFFF) % MusicTheory.NUM_STRINGS
    }

    private fun loadSavedState() {
        activeRootIdx = prefs.getInt("rootIdx", 5).coerceIn(0, 11)
        activeTypeIdx = prefs.getInt("typeIdx", 0).coerceIn(0, 7)
        lastManualRootIdx = activeRootIdx
        lastManualTypeIdx = activeTypeIdx
        chordHoldLatch = prefs.getBoolean("chordHoldLatch", true)
        synth.chordPadEnabled = prefs.getBoolean("organEnabled", true)
        synth.harpVolume = prefs.getFloat("harpVol", 0.85f)
        synth.sustainSeconds = prefs.getFloat("sustain", 1.4f)
        synth.toneCutoffNorm = prefs.getFloat("tone", 0.65f)
        synth.chorusMix = prefs.getFloat("chorus", 0.55f)
        synth.reverbMix = prefs.getFloat("reverb", 0.35f)
        synth.chordVolume = prefs.getFloat("chordVol", 0.45f)
        synth.rhythmVolume = prefs.getFloat("rhythmVol", 0.48f)
        synth.rhythmFxMode = prefs.getInt("rhythmFxMode", RhythmVintageFx.MODE_OFF).coerceIn(0, 3)
        synth.rhythmGritAmount = prefs.getFloat("rhythmGrit", 0.55f).coerceIn(0f, 1f)
        synth.masterVolume = prefs.getFloat("masterVol", 0.88f).coerceIn(0.1f, 1f)
        synth.rhythmBpm = prefs.getFloat("bpm", 112f)
        synth.voiceMode = prefs.getInt("voiceMode", OmnichordSynthEngine.VOICE_OM84_HARP).coerceIn(0, 3)
        synth.autoBassEnabled = prefs.getBoolean("autoBassEnabled", true)
        baseOctave = prefs.getInt("baseOctave", 3).coerceIn(2, 4)
        transposeSemitones = prefs.getInt("transpose", 0).coerceIn(-6, 6)
        localAudioEnabled = prefs.getBoolean("localAudioEnabled", true)
        midi.sendChordsOnCh2 = prefs.getBoolean("midiSendChordsCh2", true)
        midi.stringChannel = prefs.getInt("midiStringCh", 0).coerceIn(0, 15)
        midi.chordChannel = prefs.getInt("midiChordCh", 1).coerceIn(0, 15)
        midi.midiClockEnabled = prefs.getBoolean("midiClockEnabled", false)
        val defaultHaptic = if (prefs.getBoolean("hapticsEnabled", true)) HapticFeedbackEngine.LEVEL_MEDIUM else HapticFeedbackEngine.LEVEL_OFF
        haptics.level = prefs.getInt("hapticLevel", defaultHaptic).coerceIn(0, 3)
        autoStrumMode = prefs.getInt("autoStrumMode", 0).coerceIn(0, 3)
        activeBank = prefs.getInt("activeBank", 0).coerceIn(0, NUM_BANKS - 1)
        themeIndex = prefs.getInt("themeIndex", 0).coerceIn(0, OmnichordTheme.ALL.lastIndex)

        // Load all 32 pads (Bank 1 migrates legacy keys `padRoot_0..7`)
        for (i in 0 until TOTAL_PADS) {
            val keyR = if (i < PADS_PER_BANK) "padRoot_$i" else "padBankRoot_$i"
            val keyT = if (i < PADS_PER_BANK) "padType_$i" else "padBankType_$i"
            quickPadRoots[i] = prefs.getInt(keyR, quickPadRoots[i]).coerceIn(0, 11)
            quickPadTypes[i] = prefs.getInt(keyT, quickPadTypes[i]).coerceIn(0, 7)
        }
        sequencer.deserialize(prefs.getString("chordStrumSeq", null))
    }

    private fun saveQuickPads() {
        val ed = prefs.edit()
        for (i in 0 until TOTAL_PADS) {
            val keyR = if (i < PADS_PER_BANK) "padRoot_$i" else "padBankRoot_$i"
            val keyT = if (i < PADS_PER_BANK) "padType_$i" else "padBankType_$i"
            ed.putInt(keyR, quickPadRoots[i])
            ed.putInt(keyT, quickPadTypes[i])
        }
        ed.apply()
    }

    private fun saveSequencerState() {
        prefs.edit().putString("chordStrumSeq", sequencer.serialize()).apply()
    }

    private fun saveSynthPrefs() {
        prefs.edit()
            .putInt("rootIdx", activeRootIdx)
            .putInt("typeIdx", activeTypeIdx)
            .putBoolean("chordHoldLatch", chordHoldLatch)
            .putBoolean("organEnabled", synth.chordPadEnabled)
            .putFloat("harpVol", synth.harpVolume)
            .putFloat("sustain", synth.sustainSeconds)
            .putFloat("tone", synth.toneCutoffNorm)
            .putFloat("chorus", synth.chorusMix)
            .putFloat("reverb", synth.reverbMix)
            .putFloat("chordVol", synth.chordVolume)
            .putFloat("rhythmVol", synth.rhythmVolume)
            .putInt("rhythmFxMode", synth.rhythmFxMode)
            .putFloat("rhythmGrit", synth.rhythmGritAmount)
            .putFloat("masterVol", synth.masterVolume)
            .putFloat("bpm", synth.rhythmBpm)
            .putInt("voiceMode", synth.voiceMode)
            .putBoolean("autoBassEnabled", synth.autoBassEnabled)
            .putInt("baseOctave", baseOctave)
            .putInt("transpose", transposeSemitones)
            .putBoolean("localAudioEnabled", localAudioEnabled)
            .putBoolean("midiSendChordsCh2", midi.sendChordsOnCh2)
            .putInt("midiStringCh", midi.stringChannel)
            .putInt("midiChordCh", midi.chordChannel)
            .putBoolean("midiClockEnabled", midi.midiClockEnabled)
            .putInt("hapticLevel", haptics.level)
            .putInt("autoStrumMode", autoStrumMode)
            .putInt("activeBank", activeBank)
            .putInt("themeIndex", themeIndex)
            .putString("chordStrumSeq", sequencer.serialize())
            .apply()
    }

    private fun recalculateChordAudio(triggerPad: Boolean) {
        val rootSemitone = MusicTheory.DISPLAY_ROOTS[activeRootIdx].semitone
        synth.activeRootSemitone = rootSemitone
        synth.activeChordTypeIdx = activeTypeIdx
        synth.transposeSemitones = transposeSemitones

        MusicTheory.fillStrumPlateNotes(
            rootSemitone = rootSemitone,
            chordTypeIdx = activeTypeIdx,
            baseOctave = baseOctave,
            outMidi = stringMidiNotes,
            outFreqs = stringFreqs,
            transposeSemitones = transposeSemitones
        )
        activePadVoiceCount = MusicTheory.fillChordVoicingFreqs(
            rootSemitone = rootSemitone,
            chordTypeIdx = activeTypeIdx,
            outFreqs = padVoicingFreqs,
            outMidi = padVoicingMidi,
            transposeSemitones = transposeSemitones
        )
        val gate = if (chordHoldLatch) triggerPad || synth.chordGateActive else (activeMatrixPointers > 0)
        synth.updateChordPad(padVoicingFreqs, activePadVoiceCount, gate)
        midi.updateChordNotes(padVoicingMidi, activePadVoiceCount, gate)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        dp = resources.displayMetrics.density
        isLandscape = w >= h
        val smallestPx = min(w, h)
        isTablet = (smallestPx / dp) >= 580f

        computeResponsiveLayout(w.toFloat(), h.toFloat())
    }

    private fun computeResponsiveLayout(w: Float, h: Float) {
        val pad = 6f * dp

        if (isLandscape) {
            val strumWidth = if (isTablet) w * 0.34f else w * 0.35f
            val leftWidth = w - strumWidth - pad * 3f

            strumHousingRect.set(w - strumWidth - pad, pad, w - pad, h - pad)
            layoutStrumplateInternal()

            val topBarH = if (isTablet) 72f * dp else 46f * dp
            topBarRect.set(pad, pad, pad + leftWidth, pad + topBarH)
            layoutTopBarInternal()

            val quickBarH = if (isTablet) 70f * dp else 56f * dp
            quickPadsBarRect.set(pad, h - pad - quickBarH, pad + leftWidth, h - pad)
            layoutQuickPadsInternal()

            matrixAreaRect.set(
                pad,
                topBarRect.bottom + pad,
                pad + leftWidth,
                quickPadsBarRect.top - pad
            )
            layoutMatrixInternal()
        } else {
            val topBarH = if (isTablet) 78f * dp else 66f * dp
            topBarRect.set(pad, pad, w - pad, pad + topBarH)
            layoutTopBarPortraitInternal()

            val strumH = h * 0.36f
            strumHousingRect.set(pad, h - pad - strumH, w - pad, h - pad)
            layoutStrumplateInternal()

            val quickBarH = if (isTablet) 66f * dp else 56f * dp
            quickPadsBarRect.set(pad, strumHousingRect.top - pad - quickBarH, w - pad, strumHousingRect.top - pad)
            layoutQuickPadsInternal()

            matrixAreaRect.set(pad, topBarRect.bottom + pad, w - pad, quickPadsBarRect.top - pad)
            layoutMatrixInternal()
        }

        layoutDrawerInternal(w, h)
        layoutProgressionPickerInternal(w, h)
        layoutSequencerModalInternal(w, h)
    }

    private fun layoutSequencerModalInternal(w: Float, h: Float) {
        val modalW = min(w - 14f * dp, if (isTablet) 680f * dp else w * 0.97f)
        val modalH = min(h - 12f * dp, if (isTablet) 460f * dp else h * 0.94f)
        val mx = (w - modalW) * 0.5f
        val my = (h - modalH) * 0.5f
        seqModalRect.set(mx, my, mx + modalW, my + modalH)

        val p = 6f * dp
        val headerTop = seqModalRect.top + p
        val headerBot = seqModalRect.top + (if (isTablet) 42f * dp else 36f * dp)
        val closeW = if (isTablet) 52f * dp else 38f * dp
        seqCloseBtnRect.set(seqModalRect.right - closeW - p, headerTop, seqModalRect.right - p, headerBot)

        // Header controls: [PLAY] [4/8 PASOS] [📥 B1] [- BPM +] [✕]
        val availW = seqCloseBtnRect.left - seqModalRect.left - p * 6f
        val playW = availW * 0.27f
        val lenW = availW * 0.21f
        val importW = availW * 0.22f
        val bpmEachW = (availW - playW - lenW - importW) * 0.5f

        var hx = seqModalRect.left + p
        seqPlayBtnRect.set(hx, headerTop, hx + playW, headerBot); hx += playW + p
        seqLenBtnRect.set(hx, headerTop, hx + lenW, headerBot); hx += lenW + p
        seqImportBankRect.set(hx, headerTop, hx + importW, headerBot); hx += importW + p
        seqBpmMinusRect.set(hx, headerTop, hx + bpmEachW, headerBot); hx += bpmEachW + p
        seqBpmPlusRect.set(hx, headerTop, seqCloseBtnRect.left - p, headerBot)

        val bodyTop = headerBot + p
        val bodyBottom = seqModalRect.bottom - p
        val bodyH = bodyBottom - bodyTop

        // Upper section: 8 Step Cards (1x8 in wide landscape, 2x4 in portrait/narrow)
        val useSingleRow = isLandscape && modalW >= 500f * dp
        val stepsH = (bodyH * (if (useSingleRow) 0.44f else 0.52f)).coerceAtLeast(72f * dp)
        val stepsBottom = bodyTop + stepsH
        val cols = if (useSingleRow) 8 else 4
        val rows = if (useSingleRow) 1 else 2
        val gridLeft = seqModalRect.left + p
        val gridW = seqModalRect.width() - p * 2f
        val cellW = (gridW - p * (cols - 1)) / cols
        val cellH = (stepsH - p * (rows - 1)) / rows

        for (i in 0 until ChordStrumSequencer.MAX_STEPS) {
            val col = i % cols
            val row = i / cols
            val cx = gridLeft + col * (cellW + p)
            val cy = bodyTop + row * (cellH + p)
            seqStepRects[i].set(cx, cy, cx + cellW, cy + cellH)
        }

        // Lower section: Selected Step Editor Box (Title + 2 rows of 4 controls)
        seqEditorBoxRect.set(seqModalRect.left + p, stepsBottom + p, seqModalRect.right - p, bodyBottom)
        val edPad = 6f * dp
        val titleH = if (isTablet) 22f * dp else 18f * dp
        val edTop = seqEditorBoxRect.top + titleH + 4f * dp
        val edBot = seqEditorBoxRect.bottom - edPad
        val rowGap = 6f * dp
        val edRowH = ((edBot - edTop - rowGap) * 0.5f).coerceAtLeast(28f * dp)
        val edLeft = seqEditorBoxRect.left + edPad
        val edInnerW = seqEditorBoxRect.width() - edPad * 2f

        // Row 1: [◀ RAÍZ] [RAÍZ ▶] [TIPO] [📌 USAR]
        val r1BtnW = (edInnerW - edPad * 3f) / 4f
        var rx = edLeft
        seqRootPrevRect.set(rx, edTop, rx + r1BtnW, edTop + edRowH); rx += r1BtnW + edPad
        seqRootNextRect.set(rx, edTop, rx + r1BtnW, edTop + edRowH); rx += r1BtnW + edPad
        seqTypeBtnRect.set(rx, edTop, rx + r1BtnW, edTop + edRowH); rx += r1BtnW + edPad
        seqUseCurrentRect.set(rx, edTop, seqEditorBoxRect.right - edPad, edTop + edRowH)

        // Row 2: [⚡ RASGUEO] [⏱ DURACIÓN] [✨ ESTILO] [▶ PROBAR]
        val r2Top = edTop + edRowH + rowGap
        var sx = edLeft
        seqStrumBtnRect.set(sx, r2Top, sx + r1BtnW, edBot); sx += r1BtnW + edPad
        seqBeatsBtnRect.set(sx, r2Top, sx + r1BtnW, edBot); sx += r1BtnW + edPad
        seqGlobalStyleRect.set(sx, r2Top, sx + r1BtnW, edBot); sx += r1BtnW + edPad
        seqPreviewStepRect.set(sx, r2Top, seqEditorBoxRect.right - edPad, edBot)
    }

    private fun layoutProgressionPickerInternal(w: Float, h: Float) {
        val pickerW = min(w - 16f * dp, if (isTablet) 640f * dp else w * 0.96f)
        val pickerH = min(h - 14f * dp, if (isTablet) 440f * dp else h * 0.92f)
        val px = (w - pickerW) * 0.5f
        val py = (h - pickerH) * 0.5f
        progPickerRect.set(px, py, px + pickerW, py + pickerH)

        val p = 6f * dp
        val headerTop = progPickerRect.top + p
        val headerBot = progPickerRect.top + 38f * dp
        val closeW = if (isTablet) 56f * dp else 42f * dp
        progCloseRect.set(progPickerRect.right - closeW - p, headerTop, progPickerRect.right - p, headerBot)

        val banksTotalW = progCloseRect.left - progPickerRect.left - p * 5f
        val bankW = banksTotalW / NUM_BANKS
        var bx = progPickerRect.left + p
        for (i in 0 until NUM_BANKS) {
            progBankRects[i].set(bx, headerTop, bx + bankW, headerBot)
            bx += bankW + p
        }

        val gridTop = headerBot + 22f * dp
        val gridBottom = progPickerRect.bottom - p
        val cols = if (isLandscape) 3 else 2
        val rows = (MusicTheory.POPULAR_PROGRESSIONS.size + cols - 1) / cols
        val gridLeft = progPickerRect.left + p
        val gridW = progPickerRect.width() - p * 2f
        val gridH = gridBottom - gridTop
        val cellW = (gridW - p * (cols - 1)) / cols
        val cellH = (gridH - p * (rows - 1)) / rows

        for (i in MusicTheory.POPULAR_PROGRESSIONS.indices) {
            val col = i % cols
            val row = i / cols
            val cx = gridLeft + col * (cellW + p)
            val cy = gridTop + row * (cellH + p)
            progCardRects[i].set(cx, cy, cx + cellW, cy + cellH)
        }
    }

    private fun layoutDrawerInternal(w: Float, h: Float) {
        val drawerW = min(w - 16f * dp, if (isTablet) 600f * dp else w * 0.96f)
        val drawerH = min(h - 14f * dp, if (isTablet) 420f * dp else h * 0.92f)
        val dx = (w - drawerW) * 0.5f
        val dy = (h - drawerH) * 0.5f
        synthDrawerRect.set(dx, dy, dx + drawerW, dy + drawerH)

        val p = 6f * dp
        val headerTop = synthDrawerRect.top + p
        val headerBot = synthDrawerRect.top + 38f * dp
        val closeW = if (isTablet) 56f * dp else 42f * dp
        synthCloseBtnRect.set(
            synthDrawerRect.right - closeW - p,
            headerTop,
            synthDrawerRect.right - p,
            headerBot
        )

        // 4 clean top tabs: SÍNTESIS | MIDI | PRO | APP
        val tabsW = synthCloseBtnRect.left - synthDrawerRect.left - p * 5f
        val tabW = tabsW / 4f
        var tx = synthDrawerRect.left + p
        drawerTabSynthRect.set(tx, headerTop, tx + tabW, headerBot); tx += tabW + p
        drawerTabMidiRect.set(tx, headerTop, tx + tabW, headerBot); tx += tabW + p
        drawerTabProRect.set(tx, headerTop, tx + tabW, headerBot); tx += tabW + p
        drawerTabAppRect.set(tx, headerTop, synthCloseBtnRect.left - p, headerBot)

        val gridTop = headerBot + 6f * dp
        val gridBottom = synthDrawerRect.bottom - 8f * dp
        val leftX = synthDrawerRect.left + 8f * dp
        val rightEdge = synthDrawerRect.right - 8f * dp
        val colGap = 8f * dp
        val colW = (rightEdge - leftX - colGap) / 2f
        val rightX = leftX + colW + colGap

        // Tab 0: 12 Synth Sliders in 2x6 grid
        val sliderRowH = (gridBottom - gridTop) / 6f
        for (i in 0 until 12) {
            val col = i % 2
            val row = i / 2
            val sx = if (col == 0) leftX else rightX
            val sy = gridTop + row * sliderRowH + 2f * dp
            sliderRects[i].set(sx, sy, sx + colW, sy + sliderRowH - 4f * dp)
        }

        // Tab 1 (MIDI DAW): Status Box + 4 rows of 2 buttons (8 controls)
        val contentH = gridBottom - gridTop
        val midiStatusH = (contentH * 0.25f).coerceIn(44f * dp, 74f * dp)
        midiStatusBoxRect.set(leftX, gridTop, rightEdge, gridTop + midiStatusH)
        val midiGridTop = midiStatusBoxRect.bottom + 6f * dp
        val midiRowGap = 6f * dp
        val midiRowH = (gridBottom - midiGridTop - midiRowGap * 3f) / 4f

        btnBleMidiToggleRect.set(leftX, midiGridTop, leftX + colW, midiGridTop + midiRowH)
        btnUsbMidiScanRect.set(rightX, midiGridTop, rightX + colW, midiGridTop + midiRowH)

        val mRow2 = midiGridTop + (midiRowH + midiRowGap)
        btnLocalAudioToggleRect.set(leftX, mRow2, leftX + colW, mRow2 + midiRowH)
        btnMidiChordsToggleRect.set(rightX, mRow2, rightX + colW, mRow2 + midiRowH)

        val mRow3 = midiGridTop + (midiRowH + midiRowGap) * 2f
        btnMidiStrChRect.set(leftX, mRow3, leftX + colW, mRow3 + midiRowH)
        btnMidiChdChRect.set(rightX, mRow3, rightX + colW, mRow3 + midiRowH)

        val mRow4 = midiGridTop + (midiRowH + midiRowGap) * 3f
        btnMidiClockRect.set(leftX, mRow4, leftX + colW, gridBottom)
        btnMidiPanicRect.set(rightX, mRow4, rightEdge, gridBottom)

        // Tab 2 (PRO) & Tab 3 (APP): Status Box + 3 rows
        val boxH = (contentH * 0.28f).coerceIn(48f * dp, 84f * dp)
        proStatusBoxRect.set(leftX, gridTop, rightEdge, gridTop + boxH)
        updateStatusBoxRect.set(proStatusBoxRect)

        val grid3Top = proStatusBoxRect.bottom + 8f * dp
        val row3H = (gridBottom - grid3Top - 16f * dp) / 3f

        btnVoiceModeRect.set(leftX, grid3Top, leftX + colW, grid3Top + row3H)
        btnAutoBassRect.set(rightX, grid3Top, rightX + colW, grid3Top + row3H)

        val pRow2 = grid3Top + row3H + 8f * dp
        btnRhythmFxRect.set(leftX, pRow2, leftX + colW, pRow2 + row3H)
        btnArpModeRect.set(rightX, pRow2, rightX + colW, pRow2 + row3H)

        val pRow3 = pRow2 + row3H + 8f * dp
        val strumW = ((rightEdge - leftX - colGap) * 0.40f)
        btnAutoStrumModeRect.set(leftX, pRow3, leftX + strumW, gridBottom)
        btnWavRecordRect.set(btnAutoStrumModeRect.right + colGap, pRow3, rightEdge, gridBottom)

        // Tab 3 (APP) buttons
        btnThemeRect.set(leftX, grid3Top, leftX + colW, grid3Top + row3H)
        btnHapticsToggleRect.set(rightX, grid3Top, rightX + colW, grid3Top + row3H)
        btnCheckUpdateRect.set(leftX, pRow2, rightEdge, pRow2 + row3H)
        btnDownloadUpdateRect.set(leftX, pRow3, rightEdge, gridBottom)
    }

    private fun layoutTopBarInternal() {
        val p = 4f * dp
        val oledW = topBarRect.width() * 0.31f
        oledRect.set(topBarRect.left + p, topBarRect.top + p, topBarRect.left + oledW, topBarRect.bottom - p)

        val orientW = if (isTablet) 42f * dp else 32f * dp
        val top = topBarRect.top + p
        val bot = topBarRect.bottom - p
        btnOrientRect.set(topBarRect.right - p - orientW, top, topBarRect.right - p, bot)

        val btnsLeft = oledRect.right + p * 1.2f
        val btnsRight = btnOrientRect.left - p
        val btnsW = btnsRight - btnsLeft
        val btnW = (btnsW - p * 5f) / 6f

        btnHoldRect.set(btnsLeft, top, btnsLeft + btnW, bot)
        btnOrganRect.set(btnHoldRect.right + p, top, btnHoldRect.right + p + btnW, bot)
        btnExtRect.set(btnOrganRect.right + p, top, btnOrganRect.right + p + btnW, bot)
        btnRhythmRect.set(btnExtRect.right + p, top, btnExtRect.right + p + btnW, bot)
        btnMidiRect.set(btnRhythmRect.right + p, top, btnRhythmRect.right + p + btnW, bot)
        btnSynthRect.set(btnMidiRect.right + p, top, btnsRight, bot)
    }

    private fun layoutTopBarPortraitInternal() {
        val p = 4f * dp
        val midY = topBarRect.centerY()
        val orientW = 36f * dp
        oledRect.set(topBarRect.left + p, topBarRect.top + p, topBarRect.right - p * 2f - orientW, midY - p * 0.5f)
        btnOrientRect.set(oledRect.right + p, topBarRect.top + p, topBarRect.right - p, midY - p * 0.5f)

        val rowTop = midY + p * 0.5f
        val rowBot = topBarRect.bottom - p
        val btnsW = topBarRect.width() - p * 2f
        val btnW = (btnsW - p * 5f) / 6f
        var x = topBarRect.left + p

        btnHoldRect.set(x, rowTop, x + btnW, rowBot); x += btnW + p
        btnOrganRect.set(x, rowTop, x + btnW, rowBot); x += btnW + p
        btnExtRect.set(x, rowTop, x + btnW, rowBot); x += btnW + p
        btnRhythmRect.set(x, rowTop, x + btnW, rowBot); x += btnW + p
        btnMidiRect.set(x, rowTop, x + btnW, rowBot); x += btnW + p
        btnSynthRect.set(x, rowTop, topBarRect.right - p, rowBot)
    }

    private fun layoutMatrixInternal() {
        val p = 4f * dp
        val visibleRows = if (showExtendedChords) 8 else 4
        val labelColW = if (isTablet) 46f * dp else 32f * dp
        val gridLeft = matrixAreaRect.left + labelColW + p
        val gridW = matrixAreaRect.right - gridLeft - p
        val gridH = matrixAreaRect.height() - p * 2f

        val cellW = gridW / MusicTheory.NUM_ROOTS
        val cellH = gridH / visibleRows
        val gap = if (isTablet) 2.5f * dp else 1.8f * dp

        for (r in 0 until MusicTheory.NUM_CHORD_TYPES) {
            for (c in 0 until MusicTheory.NUM_ROOTS) {
                val idx = r * MusicTheory.NUM_ROOTS + c
                if (r < visibleRows) {
                    val left = gridLeft + c * cellW + gap
                    val top = matrixAreaRect.top + p + r * cellH + gap
                    chordBtnRects[idx].set(left, top, left + cellW - gap * 2f, top + cellH - gap * 2f)
                } else {
                    chordBtnRects[idx].setEmpty()
                }
            }
        }
    }

    private fun layoutQuickPadsInternal() {
        val p = 4f * dp
        val ctrlW = if (isTablet) 72f * dp else 54f * dp
        val halfH = (quickPadsBarRect.height() - p * 3f) * 0.5f

        // Stack ♫ B1 (Progressions & Banks) and +MEM vertically so the 8 chord pads get maximum width
        btnBankRect.set(
            quickPadsBarRect.left + p,
            quickPadsBarRect.top + p,
            quickPadsBarRect.left + p + ctrlW,
            quickPadsBarRect.top + p + halfH
        )
        btnAssignPadRect.set(
            quickPadsBarRect.left + p,
            btnBankRect.bottom + p,
            quickPadsBarRect.left + p + ctrlW,
            quickPadsBarRect.bottom - p
        )

        val padsLeft = btnBankRect.right + p
        val padsW = quickPadsBarRect.right - padsLeft - p
        val singleW = (padsW - p * 7f) / 8f

        for (i in 0 until PADS_PER_BANK) {
            val l = padsLeft + i * (singleW + p)
            quickPadRects[i].set(l, quickPadsBarRect.top + p, l + singleW, quickPadsBarRect.bottom - p)
        }
    }

    private fun layoutStrumplateInternal() {
        val p = 6f * dp
        val headerH = if (isTablet) 26f * dp else 20f * dp
        val footerH = if (isTablet) 38f * dp else 32f * dp

        val footerTop = strumHousingRect.bottom - footerH
        val footerBot = strumHousingRect.bottom - p
        val footerInnerW = strumHousingRect.width() - p * 2f
        val gap = 4f * dp
        val availFooterW = (footerInnerW - gap * 2f).coerceAtLeast(60f * dp)
        val stopW = (availFooterW * 0.27f).coerceIn(48f * dp, 86f * dp)
        val seqW = (availFooterW * 0.33f).coerceIn(54f * dp, 110f * dp)
        val strumBtnW = (availFooterW - stopW - seqW).coerceAtLeast(50f * dp)

        val leftX = strumHousingRect.left + p
        btnAutoStrumRect.set(
            leftX,
            footerTop,
            leftX + strumBtnW,
            footerBot
        )
        btnSequencerRect.set(
            btnAutoStrumRect.right + gap,
            footerTop,
            btnAutoStrumRect.right + gap + seqW,
            footerBot
        )
        btnStopSustainedRect.set(
            btnSequencerRect.right + gap,
            footerTop,
            strumHousingRect.right - p,
            footerBot
        )

        strumSurfaceRect.set(
            strumHousingRect.left + p,
            strumHousingRect.top + headerH,
            strumHousingRect.right - p,
            btnAutoStrumRect.top - p
        )

        val sH = strumSurfaceRect.height() / MusicTheory.NUM_STRINGS
        for (i in 0 until MusicTheory.NUM_STRINGS) {
            val visualRow = (MusicTheory.NUM_STRINGS - 1) - i
            val top = strumSurfaceRect.top + visualRow * sH
            stringRects[i].set(strumSurfaceRect.left, top, strumSurfaceRect.right, top + sH)
        }
    }

    private fun triggerSonicString(stringIdx: Int, velocity: Float, withHaptics: Boolean = true) {
        if (stringIdx !in 0 until MusicTheory.NUM_STRINGS) return
        if (localAudioEnabled) {
            synth.pluckString(stringIdx, stringFreqs[stringIdx], velocity)
        }
        midi.sendStringPluck(stringIdx, stringMidiNotes[stringIdx], velocity, synth.sustainSeconds)
        stringGlow[stringIdx] = 1.0f
        if (withHaptics) {
            haptics.pluckString(this, stringIdx, velocity)
        }
        postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val now = SystemClock.uptimeMillis()
        val dt = ((now - lastFrameTimeMs).coerceIn(1L, 100L)) / 1000f
        lastFrameTimeMs = now

        var needsNextFrame = false

        // Auto-Strum one-shot sweep
        if (autoStrumActive) {
            if (now >= autoStrumNextMs) {
                val targetIdx = if (autoStrumMode == 3) nextPseudoRandomString() else autoStrumIndex
                triggerSonicString(targetIdx, 0.84f, withHaptics = false)
                autoStrumIndex += autoStrumDirection
                autoStrumNextMs = now + 26L
                if (autoStrumIndex !in 0 until MusicTheory.NUM_STRINGS) {
                    autoStrumActive = false
                }
            }
            needsNextFrame = true
        }

        // BPM-Synchronized Arpeggiator (1/8 or 1/16 notes)
        if (arpMode > 0) {
            val div = if (arpMode == 1) 2f else 4f
            val stepMs = (60_000f / (synth.rhythmBpm.coerceIn(70f, 160f) * div)).toLong().coerceAtLeast(50L)
            if (now >= arpNextMs) {
                val strIdx = when (autoStrumMode) {
                    1 -> (MusicTheory.NUM_STRINGS - 1) - (arpStepIndex % MusicTheory.NUM_STRINGS)
                    2 -> {
                        val cur = arpStepIndex.coerceIn(0, MusicTheory.NUM_STRINGS - 1)
                        arpStepIndex += arpDirection
                        if (arpStepIndex >= MusicTheory.NUM_STRINGS - 1) {
                            arpStepIndex = MusicTheory.NUM_STRINGS - 1
                            arpDirection = -1
                        } else if (arpStepIndex <= 0) {
                            arpStepIndex = 0
                            arpDirection = 1
                        }
                        cur
                    }
                    3 -> nextPseudoRandomString()
                    else -> arpStepIndex % MusicTheory.NUM_STRINGS
                }
                if (autoStrumMode != 2) {
                    arpStepIndex = (arpStepIndex + 1) % MusicTheory.NUM_STRINGS
                }
                triggerSonicString(strIdx, 0.78f, withHaptics = false)
                arpNextMs = now + stepMs
            }
            needsNextFrame = true
        }

        // Programmable Chord & Strum Sequencer (loop + single-step preview sweeps)
        val seqActive = sequencer.tick(
            nowMs = now,
            bpm = synth.rhythmBpm,
            onChordChanged = { _, rIdx, tIdx, gateOn ->
                applySequencerChord(rIdx, tIdx, gateOn)
            },
            onPluckString = { strIdx, vel ->
                triggerSonicString(strIdx, vel, withHaptics = false)
            }
        )
        if (seqActive) {
            needsNextFrame = true
        }

        // Background Chassis
        canvas.drawColor(theme.chassisBg)

        // 1. Top Control Bar & OLED
        drawTopBar(canvas, now)

        // 2. Omnichord Chord Matrix
        drawChordMatrix(canvas)

        // 3. 4-Bank x 8 Quick-Access Chord Pads
        drawQuickPadsBar(canvas)

        // 4. Sonic Strings Strumplate
        if (drawStrumplate(canvas, dt)) {
            needsNextFrame = true
        }

        // 5. Overlays: Sequencer Modal, Popular Progressions Picker, or 4-Tab Drawer
        if (showSequencerModal) {
            drawSequencerModal(canvas)
        } else if (showProgressionPicker) {
            drawProgressionPicker(canvas)
        } else if (showSynthDrawer) {
            drawDrawer(canvas)
        }

        val midiLedActive = (now - midi.lastActivityTimestampMs) < 180L
        if (needsNextFrame || midiLedActive || wavRecorder.isRecording ||
            (localAudioEnabled && ((synth.chordPadEnabled && synth.chordGateActive) || synth.rhythmPatternIndex > 0))
        ) {
            postInvalidateOnAnimation()
        }
    }

    private fun drawTopBar(canvas: Canvas, nowMs: Long) {
        panelPaint.color = theme.panelBg
        borderPaint.color = theme.borderColor
        canvas.drawRoundRect(topBarRect, 8f * dp, 8f * dp, panelPaint)
        canvas.drawRoundRect(topBarRect, 8f * dp, 8f * dp, borderPaint)

        // Retro OLED Screen
        oledBgPaint.color = theme.oledBg
        canvas.drawRoundRect(oledRect, 6f * dp, 6f * dp, oledBgPaint)

        val chordSym = MusicTheory.getChordSymbol(activeRootIdx, activeTypeIdx)
        val chordNotes = MusicTheory.getChordNotesSummary(activeRootIdx, activeTypeIdx)
        val transSuffix = when {
            transposeSemitones > 0 -> " +$transposeSemitones"
            transposeSemitones < 0 -> " $transposeSemitones"
            else -> ""
        }

        textBoldPaint.color = theme.oledTextPrimary
        textBoldPaint.textAlign = Paint.Align.LEFT
        textBoldPaint.textSize = (oledRect.height() * 0.55f).coerceIn(13f * dp, 24f * dp)
        canvas.drawText(
            chordSym,
            oledRect.left + 8f * dp,
            oledRect.centerY() + textBoldPaint.textSize * 0.35f,
            textBoldPaint
        )

        val symW = textBoldPaint.measureText(chordSym)
        textMonoPaint.color = theme.oledTextSecondary
        textMonoPaint.textAlign = Paint.Align.LEFT
        textMonoPaint.textSize = (oledRect.height() * 0.26f).coerceIn(8f * dp, 12f * dp)
        canvas.drawText(
            "$chordNotes$transSuffix",
            oledRect.left + 12f * dp + symW,
            oledRect.centerY() + textMonoPaint.textSize * 0.35f,
            textMonoPaint
        )

        // Right side of OLED: REC timer if recording, SOLO MIDI badge if muted, else live waveform
        if (wavRecorder.isRecording) {
            val sec = wavRecorder.getElapsedSeconds()
            val recText = String.format(Locale.US, "● %02d:%02d", sec / 60, sec % 60)
            textBoldPaint.color = 0xFFFF4D6D.toInt()
            textBoldPaint.textAlign = Paint.Align.RIGHT
            textBoldPaint.textSize = (oledRect.height() * 0.32f).coerceIn(9f * dp, 13f * dp)
            canvas.drawText(
                recText,
                oledRect.right - 7f * dp,
                oledRect.centerY() + textBoldPaint.textSize * 0.35f,
                textBoldPaint
            )
        } else if (localAudioEnabled) {
            val waveLeft = oledRect.right - oledRect.width() * 0.30f
            val waveRight = oledRect.right - 6f * dp
            val waveMidY = oledRect.centerY()
            val waveAmp = oledRect.height() * 0.35f
            waveformPath.reset()
            val wBuf = synth.waveformBuffer
            val wStart = synth.waveformWriteIdx
            val steps = 28
            val stepX = (waveRight - waveLeft) / (steps - 1)
            for (i in 0 until steps) {
                val sample = wBuf[(wStart + i * 4) and 127]
                val x = waveLeft + i * stepX
                val y = waveMidY - sample * waveAmp
                if (i == 0) waveformPath.moveTo(x, y) else waveformPath.lineTo(x, y)
            }
            oledWavePaint.color = theme.oledTextPrimary
            canvas.drawPath(waveformPath, oledWavePaint)
        } else {
            textMonoPaint.color = 0xFF3B9EFF.toInt()
            textMonoPaint.textAlign = Paint.Align.RIGHT
            textMonoPaint.textSize = (oledRect.height() * 0.28f).coerceIn(8.5f * dp, 12f * dp)
            canvas.drawText(
                "SOLO MIDI",
                oledRect.right - 7f * dp,
                oledRect.centerY() + textMonoPaint.textSize * 0.35f,
                textMonoPaint
            )
        }

        // Control Buttons
        drawToggleBtn(
            canvas,
            btnHoldRect,
            if (chordHoldLatch) "HOLD" else "PULSO",
            chordHoldLatch,
            0xFFE86A38.toInt()
        )
        drawToggleBtn(
            canvas,
            btnOrganRect,
            if (synth.chordPadEnabled) "ÓRG: ON" else "ÓRG: OFF",
            synth.chordPadEnabled,
            0xFF38B5A0.toInt()
        )
        drawToggleBtn(
            canvas,
            btnExtRect,
            if (showExtendedChords) "96 AC" else "+ACORDES",
            showExtendedChords,
            0xFF5A95E8.toInt()
        )
        drawToggleBtn(
            canvas,
            btnRhythmRect,
            rhythmNames[synth.rhythmPatternIndex],
            synth.rhythmPatternIndex > 0,
            0xFFD9A738.toInt()
        )

        // MIDI Live Status Button + TX/RX Activity LED Dot
        val bleConn = midi.bleConnectedCount > 0
        val usbConn = midi.usbConnectedCount > 0 || midi.usbInputCount > 0
        val midiLabel = when {
            bleConn && usbConn -> "BT+USB"
            bleConn -> "BLE OK"
            usbConn -> "USB OK"
            midi.bleEnabled -> "BLE..."
            else -> "MIDI"
        }
        val midiAccent = when {
            bleConn || usbConn -> 0xFF3B9EFF.toInt()
            midi.bleEnabled -> 0xFF48F5C8.toInt()
            else -> 0xFF3B9EFF.toInt()
        }
        drawToggleBtn(
            canvas,
            btnMidiRect,
            midiLabel,
            midi.isAnyMidiActive || (showSynthDrawer && drawerTab == 1),
            midiAccent
        )
        if ((nowMs - midi.lastActivityTimestampMs) < 160L) {
            buttonPaint.color = 0xFF52FF9A.toInt()
            canvas.drawCircle(btnMidiRect.right - 5f * dp, btnMidiRect.top + 5f * dp, 3.2f * dp, buttonPaint)
        }

        val hasUpdate = updateChecker.status == AppUpdateChecker.UpdateStatus.UPDATE_AVAILABLE
        val synthLabel = when {
            wavRecorder.isRecording -> "● REC"
            hasUpdate -> "MENÚ •"
            else -> "MENÚ"
        }
        val synthColor = when {
            wavRecorder.isRecording -> 0xFFFF4D6D.toInt()
            hasUpdate -> 0xFF52C466.toInt()
            else -> 0xFF9E6BE8.toInt()
        }
        drawToggleBtn(
            canvas,
            btnSynthRect,
            synthLabel,
            (showSynthDrawer && drawerTab != 1) || hasUpdate || wavRecorder.isRecording,
            synthColor
        )

        drawToggleBtn(
            canvas,
            btnOrientRect,
            "↻",
            false,
            0xFF607D8B.toInt()
        )
    }

    private fun drawToggleBtn(
        canvas: Canvas,
        rect: RectF,
        label: String,
        active: Boolean,
        accentColor: Int
    ) {
        buttonPaint.color = if (active) accentColor else theme.btnInactiveBg
        canvas.drawRoundRect(rect, 5f * dp, 5f * dp, buttonPaint)

        borderPaint.color = if (active) Color.WHITE else theme.btnInactiveBorder
        canvas.drawRoundRect(rect, 5f * dp, 5f * dp, borderPaint)
        borderPaint.color = theme.borderColor

        textBoldPaint.color = if (active) theme.btnActiveText else theme.btnInactiveText
        textBoldPaint.textAlign = Paint.Align.CENTER
        var textSize = (rect.height() * 0.30f).coerceIn(8f * dp, 12.5f * dp)
        textBoldPaint.textSize = textSize
        val maxLabelW = (rect.width() - 8f * dp).coerceAtLeast(16f * dp)
        val measuredW = textBoldPaint.measureText(label)
        if (measuredW > maxLabelW && measuredW > 0f) {
            textSize = (textSize * (maxLabelW / measuredW)).coerceAtLeast(6.8f * dp)
            textBoldPaint.textSize = textSize
        }
        canvas.drawText(
            label,
            rect.centerX(),
            rect.centerY() + textBoldPaint.textSize * 0.35f,
            textBoldPaint
        )
    }

    private fun drawChordMatrix(canvas: Canvas) {
        panelPaint.color = theme.matrixBg
        borderPaint.color = theme.borderColor
        canvas.drawRoundRect(matrixAreaRect, 8f * dp, 8f * dp, panelPaint)
        canvas.drawRoundRect(matrixAreaRect, 8f * dp, 8f * dp, borderPaint)

        val visibleRows = if (showExtendedChords) 8 else 4
        val labelColW = if (isTablet) 46f * dp else 32f * dp
        val rowH = (matrixAreaRect.height() - 8f * dp) / visibleRows

        for (r in 0 until visibleRows) {
            val typeDef = MusicTheory.CHORD_TYPES[r]
            val cy = matrixAreaRect.top + 4f * dp + (r + 0.5f) * rowH
            textBoldPaint.color = typeDef.badgeColor
            textBoldPaint.textAlign = Paint.Align.CENTER
            textBoldPaint.textSize = (rowH * 0.28f).coerceIn(8f * dp, 12f * dp)
            canvas.drawText(
                typeDef.rowLabel,
                matrixAreaRect.left + labelColW * 0.52f,
                cy + textBoldPaint.textSize * 0.35f,
                textBoldPaint
            )
        }

        for (r in 0 until visibleRows) {
            val typeDef = MusicTheory.CHORD_TYPES[r]
            val rowBg = theme.matrixRowBgs[r % theme.matrixRowBgs.size]
            for (c in 0 until MusicTheory.NUM_ROOTS) {
                val idx = r * MusicTheory.NUM_ROOTS + c
                val rect = chordBtnRects[idx]
                val isSelected = (c == activeRootIdx && r == activeTypeIdx)

                buttonPaint.color = if (isSelected) typeDef.badgeColor else rowBg

                val corner = 5f * dp
                canvas.drawRoundRect(rect, corner, corner, buttonPaint)

                borderPaint.color = if (isSelected) Color.WHITE else (typeDef.badgeColor and 0x88FFFFFF.toInt())
                canvas.drawRoundRect(rect, corner, corner, borderPaint)

                textBoldPaint.color = if (isSelected) theme.btnActiveText else theme.matrixCellText
                textBoldPaint.textAlign = Paint.Align.CENTER
                textBoldPaint.textSize = (min(rect.width(), rect.height()) * 0.37f).coerceIn(9f * dp, 15f * dp)

                val label = MusicTheory.getChordSymbol(c, r)
                canvas.drawText(
                    label,
                    rect.centerX(),
                    rect.centerY() + textBoldPaint.textSize * 0.35f,
                    textBoldPaint
                )
            }
        }
        borderPaint.color = theme.borderColor
    }

    private fun drawQuickPadsBar(canvas: Canvas) {
        panelPaint.color = theme.panelBg
        borderPaint.color = theme.borderColor
        canvas.drawRoundRect(quickPadsBarRect, 8f * dp, 8f * dp, panelPaint)
        canvas.drawRoundRect(quickPadsBarRect, 8f * dp, 8f * dp, borderPaint)

        drawToggleBtn(
            canvas,
            btnBankRect,
            "♫ B${activeBank + 1}",
            showProgressionPicker || activeBank > 0,
            0xFF5A95E8.toInt()
        )
        drawToggleBtn(
            canvas,
            btnAssignPadRect,
            if (assigningPadMode) "TOCA" else "+MEM",
            assigningPadMode,
            0xFFE0567E.toInt()
        )

        val baseOffset = activeBank * PADS_PER_BANK
        for (i in 0 until PADS_PER_BANK) {
            val rect = quickPadRects[i]
            val padIdx = baseOffset + i
            val rIdx = quickPadRoots[padIdx]
            val tIdx = quickPadTypes[padIdx]
            val typeDef = MusicTheory.CHORD_TYPES[tIdx.coerceIn(0, MusicTheory.NUM_CHORD_TYPES - 1)]
            val isCurrent = (rIdx == activeRootIdx && tIdx == activeTypeIdx)

            buttonPaint.color = when {
                assigningPadMode -> 0xFF4A2030.toInt()
                isCurrent -> typeDef.badgeColor
                else -> theme.btnInactiveBg
            }
            canvas.drawRoundRect(rect, 6f * dp, 6f * dp, buttonPaint)

            // Colored top accent bar on inactive memory pads so chord families are instantly recognizable
            if (!isCurrent && !assigningPadMode) {
                tempRect.set(rect.left + 4f * dp, rect.top + 2.5f * dp, rect.right - 4f * dp, rect.top + 5.5f * dp)
                buttonPaint.color = typeDef.badgeColor
                canvas.drawRoundRect(tempRect, 2f * dp, 2f * dp, buttonPaint)
            }

            borderPaint.color = if (isCurrent) Color.WHITE else (typeDef.badgeColor and 0xAAFFFFFF.toInt())
            canvas.drawRoundRect(rect, 6f * dp, 6f * dp, borderPaint)

            // Subtle pad index (1..8) in top-left corner
            textMonoPaint.color = if (isCurrent) theme.btnActiveText else (theme.btnInactiveText and 0x88FFFFFF.toInt())
            textMonoPaint.textAlign = Paint.Align.LEFT
            textMonoPaint.textSize = (rect.height() * 0.20f).coerceIn(7f * dp, 10f * dp)
            canvas.drawText(
                "${i + 1}",
                rect.left + 4.5f * dp,
                rect.top + textMonoPaint.textSize + 5f * dp,
                textMonoPaint
            )

            // Large, auto-fitted chord symbol
            val chordLabel = MusicTheory.getChordSymbol(rIdx, tIdx)
            textBoldPaint.color = if (isCurrent) theme.btnActiveText else theme.btnInactiveText
            textBoldPaint.textAlign = Paint.Align.CENTER
            var ts = (rect.height() * 0.42f).coerceIn(11f * dp, 18f * dp)
            textBoldPaint.textSize = ts
            val maxW = (rect.width() - 6f * dp).coerceAtLeast(16f * dp)
            val mw = textBoldPaint.measureText(chordLabel)
            if (mw > maxW && mw > 0f) {
                ts = (ts * (maxW / mw)).coerceAtLeast(8.5f * dp)
                textBoldPaint.textSize = ts
            }
            canvas.drawText(
                chordLabel,
                rect.centerX(),
                rect.centerY() + ts * 0.42f,
                textBoldPaint
            )
        }
        borderPaint.color = theme.borderColor
    }

    private fun drawProgressionPicker(canvas: Canvas) {
        // Dim backdrop
        buttonPaint.color = 0xCC070605.toInt()
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), buttonPaint)

        // Modal Card
        panelPaint.color = theme.drawerCardBg
        canvas.drawRoundRect(progPickerRect, 12f * dp, 12f * dp, panelPaint)
        borderPaint.color = 0xFF5A95E8.toInt()
        canvas.drawRoundRect(progPickerRect, 12f * dp, 12f * dp, borderPaint)
        borderPaint.color = theme.borderColor

        // Top Bank Selector Buttons (B1..B4) + Close
        for (b in 0 until NUM_BANKS) {
            drawToggleBtn(
                canvas,
                progBankRects[b],
                "BANCO B${b + 1}",
                activeBank == b,
                0xFF5A95E8.toInt()
            )
        }
        drawToggleBtn(canvas, progCloseRect, "✕", true, 0xFFE86A38.toInt())

        // Helper subtitle
        textMonoPaint.color = 0xFFD9C7A3.toInt()
        textMonoPaint.textAlign = Paint.Align.LEFT
        textMonoPaint.textSize = if (isTablet) 11.5f * dp else 9.5f * dp
        canvas.drawText(
            "PROGRESIONES POPULARES — Toca una para cargarla en BANCO B${activeBank + 1}:",
            progPickerRect.left + 8f * dp,
            progBankRects[0].bottom + 15f * dp,
            textMonoPaint
        )

        // 12 Progression Cards
        for (i in MusicTheory.POPULAR_PROGRESSIONS.indices) {
            val preset = MusicTheory.POPULAR_PROGRESSIONS[i]
            val rect = progCardRects[i]

            buttonPaint.color = 0xFF1A1714.toInt()
            canvas.drawRoundRect(rect, 7f * dp, 7f * dp, buttonPaint)

            // Left color accent bar
            tempRect.set(rect.left + 2f * dp, rect.top + 4f * dp, rect.left + 6f * dp, rect.bottom - 4f * dp)
            buttonPaint.color = preset.accentColor
            canvas.drawRoundRect(tempRect, 2f * dp, 2f * dp, buttonPaint)

            borderPaint.color = preset.accentColor and 0x99FFFFFF.toInt()
            canvas.drawRoundRect(rect, 7f * dp, 7f * dp, borderPaint)

            val padL = rect.left + 11f * dp
            val maxTextW = (rect.width() - 16f * dp).coerceAtLeast(30f * dp)

            // Line 1: Progression Title
            var titleSize = (rect.height() * 0.30f).coerceIn(9.5f * dp, 13.5f * dp)
            textBoldPaint.textSize = titleSize
            val titleW = textBoldPaint.measureText(preset.title)
            if (titleW > maxTextW && titleW > 0f) {
                titleSize = (titleSize * (maxTextW / titleW)).coerceAtLeast(8f * dp)
                textBoldPaint.textSize = titleSize
            }
            textBoldPaint.color = Color.WHITE
            textBoldPaint.textAlign = Paint.Align.LEFT
            canvas.drawText(preset.title, padL, rect.top + rect.height() * 0.40f, textBoldPaint)

            // Line 2: Chord preview
            var prevSize = (rect.height() * 0.24f).coerceIn(8f * dp, 11.5f * dp)
            textMonoPaint.textSize = prevSize
            val preview = progCardPreviews[i]
            val prevW = textMonoPaint.measureText(preview)
            if (prevW > maxTextW && prevW > 0f) {
                prevSize = (prevSize * (maxTextW / prevW)).coerceAtLeast(7f * dp)
                textMonoPaint.textSize = prevSize
            }
            textMonoPaint.color = preset.accentColor
            textMonoPaint.textAlign = Paint.Align.LEFT
            canvas.drawText(preview, padL, rect.top + rect.height() * 0.78f, textMonoPaint)
        }
        borderPaint.color = theme.borderColor
    }

    private fun applySequencerChord(rootIdx: Int, typeIdx: Int, gateOn: Boolean) {
        activeRootIdx = rootIdx.coerceIn(0, MusicTheory.NUM_ROOTS - 1)
        activeTypeIdx = typeIdx.coerceIn(0, MusicTheory.NUM_CHORD_TYPES - 1)
        val rootSemitone = MusicTheory.DISPLAY_ROOTS[activeRootIdx].semitone
        synth.activeRootSemitone = rootSemitone
        synth.activeChordTypeIdx = activeTypeIdx
        synth.transposeSemitones = transposeSemitones

        MusicTheory.fillStrumPlateNotes(
            rootSemitone = rootSemitone,
            chordTypeIdx = activeTypeIdx,
            baseOctave = baseOctave,
            outMidi = stringMidiNotes,
            outFreqs = stringFreqs,
            transposeSemitones = transposeSemitones
        )
        activePadVoiceCount = MusicTheory.fillChordVoicingFreqs(
            rootSemitone = rootSemitone,
            chordTypeIdx = activeTypeIdx,
            outFreqs = padVoicingFreqs,
            outMidi = padVoicingMidi,
            transposeSemitones = transposeSemitones
        )
        synth.updateChordPad(padVoicingFreqs, activePadVoiceCount, gateOn)
        midi.updateChordNotes(padVoicingMidi, activePadVoiceCount, gateOn)
    }

    private fun drawSequencerModal(canvas: Canvas) {
        // Dim backdrop
        buttonPaint.color = 0xCC070605.toInt()
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), buttonPaint)

        // Modal Card
        panelPaint.color = theme.drawerCardBg
        canvas.drawRoundRect(seqModalRect, 12f * dp, 12f * dp, panelPaint)
        borderPaint.color = if (sequencer.isPlaying) 0xFF52C466.toInt() else 0xFF42B8D4.toInt()
        canvas.drawRoundRect(seqModalRect, 12f * dp, 12f * dp, borderPaint)
        borderPaint.color = theme.borderColor

        // Header controls: [PLAY] [4/8 PASOS] [📥 B1] [- BPM] [+ BPM] [✕]
        val playLabel = if (sequencer.isPlaying) "⏸ PAUSA" else "▶ PLAY SEQ"
        drawToggleBtn(canvas, seqPlayBtnRect, playLabel, sequencer.isPlaying, 0xFF52C466.toInt())
        drawToggleBtn(canvas, seqLenBtnRect, "${sequencer.stepCount} PASOS", sequencer.stepCount == 8, 0xFF5A95E8.toInt())
        drawToggleBtn(canvas, seqImportBankRect, "📥 BANCO B${activeBank + 1}", false, 0xFFD9A738.toInt())
        val bpmInt = synth.rhythmBpm.toInt()
        drawToggleBtn(canvas, seqBpmMinusRect, "− ${bpmInt}", false, 0xFF42B8D4.toInt())
        drawToggleBtn(canvas, seqBpmPlusRect, "${bpmInt} +", false, 0xFF42B8D4.toInt())
        drawToggleBtn(canvas, seqCloseBtnRect, "✕", true, 0xFFE86A38.toInt())

        // 8 Step Cards
        for (i in 0 until ChordStrumSequencer.MAX_STEPS) {
            val rect = seqStepRects[i]
            val step = sequencer.steps[i]
            val inLoop = i < sequencer.stepCount
            val isSelected = i == sequencer.selectedStep
            val isPlayingNow = sequencer.isPlaying && i == sequencer.currentPlayStep
            val isMuted = step.strumPattern == ChordStrumSequencer.STRUM_MUTE
            val typeDef = MusicTheory.CHORD_TYPES[step.typeIdx.coerceIn(0, MusicTheory.NUM_CHORD_TYPES - 1)]

            buttonPaint.color = when {
                isPlayingNow -> 0xFF1F422D.toInt()
                !inLoop -> 0xFF12100E.toInt()
                isMuted -> 0xFF1F1818.toInt()
                isSelected -> 0xFF28231D.toInt()
                else -> 0xFF1A1714.toInt()
            }
            canvas.drawRoundRect(rect, 7f * dp, 7f * dp, buttonPaint)

            // Colored top bar indicating chord family (or green when playhead is here)
            tempRect.set(rect.left + 4f * dp, rect.top + 3f * dp, rect.right - 4f * dp, rect.top + 6.5f * dp)
            buttonPaint.color = when {
                isPlayingNow -> 0xFF52FF9A.toInt()
                !inLoop -> 0xFF3A3530.toInt()
                isMuted -> 0xFFE0567E.toInt()
                else -> typeDef.badgeColor
            }
            canvas.drawRoundRect(tempRect, 2f * dp, 2f * dp, buttonPaint)

            borderPaint.color = when {
                isSelected -> Color.WHITE
                isPlayingNow -> 0xFF52FF9A.toInt()
                !inLoop -> 0xFF2E2A26.toInt()
                else -> typeDef.badgeColor and 0x99FFFFFF.toInt()
            }
            canvas.drawRoundRect(rect, 7f * dp, 7f * dp, borderPaint)

            // Top-left step index & top-right beat count
            val metaSize = (rect.height() * 0.15f).coerceIn(7.5f * dp, 10.5f * dp)
            textMonoPaint.textSize = metaSize
            textMonoPaint.color = if (inLoop) 0xFFD9C7A3.toInt() else 0xFF5A534B.toInt()
            textMonoPaint.textAlign = Paint.Align.LEFT
            canvas.drawText("${i + 1}", rect.left + 5f * dp, rect.top + metaSize + 8f * dp, textMonoPaint)

            textMonoPaint.textAlign = Paint.Align.RIGHT
            textMonoPaint.color = if (isPlayingNow) 0xFF52FF9A.toInt() else if (inLoop) 0xFF42B8D4.toInt() else 0xFF5A534B.toInt()
            canvas.drawText("${step.beats}T", rect.right - 5f * dp, rect.top + metaSize + 8f * dp, textMonoPaint)

            // Center: Chord Symbol (auto-fitted)
            val chordLabel = if (isMuted) "—" else MusicTheory.getChordSymbol(step.rootIdx, step.typeIdx)
            var chordTs = (rect.height() * 0.30f).coerceIn(11f * dp, 18f * dp)
            textBoldPaint.textSize = chordTs
            val maxW = (rect.width() - 8f * dp).coerceAtLeast(18f * dp)
            val mw = textBoldPaint.measureText(chordLabel)
            if (mw > maxW && mw > 0f) {
                chordTs = (chordTs * (maxW / mw)).coerceAtLeast(8.5f * dp)
                textBoldPaint.textSize = chordTs
            }
            textBoldPaint.color = when {
                !inLoop -> 0xFF666058.toInt()
                isMuted -> 0xFFE0567E.toInt()
                else -> Color.WHITE
            }
            textBoldPaint.textAlign = Paint.Align.CENTER
            canvas.drawText(chordLabel, rect.centerX(), rect.centerY() + chordTs * 0.25f, textBoldPaint)

            // Bottom: Strum Pattern Short Name
            val strumShort = ChordStrumSequencer.STRUM_SHORT_NAMES[step.strumPattern.coerceIn(0, ChordStrumSequencer.NUM_STRUM_PATTERNS - 1)]
            var strumTs = (rect.height() * 0.16f).coerceIn(7.5f * dp, 11f * dp)
            textMonoPaint.textSize = strumTs
            val sw = textMonoPaint.measureText(strumShort)
            if (sw > maxW && sw > 0f) {
                strumTs = (strumTs * (maxW / sw)).coerceAtLeast(6.8f * dp)
                textMonoPaint.textSize = strumTs
            }
            textMonoPaint.color = when {
                !inLoop -> 0xFF55504A.toInt()
                isMuted -> 0xFFE0567E.toInt()
                step.strumPattern == ChordStrumSequencer.STRUM_HOLD -> 0xFFD9A738.toInt()
                else -> 0xFF48F5C8.toInt()
            }
            textMonoPaint.textAlign = Paint.Align.CENTER
            canvas.drawText(strumShort, rect.centerX(), rect.bottom - 6f * dp, textMonoPaint)
        }

        // Bottom Editor Box for Selected Step
        val selIdx = sequencer.selectedStep
        val selStep = sequencer.steps[selIdx]
        val selChordFull = MusicTheory.getChordFullName(selStep.rootIdx, selStep.typeIdx)
        val selRootName = MusicTheory.DISPLAY_ROOTS[selStep.rootIdx].name
        val selTypeName = MusicTheory.CHORD_TYPES[selStep.typeIdx].fullName
        val selStrumFull = ChordStrumSequencer.STRUM_FULL_NAMES[selStep.strumPattern]

        oledBgPaint.color = 0xFF0E161C.toInt()
        canvas.drawRoundRect(seqEditorBoxRect, 8f * dp, 8f * dp, oledBgPaint)
        borderPaint.color = 0xFF2D5566.toInt()
        canvas.drawRoundRect(seqEditorBoxRect, 8f * dp, 8f * dp, borderPaint)
        borderPaint.color = theme.borderColor

        textMonoPaint.color = 0xFF48F5C8.toInt()
        textMonoPaint.textAlign = Paint.Align.LEFT
        textMonoPaint.textSize = if (isTablet) 11.5f * dp else 9.5f * dp
        drawClippedMonoLine(
            canvas,
            "PASO ${selIdx + 1}/${sequencer.stepCount}: $selChordFull · ${selStep.beats}T · $selStrumFull",
            seqEditorBoxRect,
            seqEditorBoxRect.top + (if (isTablet) 16f * dp else 14f * dp)
        )

        // Row 1: Chord Controls
        drawToggleBtn(canvas, seqRootPrevRect, "◀ RAÍZ ($selRootName)", false, 0xFFE86A38.toInt())
        drawToggleBtn(canvas, seqRootNextRect, "RAÍZ ($selRootName) ▶", false, 0xFFE86A38.toInt())
        drawToggleBtn(canvas, seqTypeBtnRect, "TIPO: $selTypeName", true, MusicTheory.CHORD_TYPES[selStep.typeIdx].badgeColor)
        val manualSym = MusicTheory.getChordSymbol(lastManualRootIdx, lastManualTypeIdx)
        drawToggleBtn(canvas, seqUseCurrentRect, "📌 USAR $manualSym", false, 0xFF5A95E8.toInt())

        // Row 2: Strum & Timing Controls
        drawToggleBtn(
            canvas,
            seqStrumBtnRect,
            "⚡ $selStrumFull",
            selStep.strumPattern != ChordStrumSequencer.STRUM_MUTE,
            0xFF48F5C8.toInt()
        )
        drawToggleBtn(canvas, seqBeatsBtnRect, "⏱ ${selStep.beats} TIEMPOS", selStep.beats != 4, 0xFFD9A738.toInt())
        val styleName = ChordStrumSequencer.GLOBAL_STYLE_NAMES[sequencer.globalStyleIndex]
        drawToggleBtn(canvas, seqGlobalStyleRect, "✨ TODOS: $styleName", false, 0xFF9E6BE8.toInt())
        drawToggleBtn(canvas, seqPreviewStepRect, "▶ PROBAR PASO", true, 0xFF52C466.toInt())
    }

    private fun drawStrumplate(canvas: Canvas, dt: Float): Boolean {
        var anyGlowing = false

        panelPaint.color = theme.strumHousingBg
        borderPaint.color = theme.borderColor
        canvas.drawRoundRect(strumHousingRect, 10f * dp, 10f * dp, panelPaint)
        canvas.drawRoundRect(strumHousingRect, 10f * dp, 10f * dp, borderPaint)

        textBoldPaint.color = theme.strumHeaderText
        textBoldPaint.textAlign = Paint.Align.CENTER
        textBoldPaint.textSize = if (isTablet) 11.5f * dp else 9.5f * dp
        val voiceLabel = OmnichordSynthEngine.VOICE_NAMES[synth.voiceMode.coerceIn(0, 3)]
        val bendInfo = if (abs(currentPitchBendNorm) > 0.05f) {
            String.format(Locale.US, " · BEND %+.1f", currentPitchBendNorm * 2f)
        } else if (sequencer.isPlaying) {
            " · SEQ ${sequencer.currentPlayStep + 1}/${sequencer.stepCount}"
        } else if (arpMode > 0) {
            " · ${arpModeNames[arpMode]}"
        } else if (midi.isAnyMidiConnected) {
            " · MIDI CH${midi.stringChannel + 1}"
        } else {
            " · SONIC STRINGS"
        }
        canvas.drawText(
            "$voiceLabel$bendInfo",
            strumHousingRect.centerX(),
            strumHousingRect.top + (if (isTablet) 17f * dp else 14f * dp),
            textBoldPaint
        )

        stringPlatePaint.color = theme.strumPlateBg
        canvas.drawRoundRect(strumSurfaceRect, 6f * dp, 6f * dp, stringPlatePaint)

        for (i in 0 until MusicTheory.NUM_STRINGS) {
            val rect = stringRects[i]
            val glow = stringGlow[i]
            if (glow > 0.01f) {
                anyGlowing = true
                val alpha = (glow * 215).toInt().coerceIn(0, 255)
                stringTracePaint.color = if (midi.isAnyMidiConnected && !localAudioEnabled) {
                    Color.argb(alpha, 59, 158, 255)
                } else {
                    Color.argb(alpha, 56, 230, 185)
                }
                canvas.drawRect(rect, stringTracePaint)

                stringGlow[i] = max(0f, glow - dt * 4.2f)
            }

            val traceH = max(2f * dp, rect.height() * 0.22f)
            val cy = rect.centerY()
            stringTracePaint.color = if (glow > 0.15f) theme.strumTraceActive else theme.strumTraceIdle
            canvas.drawRect(
                rect.left + 8f * dp,
                cy - traceH * 0.5f,
                rect.right - 8f * dp,
                cy + traceH * 0.5f,
                stringTracePaint
            )

            stringTracePaint.color = 0x336E5A38
            canvas.drawLine(rect.left, rect.bottom, rect.right, rect.bottom, stringTracePaint)

            val labelSize = (rect.height() * 0.48f).coerceIn(8.5f * dp, 13f * dp)
            textBoldPaint.textSize = labelSize
            textBoldPaint.color = if (glow > 0.2f) 0xFF06261E.toInt() else theme.strumTextIdle

            textBoldPaint.textAlign = Paint.Align.LEFT
            canvas.drawText(
                "S${i + 1}",
                rect.left + 12f * dp,
                cy + labelSize * 0.35f,
                textBoldPaint
            )

            textBoldPaint.textAlign = Paint.Align.RIGHT
            val noteName = MusicTheory.MIDI_NOTE_LABELS[stringMidiNotes[i]]
            canvas.drawText(
                noteName,
                rect.right - 12f * dp,
                cy + labelSize * 0.35f,
                textBoldPaint
            )
        }

        val strumArrow = when (autoStrumMode) {
            1 -> "↓"
            2 -> "⇅"
            3 -> "🎲"
            else -> "↑"
        }
        drawToggleBtn(
            canvas,
            btnAutoStrumRect,
            "⚡ RASGUEO $strumArrow",
            autoStrumActive,
            0xFF48F5C8.toInt()
        )

        val seqBtnLabel = if (sequencer.isPlaying) {
            "▶ S${sequencer.currentPlayStep + 1}/${sequencer.stepCount}"
        } else {
            "🎼 SEQ"
        }
        drawToggleBtn(
            canvas,
            btnSequencerRect,
            seqBtnLabel,
            sequencer.isPlaying || showSequencerModal,
            if (sequencer.isPlaying) 0xFF52C466.toInt() else 0xFF42B8D4.toInt()
        )

        val anySustained = synth.chordGateActive || synth.rhythmPatternIndex > 0 || autoStrumActive || arpMode > 0 || sequencer.isPlaying
        drawToggleBtn(
            canvas,
            btnStopSustainedRect,
            "⏹ STOP",
            anySustained,
            0xFFE0567E.toInt()
        )

        return anyGlowing
    }

    private fun drawDrawer(canvas: Canvas) {
        // Dim backdrop
        buttonPaint.color = 0xC6070605.toInt()
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), buttonPaint)

        // Modal Card
        panelPaint.color = theme.drawerCardBg
        canvas.drawRoundRect(synthDrawerRect, 12f * dp, 12f * dp, panelPaint)
        borderPaint.color = when (drawerTab) {
            1 -> 0xFF3B9EFF.toInt()
            2 -> 0xFFD9A738.toInt()
            3 -> 0xFF52C466.toInt()
            else -> 0xFF48F5C8.toInt()
        }
        canvas.drawRoundRect(synthDrawerRect, 12f * dp, 12f * dp, borderPaint)
        borderPaint.color = theme.borderColor

        // 4 Tabs + Close Button
        drawToggleBtn(canvas, drawerTabSynthRect, "🎛 SÍNTESIS", drawerTab == 0, 0xFF48F5C8.toInt())
        drawToggleBtn(canvas, drawerTabMidiRect, "📡 MIDI", drawerTab == 1, 0xFF3B9EFF.toInt())
        val proLabel = if (wavRecorder.isRecording) "● PRO/REC" else "🎵 PRO"
        drawToggleBtn(canvas, drawerTabProRect, proLabel, drawerTab == 2, if (wavRecorder.isRecording) 0xFFFF4D6D.toInt() else 0xFFD9A738.toInt())
        val appLabel = if (updateChecker.status == AppUpdateChecker.UpdateStatus.UPDATE_AVAILABLE) "🔄 UPDATE" else "⚙ APP"
        drawToggleBtn(canvas, drawerTabAppRect, appLabel, drawerTab == 3, 0xFF52C466.toInt())
        drawToggleBtn(canvas, synthCloseBtnRect, "✕", true, 0xFFE86A38.toInt())

        when (drawerTab) {
            0 -> drawSynthSlidersTab(canvas)
            1 -> drawMidiDawTab(canvas)
            2 -> drawProExpressionTab(canvas)
            else -> drawAppUpdateTab(canvas)
        }
    }

    private fun drawSynthSlidersTab(canvas: Canvas) {
        drawSliderControl(canvas, sliderRects[0], "VOL. ARPA", synth.harpVolume, "${(synth.harpVolume * 100).toInt()}%", 0xFF48F5C8.toInt())
        val susNorm = ((synth.sustainSeconds - 0.15f) / 3.65f).coerceIn(0f, 1f)
        drawSliderControl(canvas, sliderRects[1], "SUSTAIN (CC64)", susNorm, String.format(Locale.US, "%.1fs", synth.sustainSeconds), 0xFF48F5C8.toInt())
        drawSliderControl(canvas, sliderRects[2], "BRILLO (CC74)", synth.toneCutoffNorm, "${(synth.toneCutoffNorm * 100).toInt()}%", 0xFFD9A738.toInt())
        drawSliderControl(canvas, sliderRects[3], "CHORUS BBD", synth.chorusMix, "${(synth.chorusMix * 100).toInt()}%", 0xFF5A95E8.toInt())
        drawSliderControl(canvas, sliderRects[4], "REVERB SALA", synth.reverbMix, "${(synth.reverbMix * 100).toInt()}%", 0xFF9E6BE8.toInt())
        drawSliderControl(canvas, sliderRects[5], "VOL. ÓRGANO", synth.chordVolume, "${(synth.chordVolume * 100).toInt()}%", 0xFFE86A38.toInt())
        drawSliderControl(canvas, sliderRects[6], "VOL. RITMO", synth.rhythmVolume, "${(synth.rhythmVolume * 100).toInt()}%", 0xFF52C466.toInt())
        val fxName = RhythmVintageFx.MODE_NAMES[synth.rhythmFxMode.coerceIn(0, 3)]
        val gritValText = if (synth.rhythmFxMode == RhythmVintageFx.MODE_OFF) "OFF" else "$fxName ${(synth.rhythmGritAmount * 100).toInt()}%"
        drawSliderControl(canvas, sliderRects[7], "GRIT RITMO", synth.rhythmGritAmount, gritValText, 0xFFFF7B3A.toInt())
        val bpmNorm = ((synth.rhythmBpm - 70f) / 90f).coerceIn(0f, 1f)
        drawSliderControl(canvas, sliderRects[8], "TEMPO BPM", bpmNorm, "${synth.rhythmBpm.toInt()} BPM", 0xFF52C466.toInt())
        val octNorm = ((baseOctave - 2) / 2f).coerceIn(0f, 1f)
        drawSliderControl(canvas, sliderRects[9], "OCTAVA BASE", octNorm, "OCT $baseOctave", 0xFFE0567E.toInt())
        val transNorm = ((transposeSemitones + 6) / 12f).coerceIn(0f, 1f)
        val transLabel = if (transposeSemitones > 0) "+$transposeSemitones ST" else "$transposeSemitones ST"
        drawSliderControl(canvas, sliderRects[10], "TRANSPOSICIÓN", transNorm, transLabel, 0xFF42B8D4.toInt())
        drawSliderControl(canvas, sliderRects[11], "VOL. MASTER", synth.masterVolume, "${(synth.masterVolume * 100).toInt()}%", 0xFFEAE2D6.toInt())
    }

    private fun drawMidiDawTab(canvas: Canvas) {
        oledBgPaint.color = 0xFF0A1622.toInt()
        canvas.drawRoundRect(midiStatusBoxRect, 8f * dp, 8f * dp, oledBgPaint)
        borderPaint.color = 0xFF285580.toInt()
        canvas.drawRoundRect(midiStatusBoxRect, 8f * dp, 8f * dp, borderPaint)
        borderPaint.color = theme.borderColor

        val lineH = midiStatusBoxRect.height() / 3f
        val ts = (lineH * 0.56f).coerceIn(8.5f * dp, 12.5f * dp)
        textMonoPaint.textAlign = Paint.Align.LEFT
        textMonoPaint.textSize = ts

        textMonoPaint.color = if (midi.bleConnectedCount > 0) 0xFF48F5C8.toInt() else if (midi.bleEnabled) 0xFF66B8FF.toInt() else 0xFFAAB8C2.toInt()
        canvas.drawText("BT:  ${midi.bleStatusDetail}", midiStatusBoxRect.left + 10f * dp, midiStatusBoxRect.top + lineH * 0.78f, textMonoPaint)

        textMonoPaint.color = if (midi.usbConnectedCount > 0 || midi.usbInputCount > 0) 0xFF48F5C8.toInt() else 0xFFAAB8C2.toInt()
        canvas.drawText("USB: ${midi.usbStatusDetail}", midiStatusBoxRect.left + 10f * dp, midiStatusBoxRect.top + lineH * 1.75f, textMonoPaint)

        textMonoPaint.color = 0xFFD9C7A3.toInt()
        canvas.drawText(
            "CH${midi.stringChannel + 1} Arpa · CH${midi.chordChannel + 1} Acorde | ${midi.lastMidiActivityText}",
            midiStatusBoxRect.left + 10f * dp,
            midiStatusBoxRect.top + lineH * 2.72f,
            textMonoPaint
        )

        val bleBtnText = when {
            midi.bleConnectedCount > 0 -> "📡 BLE: CONECTADO"
            midi.bleEnabled -> "📡 BLE: VISIBLE (OFF)"
            else -> "📡 ACTIVAR BLE MIDI"
        }
        drawToggleBtn(canvas, btnBleMidiToggleRect, bleBtnText, midi.bleEnabled, 0xFF3B9EFF.toInt())

        val usbBtnText = if (midi.usbConnectedCount > 0 || midi.usbInputCount > 0) "🔌 USB MIDI: OK" else "🔌 DETECTAR USB MIDI"
        drawToggleBtn(canvas, btnUsbMidiScanRect, usbBtnText, midi.usbConnectedCount > 0 || midi.usbInputCount > 0, 0xFF48F5C8.toInt())

        drawToggleBtn(
            canvas,
            btnLocalAudioToggleRect,
            if (localAudioEnabled) "🔊 AUDIO LOCAL: ON" else "🔇 SOLO MIDI (0% CPU)",
            !localAudioEnabled,
            0xFFD9A738.toInt()
        )
        drawToggleBtn(
            canvas,
            btnMidiChordsToggleRect,
            if (midi.sendChordsOnCh2) "🎹 ACORDES MIDI: ON" else "🎹 ACORDES MIDI: OFF",
            midi.sendChordsOnCh2,
            0xFF9E6BE8.toInt()
        )

        drawToggleBtn(canvas, btnMidiStrChRect, "CANAL ARPA: CH ${midi.stringChannel + 1}", false, 0xFF48F5C8.toInt())
        drawToggleBtn(canvas, btnMidiChdChRect, "CANAL ACORDE: CH ${midi.chordChannel + 1}", false, 0xFF5A95E8.toInt())

        drawToggleBtn(
            canvas,
            btnMidiClockRect,
            if (midi.midiClockEnabled) "⏱ MIDI CLOCK: ON" else "⏱ MIDI CLOCK: OFF",
            midi.midiClockEnabled,
            0xFF52C466.toInt()
        )
        drawToggleBtn(canvas, btnMidiPanicRect, "🛑 MIDI PANIC (CC 123)", false, 0xFFE0567E.toInt())
    }

    private fun drawProExpressionTab(canvas: Canvas) {
        oledBgPaint.color = 0xFF1A150B.toInt()
        canvas.drawRoundRect(proStatusBoxRect, 8f * dp, 8f * dp, oledBgPaint)
        borderPaint.color = if (wavRecorder.isRecording) 0xFFFF4D6D.toInt() else 0xFF7A5D24.toInt()
        canvas.drawRoundRect(proStatusBoxRect, 8f * dp, 8f * dp, borderPaint)
        borderPaint.color = theme.borderColor

        val lineH = proStatusBoxRect.height() / 3f
        val ts = (lineH * 0.54f).coerceIn(8.5f * dp, 12.5f * dp)
        textMonoPaint.textAlign = Paint.Align.LEFT
        textMonoPaint.textSize = ts

        val voiceName = OmnichordSynthEngine.VOICE_NAMES[synth.voiceMode.coerceIn(0, 3)]
        val fxModeName = RhythmVintageFx.MODE_NAMES[synth.rhythmFxMode.coerceIn(0, 3)]
        textMonoPaint.color = 0xFF48F5C8.toInt()
        drawClippedMonoLine(
            canvas,
            "Voz: $voiceName | Auto-Bass: ${if (synth.autoBassEnabled) "ON" else "OFF"} | FX Ritmo: $fxModeName",
            proStatusBoxRect,
            proStatusBoxRect.top + lineH * 0.78f
        )

        textMonoPaint.color = 0xFFD9C7A3.toInt()
        drawClippedMonoLine(
            canvas,
            "Pitch Bend táctil: desliza horizontal en Strumplate (±2 ST) | Banco B${activeBank + 1}/4",
            proStatusBoxRect,
            proStatusBoxRect.top + lineH * 1.75f
        )

        textMonoPaint.color = if (wavRecorder.isRecording) 0xFFFF6B86.toInt() else 0xFFA2F5DF.toInt()
        val wavLine = if (wavRecorder.isRecording) {
            val s = wavRecorder.getElapsedSeconds()
            String.format(Locale.US, "● GRABANDO WAV ESTÉREO 16-bit (%02d:%02d)", s / 60, s % 60)
        } else {
            wavRecorder.lastSavedMessage
        }
        drawClippedMonoLine(canvas, wavLine, proStatusBoxRect, proStatusBoxRect.top + lineH * 2.72f)

        drawToggleBtn(canvas, btnVoiceModeRect, "🎵 VOZ: $voiceName", true, 0xFF48F5C8.toInt())
        drawToggleBtn(
            canvas,
            btnAutoBassRect,
            if (synth.autoBassEnabled) "🎸 AUTO-BASS: ON" else "🎸 AUTO-BASS: OFF",
            synth.autoBassEnabled,
            0xFFD9A738.toInt()
        )
        drawToggleBtn(
            canvas,
            btnRhythmFxRect,
            "📻 FX RITMO: $fxModeName",
            synth.rhythmFxMode != RhythmVintageFx.MODE_OFF,
            0xFFFF7B3A.toInt()
        )
        drawToggleBtn(
            canvas,
            btnArpModeRect,
            "🔁 ${arpModeNames[arpMode]} (${synth.rhythmBpm.toInt()} BPM)",
            arpMode > 0,
            0xFF9E6BE8.toInt()
        )
        drawToggleBtn(
            canvas,
            btnAutoStrumModeRect,
            "⚡ ${autoStrumModeNames[autoStrumMode]}",
            autoStrumMode != 0,
            0xFF5A95E8.toInt()
        )

        val recBtnLabel = if (wavRecorder.isRecording) {
            val s = wavRecorder.getElapsedSeconds()
            String.format(Locale.US, "⏹ GUARDAR WAV (%02d:%02d)", s / 60, s % 60)
        } else {
            "⏺ GRABAR WAV ESTÉREO"
        }
        drawToggleBtn(canvas, btnWavRecordRect, recBtnLabel, wavRecorder.isRecording, 0xFFFF4D6D.toInt())
    }

    private fun drawAppUpdateTab(canvas: Canvas) {
        oledBgPaint.color = 0xFF0C1C14.toInt()
        canvas.drawRoundRect(updateStatusBoxRect, 8f * dp, 8f * dp, oledBgPaint)
        val hasUpdate = updateChecker.status == AppUpdateChecker.UpdateStatus.UPDATE_AVAILABLE ||
            updateChecker.status == AppUpdateChecker.UpdateStatus.READY_TO_INSTALL
        val isDownloading = updateChecker.status == AppUpdateChecker.UpdateStatus.DOWNLOADING
        borderPaint.color = if (hasUpdate || isDownloading) 0xFF52C466.toInt() else 0xFF2F5E45.toInt()
        canvas.drawRoundRect(updateStatusBoxRect, 8f * dp, 8f * dp, borderPaint)
        borderPaint.color = theme.borderColor

        val lineH = updateStatusBoxRect.height() / 3f
        val ts = (lineH * 0.54f).coerceIn(9f * dp, 12.5f * dp)
        textMonoPaint.textAlign = Paint.Align.LEFT
        textMonoPaint.textSize = ts

        textMonoPaint.color = 0xFF48F5C8.toInt()
        canvas.drawText(
            "OMNI-TOUCH MkII v${updateChecker.currentVersionName} (build ${updateChecker.currentVersionCode})",
            updateStatusBoxRect.left + 10f * dp,
            updateStatusBoxRect.top + lineH * 0.78f,
            textMonoPaint
        )

        textMonoPaint.color = when (updateChecker.status) {
            AppUpdateChecker.UpdateStatus.UPDATE_AVAILABLE,
            AppUpdateChecker.UpdateStatus.READY_TO_INSTALL -> 0xFF52C466.toInt()
            AppUpdateChecker.UpdateStatus.ERROR -> 0xFFE86A38.toInt()
            AppUpdateChecker.UpdateStatus.CHECKING,
            AppUpdateChecker.UpdateStatus.DOWNLOADING -> 0xFFD9A738.toInt()
            else -> 0xFFA2F5DF.toInt()
        }
        drawClippedMonoLine(canvas, updateChecker.statusMessage, updateStatusBoxRect, updateStatusBoxRect.top + lineH * 1.75f)

        textMonoPaint.color = 0xFFD9C7A3.toInt()
        drawClippedMonoLine(canvas, updateChecker.detailMessage, updateStatusBoxRect, updateStatusBoxRect.top + lineH * 2.72f)

        drawToggleBtn(canvas, btnThemeRect, "🎨 TEMA: ${theme.label}", true, 0xFF42B8D4.toInt())
        val hapticLabel = "📳 HÁPTICA: ${HapticFeedbackEngine.LEVEL_NAMES[haptics.level.coerceIn(0, 3)]}"
        drawToggleBtn(
            canvas,
            btnHapticsToggleRect,
            hapticLabel,
            haptics.level != HapticFeedbackEngine.LEVEL_OFF,
            0xFFD9A738.toInt()
        )

        val checkLabel = if (updateChecker.status == AppUpdateChecker.UpdateStatus.CHECKING) {
            "⏳ COMPROBANDO ACTUALIZACIONES EN GITHUB..."
        } else {
            "🔄 BUSCAR ACTUALIZACIÓN AHORA"
        }
        drawToggleBtn(
            canvas,
            btnCheckUpdateRect,
            checkLabel,
            updateChecker.status == AppUpdateChecker.UpdateStatus.CHECKING,
            0xFF9E6BE8.toInt()
        )

        val dlLabel = when {
            isDownloading -> "⏳ DESCARGANDO ACTUALIZACIÓN... ${updateChecker.downloadProgress}%"
            hasUpdate -> {
                val newVer = updateChecker.latestUpdate?.versionName ?: ""
                "⬇ INSTALAR ACTUALIZACIÓN v$newVer (IN-APP)"
            }
            else -> "🌐 ABRIR RELEASES / REPOSITORIO GITHUB"
        }
        drawToggleBtn(canvas, btnDownloadUpdateRect, dlLabel, hasUpdate || isDownloading, 0xFF52C466.toInt())
    }

    private fun drawClippedMonoLine(canvas: Canvas, text: String, box: RectF, baselineY: Float) {
        val maxW = box.width() - 20f * dp
        val clipped = if (textMonoPaint.measureText(text) > maxW && text.length > 10) {
            var count = textMonoPaint.breakText(text, true, maxW - 18f * dp, null)
            if (count < 4) count = 4
            text.substring(0, count.coerceAtMost(text.length)) + "..."
        } else {
            text
        }
        canvas.drawText(clipped, box.left + 10f * dp, baselineY, textMonoPaint)
    }

    private fun drawSliderControl(
        canvas: Canvas,
        rect: RectF,
        title: String,
        normValue: Float,
        valText: String,
        accentColor: Int
    ) {
        buttonPaint.color = theme.sliderTrackBg
        canvas.drawRoundRect(rect, 6f * dp, 6f * dp, buttonPaint)

        val fillW = (rect.width() * normValue.coerceIn(0f, 1f)).coerceAtLeast(6f * dp)
        tempRect.set(rect.left, rect.top, rect.left + fillW, rect.bottom)
        buttonPaint.color = (accentColor and 0x00FFFFFF) or 0x55000000
        canvas.drawRoundRect(tempRect, 6f * dp, 6f * dp, buttonPaint)

        borderPaint.color = accentColor
        canvas.drawRoundRect(rect, 6f * dp, 6f * dp, borderPaint)

        val ts = (rect.height() * 0.36f).coerceIn(9f * dp, 12.5f * dp)
        textBoldPaint.textSize = ts
        textBoldPaint.color = Color.WHITE
        textBoldPaint.textAlign = Paint.Align.LEFT
        canvas.drawText(title, rect.left + 10f * dp, rect.centerY() + ts * 0.35f, textBoldPaint)

        textBoldPaint.color = accentColor
        textBoldPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText(valText, rect.right - 10f * dp, rect.centerY() + ts * 0.35f, textBoldPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        val actionIdx = event.actionIndex
        val pointerId = event.getPointerId(actionIdx)

        when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                handlePointerDown(pointerId, event.getX(actionIdx), event.getY(actionIdx))
            }

            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until event.pointerCount) {
                    val pid = event.getPointerId(i)
                    if (pid in 0 until maxPointers) {
                        handlePointerMove(pid, event.getX(i), event.getY(i))
                    }
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                handlePointerUp(pointerId)
                if (action == MotionEvent.ACTION_UP) {
                    performClick()
                }
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    for (i in 0 until maxPointers) {
                        pointerRole[i] = 0
                        pointerLastString[i] = -1
                        pointerActiveSlider[i] = -1
                    }
                    activeMatrixPointers = 0
                    activeStrumPointers = 0
                    resetPitchBendIfActive()
                    if (!chordHoldLatch && !sequencer.isPlaying) {
                        synth.chordGateActive = false
                        midi.updateChordNotes(padVoicingMidi, activePadVoiceCount, false)
                    }
                }
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun resetPitchBendIfActive() {
        if (currentPitchBendNorm != 0f) {
            currentPitchBendNorm = 0f
            synth.pitchBendSemitones = 0f
            midi.sendPitchBend(0f)
            invalidate()
        }
    }

    private fun handlePointerDown(pid: Int, x: Float, y: Float) {
        if (pid !in 0 until maxPointers) return

        // If Chord & Strum Sequencer Modal is open, handle its touches first
        if (showSequencerModal) {
            handleSequencerModalTouch(x, y)
            return
        }

        // If Popular Progressions Picker is open, handle its touches first
        if (showProgressionPicker) {
            if (progCloseRect.contains(x, y) || !progPickerRect.contains(x, y)) {
                showProgressionPicker = false
                haptics.buttonTap(this)
                invalidate()
                return
            }
            for (b in 0 until NUM_BANKS) {
                if (progBankRects[b].contains(x, y)) {
                    activeBank = b
                    saveSynthPrefs()
                    haptics.buttonTap(this)
                    invalidate()
                    return
                }
            }
            for (i in MusicTheory.POPULAR_PROGRESSIONS.indices) {
                if (progCardRects[i].contains(x, y)) {
                    loadProgressionIntoActiveBank(i)
                    showProgressionPicker = false
                    invalidate()
                    return
                }
            }
            return
        }

        // If Drawer is open, handle drawer touches first
        if (showSynthDrawer) {
            if (synthCloseBtnRect.contains(x, y) || !synthDrawerRect.contains(x, y)) {
                showSynthDrawer = false
                saveSynthPrefs()
                haptics.buttonTap(this)
                invalidate()
                return
            }
            if (drawerTabSynthRect.contains(x, y)) {
                drawerTab = 0; haptics.buttonTap(this); invalidate(); return
            }
            if (drawerTabMidiRect.contains(x, y)) {
                drawerTab = 1; midi.rescanUsbMidiDevices(); haptics.buttonTap(this); invalidate(); return
            }
            if (drawerTabProRect.contains(x, y)) {
                drawerTab = 2; haptics.buttonTap(this); invalidate(); return
            }
            if (drawerTabAppRect.contains(x, y)) {
                drawerTab = 3; haptics.buttonTap(this); invalidate(); return
            }

            when (drawerTab) {
                0 -> {
                    for (s in sliderRects.indices) {
                        if (sliderRects[s].contains(x, y)) {
                            pointerRole[pid] = 3
                            pointerActiveSlider[pid] = s
                            updateSliderValue(s, x)
                            return
                        }
                    }
                }
                1 -> handleMidiTabTap(x, y)
                2 -> handleProTabTap(x, y)
                else -> handleAppTabTap(x, y)
            }
            return
        }

        // 1. Check Strumplate first (Right hand priority)
        if (btnStopSustainedRect.contains(x, y)) {
            haptics.heavyAction(this)
            stopSustainedPlayback()
            return
        }

        if (btnSequencerRect.contains(x, y)) {
            haptics.buttonTap(this)
            showSequencerModal = true
            invalidate()
            return
        }

        if (btnAutoStrumRect.contains(x, y)) {
            haptics.buttonTap(this)
            val goDown = when (autoStrumMode) {
                1 -> true
                2 -> {
                    val d = autoStrumFlipNext
                    autoStrumFlipNext = !autoStrumFlipNext
                    d
                }
                else -> false
            }
            autoStrumDirection = if (goDown) -1 else 1
            autoStrumIndex = if (goDown) MusicTheory.NUM_STRINGS - 1 else 0
            autoStrumActive = true
            autoStrumNextMs = SystemClock.uptimeMillis()
            postInvalidateOnAnimation()
            return
        }

        if (strumSurfaceRect.contains(x, y)) {
            pointerRole[pid] = 1
            activeStrumPointers++
            val sIdx = stringIndexAtY(y)
            pointerLastString[pid] = sIdx
            pointerDownX[pid] = x
            pointerLastY[pid] = y
            pointerLastTime[pid] = SystemClock.uptimeMillis()
            triggerSonicString(sIdx, 0.88f)
            return
        }

        // 2. Check Top Bar Buttons
        if (btnHoldRect.contains(x, y)) {
            haptics.buttonTap(this)
            chordHoldLatch = !chordHoldLatch
            synth.chordGateActive = chordHoldLatch
            midi.updateChordNotes(padVoicingMidi, activePadVoiceCount, chordHoldLatch)
            saveSynthPrefs()
            invalidate()
            return
        }
        if (btnOrganRect.contains(x, y)) {
            haptics.buttonTap(this)
            synth.chordPadEnabled = !synth.chordPadEnabled
            if (synth.chordPadEnabled && chordHoldLatch) synth.chordGateActive = true
            saveSynthPrefs()
            invalidate()
            return
        }
        if (btnExtRect.contains(x, y)) {
            haptics.buttonTap(this)
            showExtendedChords = !showExtendedChords
            layoutMatrixInternal()
            invalidate()
            return
        }
        if (btnRhythmRect.contains(x, y)) {
            haptics.buttonTap(this)
            val nextPattern = (synth.rhythmPatternIndex + 1) % rhythmNames.size
            synth.setRhythmPattern(nextPattern)
            midi.setMidiClockState(nextPattern > 0, synth.rhythmBpm)
            postInvalidateOnAnimation()
            return
        }
        if (btnMidiRect.contains(x, y)) {
            haptics.buttonTap(this)
            drawerTab = 1
            showSynthDrawer = true
            midi.rescanUsbMidiDevices()
            invalidate()
            return
        }
        if (btnSynthRect.contains(x, y)) {
            haptics.buttonTap(this)
            drawerTab = when {
                wavRecorder.isRecording -> 2
                updateChecker.status == AppUpdateChecker.UpdateStatus.UPDATE_AVAILABLE -> 3
                else -> 0
            }
            showSynthDrawer = true
            invalidate()
            return
        }
        if (btnOrientRect.contains(x, y)) {
            haptics.buttonTap(this)
            onToggleOrientation()
            return
        }

        // 3. Check 4-Bank Quick Pads Bar (♫ B1 opens Popular Progressions & Banks Picker)
        if (btnBankRect.contains(x, y)) {
            haptics.buttonTap(this)
            showProgressionPicker = true
            invalidate()
            return
        }
        if (btnAssignPadRect.contains(x, y)) {
            haptics.buttonTap(this)
            assigningPadMode = !assigningPadMode
            invalidate()
            return
        }
        val baseOffset = activeBank * PADS_PER_BANK
        for (i in 0 until PADS_PER_BANK) {
            if (quickPadRects[i].contains(x, y)) {
                val padIdx = baseOffset + i
                if (assigningPadMode) {
                    quickPadRoots[padIdx] = activeRootIdx
                    quickPadTypes[padIdx] = activeTypeIdx
                    assigningPadMode = false
                    saveQuickPads()
                    haptics.heavyAction(this)
                } else {
                    haptics.chordPress(this)
                    activeRootIdx = quickPadRoots[padIdx]
                    activeTypeIdx = quickPadTypes[padIdx]
                    lastManualRootIdx = activeRootIdx
                    lastManualTypeIdx = activeTypeIdx
                    pointerRole[pid] = 2
                    activeMatrixPointers++
                    synth.chordGateActive = true
                    recalculateChordAudio(triggerPad = true)
                    saveSynthPrefs()
                }
                invalidate()
                return
            }
        }

        // 4. Check Chord Matrix Buttons
        if (matrixAreaRect.contains(x, y)) {
            val hit = findChordButtonAt(x, y)
            if (hit != -1) {
                haptics.chordPress(this)
                pointerRole[pid] = 2
                activeMatrixPointers++
                activeRootIdx = hit % MusicTheory.NUM_ROOTS
                activeTypeIdx = hit / MusicTheory.NUM_ROOTS
                lastManualRootIdx = activeRootIdx
                lastManualTypeIdx = activeTypeIdx
                synth.chordGateActive = true
                recalculateChordAudio(triggerPad = true)
                saveSynthPrefs()
            }
        }
    }

    private fun handleSequencerModalTouch(x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()

        // Close button or tap outside modal
        if (seqCloseBtnRect.contains(x, y) || !seqModalRect.contains(x, y)) {
            showSequencerModal = false
            saveSequencerState()
            haptics.buttonTap(this)
            invalidate()
            return
        }

        // Play / Pause sequencer loop
        if (seqPlayBtnRect.contains(x, y)) {
            haptics.heavyAction(this)
            if (sequencer.isPlaying) {
                sequencer.stop()
                if (!chordHoldLatch) {
                    synth.chordGateActive = false
                    midi.updateChordNotes(padVoicingMidi, activePadVoiceCount, false)
                }
            } else {
                arpMode = 0
                autoStrumActive = false
                sequencer.start(now)
            }
            postInvalidateOnAnimation()
            return
        }

        // Toggle 4 vs 8 steps
        if (seqLenBtnRect.contains(x, y)) {
            sequencer.stepCount = if (sequencer.stepCount == 4) 8 else 4
            saveSequencerState()
            haptics.buttonTap(this)
            invalidate()
            return
        }

        // Import chords from active Memory Bank (B1..B4)
        if (seqImportBankRect.contains(x, y)) {
            sequencer.importFromBank(quickPadRoots, quickPadTypes, activeBank * PADS_PER_BANK)
            saveSequencerState()
            haptics.heavyAction(this)
            val sel = sequencer.steps[sequencer.selectedStep]
            applySequencerChord(sel.rootIdx, sel.typeIdx, sel.strumPattern != ChordStrumSequencer.STRUM_MUTE)
            invalidate()
            return
        }

        // BPM - / +
        if (seqBpmMinusRect.contains(x, y)) {
            synth.rhythmBpm = (synth.rhythmBpm - 4f).coerceIn(70f, 160f)
            midi.setMidiClockState(synth.rhythmPatternIndex > 0, synth.rhythmBpm)
            saveSynthPrefs()
            haptics.buttonTap(this)
            invalidate()
            return
        }
        if (seqBpmPlusRect.contains(x, y)) {
            synth.rhythmBpm = (synth.rhythmBpm + 4f).coerceIn(70f, 160f)
            midi.setMidiClockState(synth.rhythmPatternIndex > 0, synth.rhythmBpm)
            saveSynthPrefs()
            haptics.buttonTap(this)
            invalidate()
            return
        }

        // Step cards (1..8)
        for (i in 0 until ChordStrumSequencer.MAX_STEPS) {
            if (seqStepRects[i].contains(x, y)) {
                sequencer.selectedStep = i
                if (i >= sequencer.stepCount) {
                    sequencer.stepCount = 8
                    saveSequencerState()
                }
                haptics.chordPress(this)
                if (!sequencer.isPlaying) {
                    val st = sequencer.steps[i]
                    applySequencerChord(st.rootIdx, st.typeIdx, st.strumPattern != ChordStrumSequencer.STRUM_MUTE)
                }
                invalidate()
                return
            }
        }

        // Selected Step Editor controls
        val selIdx = sequencer.selectedStep
        when {
            seqRootPrevRect.contains(x, y) -> {
                sequencer.cycleStepRoot(selIdx, -1)
                saveSequencerState()
                haptics.buttonTap(this)
                if (!sequencer.isPlaying) {
                    val st = sequencer.steps[selIdx]
                    applySequencerChord(st.rootIdx, st.typeIdx, st.strumPattern != ChordStrumSequencer.STRUM_MUTE)
                }
                invalidate()
            }
            seqRootNextRect.contains(x, y) -> {
                sequencer.cycleStepRoot(selIdx, +1)
                saveSequencerState()
                haptics.buttonTap(this)
                if (!sequencer.isPlaying) {
                    val st = sequencer.steps[selIdx]
                    applySequencerChord(st.rootIdx, st.typeIdx, st.strumPattern != ChordStrumSequencer.STRUM_MUTE)
                }
                invalidate()
            }
            seqTypeBtnRect.contains(x, y) -> {
                sequencer.cycleStepType(selIdx, +1)
                saveSequencerState()
                haptics.buttonTap(this)
                if (!sequencer.isPlaying) {
                    val st = sequencer.steps[selIdx]
                    applySequencerChord(st.rootIdx, st.typeIdx, st.strumPattern != ChordStrumSequencer.STRUM_MUTE)
                }
                invalidate()
            }
            seqUseCurrentRect.contains(x, y) -> {
                sequencer.setStepChord(selIdx, lastManualRootIdx, lastManualTypeIdx)
                saveSequencerState()
                haptics.chordPress(this)
                if (!sequencer.isPlaying) {
                    val st = sequencer.steps[selIdx]
                    applySequencerChord(st.rootIdx, st.typeIdx, st.strumPattern != ChordStrumSequencer.STRUM_MUTE)
                }
                invalidate()
            }
            seqStrumBtnRect.contains(x, y) -> {
                sequencer.cycleStepStrum(selIdx)
                saveSequencerState()
                haptics.buttonTap(this)
                if (!sequencer.isPlaying) {
                    val st = sequencer.steps[selIdx]
                    applySequencerChord(st.rootIdx, st.typeIdx, st.strumPattern != ChordStrumSequencer.STRUM_MUTE)
                    sequencer.triggerStepPreview(selIdx, now)
                }
                postInvalidateOnAnimation()
            }
            seqBeatsBtnRect.contains(x, y) -> {
                sequencer.cycleStepBeats(selIdx)
                saveSequencerState()
                haptics.buttonTap(this)
                invalidate()
            }
            seqGlobalStyleRect.contains(x, y) -> {
                sequencer.cycleGlobalStrumStyle()
                saveSequencerState()
                haptics.heavyAction(this)
                if (!sequencer.isPlaying) {
                    val st = sequencer.steps[selIdx]
                    applySequencerChord(st.rootIdx, st.typeIdx, st.strumPattern != ChordStrumSequencer.STRUM_MUTE)
                    sequencer.triggerStepPreview(selIdx, now)
                }
                postInvalidateOnAnimation()
            }
            seqPreviewStepRect.contains(x, y) -> {
                haptics.chordPress(this)
                val st = sequencer.steps[selIdx]
                applySequencerChord(st.rootIdx, st.typeIdx, st.strumPattern != ChordStrumSequencer.STRUM_MUTE)
                sequencer.triggerStepPreview(selIdx, now)
                postInvalidateOnAnimation()
            }
        }
    }

    private fun handleMidiTabTap(x: Float, y: Float) {
        when {
            btnBleMidiToggleRect.contains(x, y) -> {
                haptics.buttonTap(this); onRequestToggleBleMidi(); invalidate()
            }
            btnUsbMidiScanRect.contains(x, y) -> {
                haptics.buttonTap(this); midi.rescanUsbMidiDevices(); invalidate()
            }
            btnLocalAudioToggleRect.contains(x, y) -> {
                haptics.buttonTap(this)
                localAudioEnabled = !localAudioEnabled
                onLocalAudioModeChanged(localAudioEnabled)
                saveSynthPrefs(); invalidate()
            }
            btnMidiChordsToggleRect.contains(x, y) -> {
                haptics.buttonTap(this)
                midi.sendChordsOnCh2 = !midi.sendChordsOnCh2
                midi.updateChordNotes(padVoicingMidi, activePadVoiceCount, synth.chordGateActive)
                saveSynthPrefs(); invalidate()
            }
            btnMidiStrChRect.contains(x, y) -> {
                midi.sendAllNotesOff()
                midi.stringChannel = (midi.stringChannel + 1) % 16
                saveSynthPrefs(); haptics.buttonTap(this); invalidate()
            }
            btnMidiChdChRect.contains(x, y) -> {
                midi.sendAllNotesOff()
                midi.chordChannel = (midi.chordChannel + 1) % 16
                saveSynthPrefs(); haptics.buttonTap(this); invalidate()
            }
            btnMidiClockRect.contains(x, y) -> {
                midi.midiClockEnabled = !midi.midiClockEnabled
                midi.setMidiClockState(synth.rhythmPatternIndex > 0, synth.rhythmBpm)
                saveSynthPrefs(); haptics.buttonTap(this); invalidate()
            }
            btnMidiPanicRect.contains(x, y) -> {
                midi.sendAllNotesOff(); haptics.heavyAction(this); invalidate()
            }
        }
    }

    private fun handleProTabTap(x: Float, y: Float) {
        when {
            btnVoiceModeRect.contains(x, y) -> {
                synth.voiceMode = (synth.voiceMode + 1) % OmnichordSynthEngine.VOICE_NAMES.size
                saveSynthPrefs(); haptics.buttonTap(this); invalidate()
            }
            btnAutoBassRect.contains(x, y) -> {
                synth.autoBassEnabled = !synth.autoBassEnabled
                saveSynthPrefs(); haptics.buttonTap(this); invalidate()
            }
            btnRhythmFxRect.contains(x, y) -> {
                val nextMode = (synth.rhythmFxMode + 1) % RhythmVintageFx.MODE_NAMES.size
                synth.rhythmFxMode = nextMode
                if (nextMode != RhythmVintageFx.MODE_OFF && synth.rhythmGritAmount < 0.2f) {
                    synth.rhythmGritAmount = 0.55f
                }
                saveSynthPrefs(); haptics.buttonTap(this); invalidate()
            }
            btnAutoStrumModeRect.contains(x, y) -> {
                autoStrumMode = (autoStrumMode + 1) % autoStrumModeNames.size
                saveSynthPrefs(); haptics.buttonTap(this); invalidate()
            }
            btnArpModeRect.contains(x, y) -> {
                arpMode = (arpMode + 1) % arpModeNames.size
                arpStepIndex = 0
                arpDirection = 1
                arpNextMs = SystemClock.uptimeMillis()
                haptics.buttonTap(this)
                postInvalidateOnAnimation()
            }
            btnWavRecordRect.contains(x, y) -> {
                haptics.heavyAction(this)
                if (wavRecorder.isRecording) {
                    wavRecorder.stopRecording()
                } else {
                    wavRecorder.startRecording()
                }
                postInvalidateOnAnimation()
            }
        }
    }

    private fun handleAppTabTap(x: Float, y: Float) {
        when {
            btnThemeRect.contains(x, y) -> {
                themeIndex = (themeIndex + 1) % OmnichordTheme.ALL.size
                applyThemeColors()
                saveSynthPrefs(); haptics.buttonTap(this); invalidate()
            }
            btnHapticsToggleRect.contains(x, y) -> {
                haptics.level = (haptics.level + 1) % HapticFeedbackEngine.LEVEL_NAMES.size
                saveSynthPrefs()
                if (haptics.level != HapticFeedbackEngine.LEVEL_OFF) {
                    haptics.chordPress(this) // Immediate tactile preview of selected intensity
                }
                invalidate()
            }
            btnCheckUpdateRect.contains(x, y) -> {
                haptics.buttonTap(this)
                onRequestCheckUpdate()
                invalidate()
            }
            btnDownloadUpdateRect.contains(x, y) -> {
                haptics.heavyAction(this)
                onRequestOpenUpdateUrl(updateChecker.getActionDownloadUrl())
            }
        }
    }

    private fun handlePointerMove(pid: Int, x: Float, y: Float) {
        when (pointerRole[pid]) {
            1 -> { // STRUMMING SONIC STRINGS + HORIZONTAL PITCH BEND
                if (!strumSurfaceRect.contains(x, y) && (x < strumHousingRect.left - 24f * dp || x > strumHousingRect.right + 24f * dp)) {
                    return
                }
                // Horizontal Pitch Bend (±2 semitones) with 12% center deadzone
                val halfSpan = (strumSurfaceRect.width() * 0.42f).coerceAtLeast(36f * dp)
                val rawNorm = ((x - pointerDownX[pid]) / halfSpan).coerceIn(-1f, 1f)
                val bendNorm = when {
                    abs(rawNorm) < 0.12f -> 0f
                    rawNorm > 0f -> (rawNorm - 0.12f) / 0.88f
                    else -> (rawNorm + 0.12f) / 0.88f
                }
                if (abs(bendNorm - currentPitchBendNorm) > 0.02f) {
                    currentPitchBendNorm = bendNorm
                    synth.pitchBendSemitones = bendNorm * 2.0f
                    midi.sendPitchBend(bendNorm)
                    postInvalidateOnAnimation()
                }

                val currentStr = stringIndexAtY(y)
                val prevStr = pointerLastString[pid]
                val now = SystemClock.uptimeMillis()
                val dtMs = (now - pointerLastTime[pid]).coerceAtLeast(1L)
                val dyDp = abs(y - pointerLastY[pid]) / dp

                val speedDpPerMs = dyDp / dtMs
                val velocity = (0.55f + speedDpPerMs * 0.35f).coerceIn(0.45f, 1.0f)

                if (currentStr != prevStr && prevStr in 0 until MusicTheory.NUM_STRINGS) {
                    val step = if (currentStr > prevStr) 1 else -1
                    var s = prevStr + step
                    while (true) {
                        triggerSonicString(s, velocity)
                        if (s == currentStr) break
                        s += step
                    }
                    pointerLastString[pid] = currentStr
                    pointerLastY[pid] = y
                    pointerLastTime[pid] = now
                }
            }

            2 -> { // SLIDING ACROSS CHORD MATRIX OR QUICK MEMORY PADS
                if (matrixAreaRect.contains(x, y)) {
                    val hit = findChordButtonAt(x, y)
                    if (hit != -1) {
                        val newRoot = hit % MusicTheory.NUM_ROOTS
                        val newType = hit / MusicTheory.NUM_ROOTS
                        if (newRoot != activeRootIdx || newType != activeTypeIdx) {
                            activeRootIdx = newRoot
                            activeTypeIdx = newType
                            haptics.chordPress(this)
                            recalculateChordAudio(triggerPad = true)
                        }
                    }
                } else if (quickPadsBarRect.contains(x, y) && !assigningPadMode) {
                    val baseOffset = activeBank * PADS_PER_BANK
                    for (i in 0 until PADS_PER_BANK) {
                        if (quickPadRects[i].contains(x, y)) {
                            val padIdx = baseOffset + i
                            val newRoot = quickPadRoots[padIdx]
                            val newType = quickPadTypes[padIdx]
                            if (newRoot != activeRootIdx || newType != activeTypeIdx) {
                                activeRootIdx = newRoot
                                activeTypeIdx = newType
                                haptics.chordPress(this)
                                recalculateChordAudio(triggerPad = true)
                            }
                            break
                        }
                    }
                }
            }

            3 -> { // ADJUSTING SYNTH SLIDER
                val s = pointerActiveSlider[pid]
                if (s in sliderRects.indices) {
                    updateSliderValue(s, x)
                }
            }
        }
    }

    private fun handlePointerUp(pid: Int) {
        if (pid !in 0 until maxPointers) return
        when (pointerRole[pid]) {
            1 -> {
                activeStrumPointers = max(0, activeStrumPointers - 1)
                if (activeStrumPointers == 0) {
                    resetPitchBendIfActive()
                }
            }
            2 -> {
                activeMatrixPointers = max(0, activeMatrixPointers - 1)
                if (!chordHoldLatch && activeMatrixPointers == 0) {
                    synth.chordGateActive = false
                    midi.updateChordNotes(padVoicingMidi, activePadVoiceCount, false)
                    invalidate()
                }
            }
        }
        pointerRole[pid] = 0
        pointerLastString[pid] = -1
        pointerActiveSlider[pid] = -1
    }

    private fun stringIndexAtY(y: Float): Int {
        val relY = (y - strumSurfaceRect.top).coerceIn(0f, strumSurfaceRect.height() - 0.1f)
        val visualRow = ((relY / strumSurfaceRect.height()) * MusicTheory.NUM_STRINGS).toInt()
            .coerceIn(0, MusicTheory.NUM_STRINGS - 1)
        return (MusicTheory.NUM_STRINGS - 1) - visualRow
    }

    private fun findChordButtonAt(x: Float, y: Float): Int {
        val visibleRows = if (showExtendedChords) 8 else 4
        val maxIdx = visibleRows * MusicTheory.NUM_ROOTS
        for (i in 0 until maxIdx) {
            if (chordBtnRects[i].contains(x, y)) {
                return i
            }
        }
        return -1
    }

    private fun updateSliderValue(sliderIdx: Int, x: Float) {
        val rect = sliderRects[sliderIdx]
        val norm = ((x - rect.left) / rect.width()).coerceIn(0f, 1f)
        when (sliderIdx) {
            0 -> synth.harpVolume = norm
            1 -> {
                synth.sustainSeconds = 0.15f + norm * 3.65f
                midi.sendControlChange(MidiOutputEngine.CC_SUSTAIN, norm)
            }
            2 -> {
                synth.toneCutoffNorm = norm
                midi.sendControlChange(MidiOutputEngine.CC_TONE_BRIGHTNESS, norm)
            }
            3 -> synth.chorusMix = norm
            4 -> synth.reverbMix = norm
            5 -> synth.chordVolume = norm
            6 -> synth.rhythmVolume = norm
            7 -> {
                synth.rhythmGritAmount = norm
                if (norm > 0.04f && synth.rhythmFxMode == RhythmVintageFx.MODE_OFF) {
                    synth.rhythmFxMode = RhythmVintageFx.MODE_BITCRUSH
                }
            }
            8 -> {
                synth.rhythmBpm = (70f + norm * 90f)
                midi.setMidiClockState(synth.rhythmPatternIndex > 0, synth.rhythmBpm)
            }
            9 -> {
                val newOct = (2 + (norm * 2.99f).toInt()).coerceIn(2, 4)
                if (newOct != baseOctave) {
                    baseOctave = newOct
                    recalculateChordAudio(triggerPad = false)
                }
            }
            10 -> {
                val newTrans = (-6 + (norm * 12.99f).toInt()).coerceIn(-6, 6)
                if (newTrans != transposeSemitones) {
                    transposeSemitones = newTrans
                    recalculateChordAudio(triggerPad = false)
                }
            }
            11 -> synth.masterVolume = (0.10f + norm * 0.90f).coerceIn(0.10f, 1.0f)
        }
        invalidate()
    }
}
