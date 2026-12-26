package com.omnilab.touch.midi

import android.Manifest
import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.content.Context
import android.content.pm.PackageManager
import android.media.midi.MidiDevice
import android.media.midi.MidiDeviceInfo
import android.media.midi.MidiInputPort
import android.media.midi.MidiManager
import android.media.midi.MidiOutputPort
import android.media.midi.MidiReceiver
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Message
import android.os.ParcelUuid
import android.os.SystemClock
import com.omnilab.touch.audio.MusicTheory
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Lightweight, low-latency Bidirectional MIDI Engine for Android supporting:
 * 1. Bluetooth Low Energy MIDI Peripheral (Official MMA BLE MIDI 1.0 GATT Server — TX & RX)
 * 2. Native USB MIDI Output & Input (android.media.midi.MidiManager, API 23+)
 * 3. Configurable channels (CH 1-16), MIDI CC (Tone/Sustain), 14-bit Pitch Bend & MIDI Clock (24 PPQN)
 *
 * Uses a single HandlerThread and pre-allocated byte packets for zero-GC operation
 * during fast Sonic Strings glissandos.
 */
class MidiOutputEngine(
    private val context: Context,
    private val onStatusChanged: () -> Unit,
    private val onExternalChordDetected: ((rootIdx: Int, typeIdx: Int) -> Unit)? = null
) {

    companion object {
        // Official MIDI over Bluetooth Low Energy (BLE-MIDI 1.0) UUIDs
        val MIDI_SERVICE_UUID: UUID = UUID.fromString("03B80E5A-EDE8-4B33-A751-6CE34EC4C700")
        val MIDI_CHAR_UUID: UUID = UUID.fromString("7772E5DB-3868-4112-A1A9-F2669D106BF3")
        val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805F9B34FB")

        const val CC_SUSTAIN = 64
        const val CC_TONE_BRIGHTNESS = 74
        const val CC_ALL_NOTES_OFF = 123

        private const val MSG_PLUCK_STRING = 1
        private const val MSG_UPDATE_CHORD = 2
        private const val MSG_ALL_NOTES_OFF = 3
        private const val MSG_SEND_CC = 4
        private const val MSG_SEND_PITCH_BEND = 5
        private const val MSG_CLOCK_TICK = 6
        private const val MSG_CLOCK_CONTROL = 7
        private const val MSG_STRING_NOTE_OFF_BASE = 100 // 100..115 for strings 0..15

        /**
         * Encodes normalized pitch bend (-1.0..+1.0) into standard 14-bit MIDI value (0..16383, center 8192).
         */
        fun encodePitchBend14Bit(norm: Float): Int {
            val clamped = norm.coerceIn(-1f, 1f)
            return (8192 + (clamped * 8191f).toInt()).coerceIn(0, 16383)
        }

        /**
         * Parses incoming BLE MIDI 1.0 packet bytes and invokes [onMidi3Bytes] for each 3-byte channel voice message.
         * Pure Kotlin, zero allocations, directly JVM unit-testable.
         */
        fun parseBleMidiPacket(
            packet: ByteArray,
            onMidi3Bytes: (status: Int, data1: Int, data2: Int) -> Unit
        ) {
            if (packet.size < 3) return
            // Byte 0 is BLE-MIDI header (high bit set); messages are preceded by timestamp bytes (high bit set)
            var i = 1
            var runningStatus = 0
            while (i < packet.size) {
                val b = packet[i].toInt() and 0xFF
                if ((b and 0x80) != 0) {
                    // Timestamp byte; check if next byte is a MIDI status byte (>= 0x80)
                    i++
                    if (i >= packet.size) break
                    val next = packet[i].toInt() and 0xFF
                    if ((next and 0x80) != 0) {
                        if (next >= 0xF8) {
                            // System real-time 1-byte message, skip
                            i++
                            continue
                        }
                        runningStatus = next
                        i++
                    }
                }

                if (runningStatus == 0) {
                    i++
                    continue
                }

                val cmd = runningStatus and 0xF0
                if (cmd == 0xC0 || cmd == 0xD0) {
                    // 2-byte message (Program Change / Channel Pressure)
                    if (i < packet.size) i++
                } else if (cmd == 0x80 || cmd == 0x90 || cmd == 0xA0 || cmd == 0xB0 || cmd == 0xE0) {
                    if (i + 1 >= packet.size) break
                    val d1 = packet[i].toInt() and 0x7F
                    val d2 = packet[i + 1].toInt() and 0x7F
                    onMidi3Bytes(runningStatus, d1, d2)
                    i += 2
                } else {
                    i++
                }
            }
        }
    }

    // Public observable status
    @Volatile var bleEnabled: Boolean = false
        private set
    @Volatile var bleAdvertising: Boolean = false
        private set
    @Volatile var bleStatusDetail: String = "BLE MIDI apagado"
        private set
    @Volatile var usbStatusDetail: String = "USB MIDI: esperando cable"
        private set
    @Volatile var lastMidiActivityText: String = "Sin actividad MIDI"
        private set
    @Volatile var lastActivityTimestampMs: Long = 0L
        private set
    @Volatile var sendChordsOnCh2: Boolean = true
    @Volatile var stringChannel: Int = 0 // 0..15 -> CH 1..16
    @Volatile var chordChannel: Int = 1  // 0..15 -> CH 1..16
    @Volatile var midiClockEnabled: Boolean = false
    @Volatile private var clockRunning: Boolean = false
    @Volatile private var clockBpm: Float = 112f

    val bleConnectedCount: Int
        get() = connectedBleDevices.size

    val usbConnectedCount: Int
        get() = usbOutputPorts.size

    val usbInputCount: Int
        get() = usbInputPorts.size

    val isAnyMidiActive: Boolean
        get() = bleEnabled || usbOutputPorts.isNotEmpty() || usbInputPorts.isNotEmpty()

    val isAnyMidiConnected: Boolean
        get() = connectedBleDevices.isNotEmpty() || usbOutputPorts.isNotEmpty()

    // Background MIDI thread (serializes BLE GATT notifications & USB I/O without blocking UI)
    private val midiThread = HandlerThread("OmniMidiOut").apply { start() }
    private val midiHandler: Handler

    // Pre-allocated packets (accessed strictly on midiThread)
    private val blePacket = ByteArray(5)
    private val bleRealtimePacket = ByteArray(3)
    private val usbPacket = ByteArray(3)
    private val usbRealtimePacket = ByteArray(1)

    // Active MIDI note tracking (accessed strictly on midiThread)
    private val activeStringNotes = IntArray(MusicTheory.NUM_STRINGS) { -1 }
    private val activeChordNotes = IntArray(5) { -1 }
    private var activeChordCount = 0
    private val pendingChordNotes = IntArray(5)
    private val tempChordNotes = IntArray(5)
    private var pendingChordCount = 0
    private var pendingChordGate = false
    private val chordLock = Any()

    // External MIDI keyboard chord input tracking
    private val externalHeldNotes = BooleanArray(128)
    private val externalNotesLock = Any()

    // BLE MIDI GATT Server state
    private var bluetoothManager: BluetoothManager? = null
    private var gattServer: BluetoothGattServer? = null
    private var midiCharacteristic: BluetoothGattCharacteristic? = null
    private var advertiser: BluetoothLeAdvertiser? = null
    private val connectedBleDevices = CopyOnWriteArraySet<BluetoothDevice>()
    private val subscribedBleDevices = CopyOnWriteArraySet<BluetoothDevice>()

    // USB MIDI state (API 23+)
    private class UsbPortHolder(val device: MidiDevice, val port: MidiInputPort, val name: String)
    private class UsbInputHolder(val device: MidiDevice, val port: MidiOutputPort, val receiver: MidiReceiver, val name: String)
    private val usbOutputPorts = ConcurrentHashMap<Int, UsbPortHolder>()
    private val usbInputPorts = ConcurrentHashMap<Int, UsbInputHolder>()
    private var midiManager: MidiManager? = null
    private var usbCallbackRegistered = false
    private var usbDeviceCallback: MidiManager.DeviceCallback? = null

    init {
        midiHandler = object : Handler(midiThread.looper) {
            override fun handleMessage(msg: Message) {
                when {
                    msg.what == MSG_PLUCK_STRING -> {
                        val stringIdx = msg.arg1 and 0xFF
                        val midiNote = (msg.arg1 ushr 8) and 0x7F
                        val vel7 = (msg.arg1 ushr 16) and 0x7F
                        val sustainMs = msg.arg2.toLong().coerceIn(120L, 4500L)
                        handlePluckOnMidiThread(stringIdx, midiNote, vel7, sustainMs)
                    }
                    msg.what == MSG_UPDATE_CHORD -> {
                        handleChordUpdateOnMidiThread()
                    }
                    msg.what == MSG_ALL_NOTES_OFF -> {
                        handleAllNotesOffOnMidiThread()
                    }
                    msg.what == MSG_SEND_CC -> {
                        val ch = stringChannel.coerceIn(0, 15)
                        sendRawMidi3Bytes(0xB0 or ch, msg.arg1 and 0x7F, msg.arg2 and 0x7F)
                        markActivity()
                    }
                    msg.what == MSG_SEND_PITCH_BEND -> {
                        val ch = stringChannel.coerceIn(0, 15)
                        val val14 = msg.arg1.coerceIn(0, 16383)
                        sendRawMidi3Bytes(0xE0 or ch, val14 and 0x7F, (val14 ushr 7) and 0x7F)
                        markActivity()
                    }
                    msg.what == MSG_CLOCK_CONTROL -> {
                        val start = msg.arg1 != 0
                        removeMessages(MSG_CLOCK_TICK)
                        if (start && midiClockEnabled && isAnyMidiConnected) {
                            sendRawMidi1Byte(0xFA) // MIDI Start
                            scheduleNextClockTick()
                        } else if (!start && isAnyMidiConnected) {
                            sendRawMidi1Byte(0xFC) // MIDI Stop
                        }
                    }
                    msg.what == MSG_CLOCK_TICK -> {
                        if (clockRunning && midiClockEnabled && isAnyMidiConnected) {
                            sendRawMidi1Byte(0xF8) // MIDI Timing Clock (24 PPQN)
                            scheduleNextClockTick()
                        }
                    }
                    msg.what in MSG_STRING_NOTE_OFF_BASE until (MSG_STRING_NOTE_OFF_BASE + MusicTheory.NUM_STRINGS) -> {
                        val sIdx = msg.what - MSG_STRING_NOTE_OFF_BASE
                        val oldNote = activeStringNotes[sIdx]
                        if (oldNote != -1) {
                            sendRawMidi3Bytes(0x80 or stringChannel.coerceIn(0, 15), oldNote, 0)
                            activeStringNotes[sIdx] = -1
                        }
                    }
                }
            }
        }
        initUsbMidi()
    }

    private fun markActivity() {
        lastActivityTimestampMs = SystemClock.uptimeMillis()
    }

    // =========================================================================
    // Public Musical MIDI Trigger API (Lock-free / Zero-GC from UI thread)
    // =========================================================================

    fun sendStringPluck(stringIdx: Int, midiNote: Int, velocity: Float, sustainSeconds: Float) {
        if (!isAnyMidiConnected) return
        if (stringIdx !in 0 until MusicTheory.NUM_STRINGS) return
        val vel7 = (velocity * 127f).toInt().coerceIn(1, 127)
        val note7 = midiNote.coerceIn(0, 127)
        val sustainMs = (sustainSeconds * 1000f).toInt().coerceIn(120, 4500)

        val packed = (stringIdx and 0xFF) or ((note7 and 0x7F) shl 8) or ((vel7 and 0x7F) shl 16)
        midiHandler.obtainMessage(MSG_PLUCK_STRING, packed, sustainMs).sendToTarget()
    }

    fun updateChordNotes(midiNotes: IntArray, voiceCount: Int, gateActive: Boolean) {
        if (!isAnyMidiConnected && activeChordCount == 0) return
        synchronized(chordLock) {
            val count = voiceCount.coerceIn(0, 5)
            for (i in 0 until count) {
                pendingChordNotes[i] = midiNotes[i]
            }
            pendingChordCount = count
            pendingChordGate = gateActive
        }
        midiHandler.removeMessages(MSG_UPDATE_CHORD)
        midiHandler.sendEmptyMessage(MSG_UPDATE_CHORD)
    }

    fun sendControlChange(cc: Int, valueNorm: Float) {
        if (!isAnyMidiConnected) return
        val v7 = (valueNorm.coerceIn(0f, 1f) * 127f).toInt().coerceIn(0, 127)
        midiHandler.obtainMessage(MSG_SEND_CC, cc and 0x7F, v7).sendToTarget()
    }

    fun sendPitchBend(bendNorm: Float) {
        if (!isAnyMidiConnected) return
        val val14 = encodePitchBend14Bit(bendNorm)
        midiHandler.removeMessages(MSG_SEND_PITCH_BEND)
        midiHandler.obtainMessage(MSG_SEND_PITCH_BEND, val14, 0).sendToTarget()
    }

    fun setMidiClockState(running: Boolean, bpm: Float) {
        clockBpm = bpm.coerceIn(40f, 240f)
        val wasRunning = clockRunning
        clockRunning = running && midiClockEnabled
        if (clockRunning != wasRunning) {
            midiHandler.obtainMessage(MSG_CLOCK_CONTROL, if (clockRunning) 1 else 0, 0).sendToTarget()
        }
    }

    fun sendAllNotesOff() {
        clockRunning = false
        midiHandler.removeMessages(MSG_CLOCK_TICK)
        midiHandler.sendEmptyMessage(MSG_ALL_NOTES_OFF)
    }

    // =========================================================================
    // Internal MIDI Thread Processing
    // =========================================================================

    private fun scheduleNextClockTick() {
        val intervalMs = (60_000f / (clockBpm.coerceIn(40f, 240f) * 24f)).toLong().coerceAtLeast(8L)
        midiHandler.sendEmptyMessageDelayed(MSG_CLOCK_TICK, intervalMs)
    }

    private fun handlePluckOnMidiThread(stringIdx: Int, midiNote: Int, vel7: Int, sustainMs: Long) {
        val ch = stringChannel.coerceIn(0, 15)
        val prevNote = activeStringNotes[stringIdx]
        if (prevNote != -1) {
            sendRawMidi3Bytes(0x80 or ch, prevNote, 0)
        }
        sendRawMidi3Bytes(0x90 or ch, midiNote, vel7)
        activeStringNotes[stringIdx] = midiNote
        markActivity()

        val offWhat = MSG_STRING_NOTE_OFF_BASE + stringIdx
        midiHandler.removeMessages(offWhat)
        midiHandler.sendEmptyMessageDelayed(offWhat, sustainMs)

        lastMidiActivityText = "CH${ch + 1} ${MusicTheory.MIDI_NOTE_LABELS[midiNote]} v$vel7"
    }

    private fun handleChordUpdateOnMidiThread() {
        val nextNotes = tempChordNotes
        val nextCount: Int
        val nextGate: Boolean
        synchronized(chordLock) {
            nextCount = pendingChordCount
            nextGate = pendingChordGate
            for (i in 0 until nextCount) {
                nextNotes[i] = pendingChordNotes[i]
            }
        }

        val shouldSound = sendChordsOnCh2 && nextGate && isAnyMidiConnected
        if (!shouldSound) {
            releaseActiveChordNotes()
            return
        }

        // Check if chord notes are identical to currently playing notes
        if (nextCount == activeChordCount) {
            var same = true
            for (i in 0 until nextCount) {
                if (activeChordNotes[i] != nextNotes[i]) {
                    same = false
                    break
                }
            }
            if (same) return
        }

        releaseActiveChordNotes()
        val ch = chordChannel.coerceIn(0, 15)
        for (i in 0 until nextCount) {
            val note = nextNotes[i].coerceIn(0, 127)
            val vel = if (i == 0) 84 else 72 // Slightly stronger root bass
            sendRawMidi3Bytes(0x90 or ch, note, vel)
            activeChordNotes[i] = note
        }
        activeChordCount = nextCount
        markActivity()
        if (nextCount > 0) {
            lastMidiActivityText = "CH${ch + 1} Acorde (${MusicTheory.MIDI_NOTE_LABELS[nextNotes[0]]})"
        }
    }

    private fun releaseActiveChordNotes() {
        val ch = chordChannel.coerceIn(0, 15)
        for (i in 0 until activeChordCount) {
            val n = activeChordNotes[i]
            if (n != -1) {
                sendRawMidi3Bytes(0x80 or ch, n, 0)
                activeChordNotes[i] = -1
            }
        }
        activeChordCount = 0
    }

    private fun handleAllNotesOffOnMidiThread() {
        val strCh = stringChannel.coerceIn(0, 15)
        val chdCh = chordChannel.coerceIn(0, 15)
        for (s in 0 until MusicTheory.NUM_STRINGS) {
            midiHandler.removeMessages(MSG_STRING_NOTE_OFF_BASE + s)
            val n = activeStringNotes[s]
            if (n != -1) {
                sendRawMidi3Bytes(0x80 or strCh, n, 0)
                activeStringNotes[s] = -1
            }
        }
        releaseActiveChordNotes()
        // Reset Pitch Bend to center + CC 123 All Notes Off
        sendRawMidi3Bytes(0xE0 or strCh, 0x00, 0x40)
        sendRawMidi3Bytes(0xB0 or strCh, CC_ALL_NOTES_OFF, 0)
        sendRawMidi3Bytes(0xB0 or chdCh, CC_ALL_NOTES_OFF, 0)
        lastMidiActivityText = "MIDI Panic (All Notes Off)"
        markActivity()
        onStatusChanged()
    }

    private fun handleIncomingMidi3Bytes(status: Int, data1: Int, data2: Int) {
        val cmd = status and 0xF0
        val note = data1 and 0x7F
        val vel = data2 and 0x7F

        var changed = false
        synchronized(externalNotesLock) {
            when {
                cmd == 0x90 && vel > 0 -> {
                    externalHeldNotes[note] = true
                    changed = true
                }
                cmd == 0x80 || (cmd == 0x90 && vel == 0) -> {
                    externalHeldNotes[note] = false
                    changed = true
                }
            }
            if (changed) {
                val detected = MusicTheory.detectChordFromMidiNotes(externalHeldNotes)
                if (detected != -1) {
                    val rootIdx = detected ushr 4
                    val typeIdx = detected and 0x0F
                    lastMidiActivityText = "MIDI IN: ${MusicTheory.getChordSymbol(rootIdx, typeIdx)}"
                    markActivity()
                    onExternalChordDetected?.invoke(rootIdx, typeIdx)
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun sendRawMidi1Byte(status: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && usbOutputPorts.isNotEmpty()) {
            usbRealtimePacket[0] = status.toByte()
            val iterator = usbOutputPorts.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                try {
                    entry.value.port.send(usbRealtimePacket, 0, 1)
                } catch (_: IOException) {
                    closeUsbPortQuietly(entry.value)
                    iterator.remove()
                    updateUsbStatusText()
                } catch (_: Exception) {
                }
            }
        }

        val server = gattServer
        val charac = midiCharacteristic
        if (bleEnabled && server != null && charac != null && connectedBleDevices.isNotEmpty()) {
            val targets = if (subscribedBleDevices.isNotEmpty()) subscribedBleDevices else connectedBleDevices
            val ts = (SystemClock.uptimeMillis() and 0x1FFF).toInt()
            bleRealtimePacket[0] = (0x80 or ((ts ushr 7) and 0x3F)).toByte()
            bleRealtimePacket[1] = (0x80 or (ts and 0x7F)).toByte()
            bleRealtimePacket[2] = status.toByte()

            for (device in targets) {
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        server.notifyCharacteristicChanged(device, charac, false, bleRealtimePacket)
                    } else {
                        @Suppress("DEPRECATION")
                        charac.value = bleRealtimePacket
                        @Suppress("DEPRECATION")
                        server.notifyCharacteristicChanged(device, charac, false)
                    }
                } catch (_: Exception) {
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun sendRawMidi3Bytes(status: Int, data1: Int, data2: Int) {
        // 1. Send over USB MIDI (API 23+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && usbOutputPorts.isNotEmpty()) {
            usbPacket[0] = status.toByte()
            usbPacket[1] = (data1 and 0x7F).toByte()
            usbPacket[2] = (data2 and 0x7F).toByte()

            val iterator = usbOutputPorts.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                try {
                    entry.value.port.send(usbPacket, 0, 3)
                } catch (_: IOException) {
                    closeUsbPortQuietly(entry.value)
                    iterator.remove()
                    updateUsbStatusText()
                } catch (_: Exception) {
                }
            }
        }

        // 2. Send over Bluetooth LE MIDI GATT Notification
        val server = gattServer
        val charac = midiCharacteristic
        if (bleEnabled && server != null && charac != null && connectedBleDevices.isNotEmpty()) {
            val targets = if (subscribedBleDevices.isNotEmpty()) subscribedBleDevices else connectedBleDevices
            val ts = (SystemClock.uptimeMillis() and 0x1FFF).toInt()
            blePacket[0] = (0x80 or ((ts ushr 7) and 0x3F)).toByte()
            blePacket[1] = (0x80 or (ts and 0x7F)).toByte()
            blePacket[2] = status.toByte()
            blePacket[3] = (data1 and 0x7F).toByte()
            blePacket[4] = (data2 and 0x7F).toByte()

            for (device in targets) {
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        server.notifyCharacteristicChanged(device, charac, false, blePacket)
                    } else {
                        @Suppress("DEPRECATION")
                        charac.value = blePacket
                        @Suppress("DEPRECATION")
                        server.notifyCharacteristicChanged(device, charac, false)
                    }
                } catch (_: Exception) {
                }
            }
        }
    }

    // =========================================================================
    // Bluetooth Low Energy (BLE MIDI 1.0) GATT Server & Advertiser
    // =========================================================================

    fun hasBlePermissions(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) == PackageManager.PERMISSION_GRANTED &&
                context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    @SuppressLint("MissingPermission")
    fun startBleMidi(): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            bleStatusDetail = "Requiere Android 6.0+"
            onStatusChanged()
            return bleStatusDetail
        }
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)) {
            bleStatusDetail = "Sin hardware BLE"
            onStatusChanged()
            return bleStatusDetail
        }
        if (!hasBlePermissions()) {
            bleStatusDetail = "Faltan permisos Bluetooth"
            onStatusChanged()
            return bleStatusDetail
        }

        val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter: BluetoothAdapter? = btManager?.adapter
        if (adapter == null || !adapter.isEnabled) {
            bleStatusDetail = "Activa el Bluetooth primero"
            onStatusChanged()
            return bleStatusDetail
        }

        val bleAdv = adapter.bluetoothLeAdvertiser
        if (bleAdv == null || !adapter.isMultipleAdvertisementSupported) {
            bleStatusDetail = "Chip BT no soporta periférico BLE"
            onStatusChanged()
            return bleStatusDetail
        }

        stopBleMidi(silent = true)
        bluetoothManager = btManager
        advertiser = bleAdv

        val server = btManager.openGattServer(context, gattServerCallback)
        if (server == null) {
            bleStatusDetail = "No se pudo abrir GATT MIDI"
            onStatusChanged()
            return bleStatusDetail
        }

        val service = BluetoothGattService(MIDI_SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        val midiChar = BluetoothGattCharacteristic(
            MIDI_CHAR_UUID,
            BluetoothGattCharacteristic.PROPERTY_READ or
                BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE or
                BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_READ or
                BluetoothGattCharacteristic.PERMISSION_WRITE
        )
        val cccd = BluetoothGattDescriptor(
            CCCD_UUID,
            BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE
        )
        midiChar.addDescriptor(cccd)
        service.addCharacteristic(midiChar)

        gattServer = server
        midiCharacteristic = midiChar
        bleEnabled = true
        bleStatusDetail = "Iniciando BLE MIDI..."

        val added = server.addService(service)
        if (!added) {
            stopBleMidi(silent = true)
            bleStatusDetail = "Error registrando servicio MIDI"
            onStatusChanged()
            return bleStatusDetail
        }

        onStatusChanged()
        return "BLE MIDI activado"
    }

    @SuppressLint("MissingPermission")
    private fun startBleAdvertisingInternal() {
        val adv = advertiser ?: return
        if (!bleEnabled || !hasBlePermissions()) return

        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .setConnectable(true)
            .setTimeout(0)
            .build()

        // Keep Service UUID in main packet (18 bytes) and device name in scan response to stay under 31-byte BLE limit
        val advData = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .setIncludeTxPowerLevel(false)
            .addServiceUuid(ParcelUuid(MIDI_SERVICE_UUID))
            .build()

        val scanResponse = AdvertiseData.Builder()
            .setIncludeDeviceName(true)
            .build()

        try {
            adv.startAdvertising(settings, advData, scanResponse, advertiseCallback)
        } catch (_: Exception) {
            bleStatusDetail = "Error al anunciar BLE MIDI"
            bleAdvertising = false
            onStatusChanged()
        }
    }

    @SuppressLint("MissingPermission")
    fun stopBleMidi(silent: Boolean = false) {
        if (!silent && connectedBleDevices.isNotEmpty()) {
            sendAllNotesOff()
        }
        bleEnabled = false
        bleAdvertising = false
        try {
            if (hasBlePermissions()) {
                advertiser?.stopAdvertising(advertiseCallback)
            }
        } catch (_: Exception) {
        }
        try {
            gattServer?.clearServices()
            gattServer?.close()
        } catch (_: Exception) {
        }
        gattServer = null
        midiCharacteristic = null
        connectedBleDevices.clear()
        subscribedBleDevices.clear()

        if (!silent) {
            bleStatusDetail = "BLE MIDI apagado"
            onStatusChanged()
        }
    }

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
            bleAdvertising = true
            updateBleStatusText()
        }

        override fun onStartFailure(errorCode: Int) {
            bleAdvertising = false
            bleStatusDetail = "Error BLE Advertise ($errorCode)"
            onStatusChanged()
        }
    }

    @SuppressLint("MissingPermission")
    private val gattServerCallback = object : BluetoothGattServerCallback() {
        override fun onServiceAdded(status: Int, service: BluetoothGattService?) {
            if (status == BluetoothGatt.GATT_SUCCESS && service?.uuid == MIDI_SERVICE_UUID) {
                startBleAdvertisingInternal()
            } else {
                bleStatusDetail = "Error servicio GATT ($status)"
                onStatusChanged()
            }
        }

        override fun onConnectionStateChange(device: BluetoothDevice?, status: Int, newState: Int) {
            if (device == null) return
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                connectedBleDevices.add(device)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                connectedBleDevices.remove(device)
                subscribedBleDevices.remove(device)
            }
            updateBleStatusText()
        }

        override fun onCharacteristicReadRequest(
            device: BluetoothDevice?,
            requestId: Int,
            offset: Int,
            characteristic: BluetoothGattCharacteristic?
        ) {
            // BLE MIDI spec: reading the MIDI I/O characteristic responds with an empty payload
            gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, ByteArray(0))
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice?,
            requestId: Int,
            characteristic: BluetoothGattCharacteristic?,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray?
        ) {
            if (value != null && value.size >= 3) {
                parseBleMidiPacket(value) { st, d1, d2 ->
                    handleIncomingMidi3Bytes(st, d1, d2)
                }
            }
            if (responseNeeded) {
                gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
            }
        }

        override fun onDescriptorReadRequest(
            device: BluetoothDevice?,
            requestId: Int,
            offset: Int,
            descriptor: BluetoothGattDescriptor?
        ) {
            if (descriptor?.uuid == CCCD_UUID && device != null) {
                val value = if (subscribedBleDevices.contains(device)) {
                    BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                } else {
                    BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
                }
                gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, value)
            } else {
                gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_FAILURE, 0, null)
            }
        }

        override fun onDescriptorWriteRequest(
            device: BluetoothDevice?,
            requestId: Int,
            descriptor: BluetoothGattDescriptor?,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray?
        ) {
            if (descriptor?.uuid == CCCD_UUID && device != null) {
                if (value != null && value.contentEquals(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)) {
                    subscribedBleDevices.add(device)
                    connectedBleDevices.add(device)
                } else {
                    subscribedBleDevices.remove(device)
                }
                if (responseNeeded) {
                    gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
                }
                updateBleStatusText()
            } else if (responseNeeded) {
                gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_FAILURE, 0, null)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun updateBleStatusText() {
        val count = connectedBleDevices.size
        bleStatusDetail = when {
            !bleEnabled -> "BLE MIDI apagado"
            count > 0 -> {
                val firstName = try {
                    connectedBleDevices.firstOrNull()?.name ?: "DAW / PC"
                } catch (_: Exception) {
                    "DAW / PC"
                }
                "BLE CONECTADO ($firstName)"
            }
            bleAdvertising -> "BLE visible (conecta desde MIDIberry / Mac)"
            else -> "Iniciando BLE MIDI..."
        }
        onStatusChanged()
    }

    // =========================================================================
    // Native Android USB MIDI Output & Input (API 23+)
    // =========================================================================

    private fun initUsbMidi() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            usbStatusDetail = "USB MIDI requiere Android 6.0+"
            return
        }
        initUsbMidiApi23()
    }

    @TargetApi(Build.VERSION_CODES.M)
    private fun initUsbMidiApi23() {
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_MIDI)) {
            usbStatusDetail = "Dispositivo sin soporte MIDI"
            return
        }
        val mm = context.getSystemService(Context.MIDI_SERVICE) as? MidiManager ?: return
        midiManager = mm

        val cb = object : MidiManager.DeviceCallback() {
            override fun onDeviceAdded(device: MidiDeviceInfo) {
                tryOpenUsbMidiDevice(device)
            }

            override fun onDeviceRemoved(device: MidiDeviceInfo) {
                val removedOut = usbOutputPorts.remove(device.id)
                val removedIn = usbInputPorts.remove(device.id)
                if (removedIn != null) closeUsbInputQuietly(removedIn, closeDevice = removedOut == null)
                if (removedOut != null) closeUsbPortQuietly(removedOut)
                if (removedOut != null || removedIn != null) {
                    updateUsbStatusText()
                }
            }
        }
        usbDeviceCallback = cb
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                mm.registerDeviceCallback(
                    MidiManager.TRANSPORT_MIDI_BYTE_STREAM,
                    { runnable -> midiHandler.post(runnable) },
                    cb
                )
            } else {
                @Suppress("DEPRECATION")
                mm.registerDeviceCallback(cb, midiHandler)
            }
            usbCallbackRegistered = true
        } catch (_: Exception) {
        }

        rescanUsbMidiDevices()
    }

    fun rescanUsbMidiDevices() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        val mm = midiManager ?: return
        try {
            val devices: Collection<MidiDeviceInfo> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                mm.getDevicesForTransport(MidiManager.TRANSPORT_MIDI_BYTE_STREAM)
            } else {
                @Suppress("DEPRECATION")
                mm.devices.toList()
            }
            for (info in devices) {
                tryOpenUsbMidiDevice(info)
            }
            updateUsbStatusText()
        } catch (_: Exception) {
        }
    }

    @TargetApi(Build.VERSION_CODES.M)
    private fun tryOpenUsbMidiDevice(info: MidiDeviceInfo) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        val wantOut = info.inputPortCount > 0 && !usbOutputPorts.containsKey(info.id)
        val wantIn = info.outputPortCount > 0 && !usbInputPorts.containsKey(info.id)
        if (!wantOut && !wantIn) return

        val mm = midiManager ?: return
        val devName = info.properties.getString(MidiDeviceInfo.PROPERTY_NAME)
            ?: info.properties.getString(MidiDeviceInfo.PROPERTY_PRODUCT)
            ?: "Puerto USB MIDI"

        mm.openDevice(info, { device ->
            if (device != null) {
                var anyOpened = false
                if (wantOut) {
                    val inputPort = device.openInputPort(0)
                    if (inputPort != null) {
                        usbOutputPorts[info.id] = UsbPortHolder(device, inputPort, devName)
                        anyOpened = true
                    }
                }
                if (wantIn) {
                    val outputPort = device.openOutputPort(0)
                    if (outputPort != null) {
                        val receiver = object : MidiReceiver() {
                            override fun onSend(msg: ByteArray?, offset: Int, count: Int, timestamp: Long) {
                                if (msg == null || count < 3) return
                                var pos = offset
                                val end = offset + count
                                while (pos + 2 < end) {
                                    val st = msg[pos].toInt() and 0xFF
                                    val cmd = st and 0xF0
                                    if (cmd == 0x80 || cmd == 0x90) {
                                        handleIncomingMidi3Bytes(st, msg[pos + 1].toInt() and 0x7F, msg[pos + 2].toInt() and 0x7F)
                                        pos += 3
                                    } else {
                                        pos++
                                    }
                                }
                            }
                        }
                        outputPort.connect(receiver)
                        usbInputPorts[info.id] = UsbInputHolder(device, outputPort, receiver, devName)
                        anyOpened = true
                    }
                }
                if (anyOpened) {
                    updateUsbStatusText()
                } else {
                    try {
                        device.close()
                    } catch (_: Exception) {
                    }
                }
            }
        }, midiHandler)
    }

    private fun updateUsbStatusText() {
        val outCount = usbOutputPorts.size
        val inCount = usbInputPorts.size
        usbStatusDetail = when {
            outCount > 0 && inCount > 0 -> {
                val name = usbOutputPorts.values.firstOrNull()?.name ?: "USB MIDI"
                "USB IN+OUT ($name)"
            }
            outCount > 0 -> {
                val name = usbOutputPorts.values.firstOrNull()?.name ?: "USB MIDI"
                "USB OUT ($name)"
            }
            inCount > 0 -> {
                val name = usbInputPorts.values.firstOrNull()?.name ?: "Teclado USB"
                "USB IN ($name)"
            }
            else -> "USB MIDI: conecta DAW o teclado USB-OTG"
        }
        onStatusChanged()
    }

    @TargetApi(Build.VERSION_CODES.M)
    private fun closeUsbPortQuietly(holder: UsbPortHolder) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        try {
            holder.port.close()
        } catch (_: Exception) {
        }
        try {
            holder.device.close()
        } catch (_: Exception) {
        }
    }

    @TargetApi(Build.VERSION_CODES.M)
    private fun closeUsbInputQuietly(holder: UsbInputHolder, closeDevice: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        try {
            holder.port.disconnect(holder.receiver)
            holder.port.close()
        } catch (_: Exception) {
        }
        if (closeDevice) {
            try {
                holder.device.close()
            } catch (_: Exception) {
            }
        }
    }

    fun release() {
        sendAllNotesOff()
        stopBleMidi(silent = true)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && usbCallbackRegistered) {
            try {
                usbDeviceCallback?.let { midiManager?.unregisterDeviceCallback(it) }
            } catch (_: Exception) {
            }
            usbCallbackRegistered = false
        }

        for ((id, holder) in usbInputPorts) {
            closeUsbInputQuietly(holder, closeDevice = !usbOutputPorts.containsKey(id))
        }
        usbInputPorts.clear()

        for (holder in usbOutputPorts.values) {
            closeUsbPortQuietly(holder)
        }
        usbOutputPorts.clear()

        midiThread.quitSafely()
    }
}
