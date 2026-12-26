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
 * Lightweight, low-latency MIDI Output Engine for Android supporting:
 * 1. Bluetooth Low Energy MIDI Peripheral (Official MMA BLE MIDI 1.0 GATT Server)
 * 2. Native USB MIDI Output (android.media.midi.MidiManager, API 23+)
 *
 * Uses a single HandlerThread and pre-allocated byte packets for zero-GC operation
 * during fast Sonic Strings glissandos.
 */
class MidiOutputEngine(
    private val context: Context,
    private val onStatusChanged: () -> Unit
) {

    companion object {
        // Official MIDI over Bluetooth Low Energy (BLE-MIDI 1.0) UUIDs
        val MIDI_SERVICE_UUID: UUID = UUID.fromString("03B80E5A-EDE8-4B33-A751-6CE34EC4C700")
        val MIDI_CHAR_UUID: UUID = UUID.fromString("7772E5DB-3868-4112-A1A9-F2669D106BF3")
        val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805F9B34FB")

        private const val CH_STRINGS = 0 // MIDI Channel 1 (0-indexed)
        private const val CH_CHORDS = 1  // MIDI Channel 2 (0-indexed)

        private const val MSG_PLUCK_STRING = 1
        private const val MSG_UPDATE_CHORD = 2
        private const val MSG_ALL_NOTES_OFF = 3
        private const val MSG_STRING_NOTE_OFF_BASE = 100 // 100..115 for strings 0..15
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
    @Volatile var sendChordsOnCh2: Boolean = true

    val bleConnectedCount: Int
        get() = connectedBleDevices.size

    val usbConnectedCount: Int
        get() = usbOutputPorts.size

    val isAnyMidiActive: Boolean
        get() = bleEnabled || usbOutputPorts.isNotEmpty()

    val isAnyMidiConnected: Boolean
        get() = connectedBleDevices.isNotEmpty() || usbOutputPorts.isNotEmpty()

    // Background MIDI thread (serializes BLE GATT notifications & USB I/O without blocking UI)
    private val midiThread = HandlerThread("OmniMidiOut").apply { start() }
    private val midiHandler: Handler

    // Pre-allocated packets (accessed strictly on midiThread)
    private val blePacket = ByteArray(5)
    private val usbPacket = ByteArray(3)

    // Active MIDI note tracking (accessed strictly on midiThread)
    private val activeStringNotes = IntArray(MusicTheory.NUM_STRINGS) { -1 }
    private val activeChordNotes = IntArray(5) { -1 }
    private var activeChordCount = 0
    private val pendingChordNotes = IntArray(5)
    private val tempChordNotes = IntArray(5)
    private var pendingChordCount = 0
    private var pendingChordGate = false
    private val chordLock = Any()

    // BLE MIDI GATT Server state
    private var bluetoothManager: BluetoothManager? = null
    private var gattServer: BluetoothGattServer? = null
    private var midiCharacteristic: BluetoothGattCharacteristic? = null
    private var advertiser: BluetoothLeAdvertiser? = null
    private val connectedBleDevices = CopyOnWriteArraySet<BluetoothDevice>()
    private val subscribedBleDevices = CopyOnWriteArraySet<BluetoothDevice>()

    // USB MIDI state (API 23+)
    private class UsbPortHolder(val device: MidiDevice, val port: MidiInputPort, val name: String)
    private val usbOutputPorts = ConcurrentHashMap<Int, UsbPortHolder>()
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
                    msg.what in MSG_STRING_NOTE_OFF_BASE until (MSG_STRING_NOTE_OFF_BASE + MusicTheory.NUM_STRINGS) -> {
                        val sIdx = msg.what - MSG_STRING_NOTE_OFF_BASE
                        val oldNote = activeStringNotes[sIdx]
                        if (oldNote != -1) {
                            sendRawMidi3Bytes(0x80 or CH_STRINGS, oldNote, 0)
                            activeStringNotes[sIdx] = -1
                        }
                    }
                }
            }
        }
        initUsbMidi()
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

    fun sendAllNotesOff() {
        midiHandler.sendEmptyMessage(MSG_ALL_NOTES_OFF)
    }

    // =========================================================================
    // Internal MIDI Thread Processing
    // =========================================================================

    private fun handlePluckOnMidiThread(stringIdx: Int, midiNote: Int, vel7: Int, sustainMs: Long) {
        val prevNote = activeStringNotes[stringIdx]
        if (prevNote != -1) {
            sendRawMidi3Bytes(0x80 or CH_STRINGS, prevNote, 0)
        }
        sendRawMidi3Bytes(0x90 or CH_STRINGS, midiNote, vel7)
        activeStringNotes[stringIdx] = midiNote

        val offWhat = MSG_STRING_NOTE_OFF_BASE + stringIdx
        midiHandler.removeMessages(offWhat)
        midiHandler.sendEmptyMessageDelayed(offWhat, sustainMs)

        lastMidiActivityText = "CH1 ${MusicTheory.MIDI_NOTE_LABELS[midiNote]} vel $vel7"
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
        for (i in 0 until nextCount) {
            val note = nextNotes[i].coerceIn(0, 127)
            val vel = if (i == 0) 84 else 72 // Slightly stronger root bass
            sendRawMidi3Bytes(0x90 or CH_CHORDS, note, vel)
            activeChordNotes[i] = note
        }
        activeChordCount = nextCount
        if (nextCount > 0) {
            lastMidiActivityText = "CH2 Acorde (${MusicTheory.MIDI_NOTE_LABELS[nextNotes[0]]})"
        }
    }

    private fun releaseActiveChordNotes() {
        for (i in 0 until activeChordCount) {
            val n = activeChordNotes[i]
            if (n != -1) {
                sendRawMidi3Bytes(0x80 or CH_CHORDS, n, 0)
                activeChordNotes[i] = -1
            }
        }
        activeChordCount = 0
    }

    private fun handleAllNotesOffOnMidiThread() {
        for (s in 0 until MusicTheory.NUM_STRINGS) {
            midiHandler.removeMessages(MSG_STRING_NOTE_OFF_BASE + s)
            val n = activeStringNotes[s]
            if (n != -1) {
                sendRawMidi3Bytes(0x80 or CH_STRINGS, n, 0)
                activeStringNotes[s] = -1
            }
        }
        releaseActiveChordNotes()
        // CC 123 = All Notes Off on Ch 1 & Ch 2
        sendRawMidi3Bytes(0xB0 or CH_STRINGS, 123, 0)
        sendRawMidi3Bytes(0xB0 or CH_CHORDS, 123, 0)
        lastMidiActivityText = "MIDI Panic (All Notes Off)"
        onStatusChanged()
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
    // Native Android USB MIDI Output (API 23+)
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
                val removed = usbOutputPorts.remove(device.id)
                if (removed != null) {
                    closeUsbPortQuietly(removed)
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
        if (info.inputPortCount <= 0) return
        if (usbOutputPorts.containsKey(info.id)) return

        val mm = midiManager ?: return
        val devName = info.properties.getString(MidiDeviceInfo.PROPERTY_NAME)
            ?: info.properties.getString(MidiDeviceInfo.PROPERTY_PRODUCT)
            ?: "Puerto USB MIDI"

        mm.openDevice(info, { device ->
            if (device != null) {
                val inputPort = device.openInputPort(0)
                if (inputPort != null) {
                    usbOutputPorts[info.id] = UsbPortHolder(device, inputPort, devName)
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
        val count = usbOutputPorts.size
        usbStatusDetail = if (count > 0) {
            val name = usbOutputPorts.values.firstOrNull()?.name ?: "USB MIDI"
            "USB CONECTADO ($name)"
        } else {
            "USB MIDI: conecta cable en modo MIDI"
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

        for (holder in usbOutputPorts.values) {
            closeUsbPortQuietly(holder)
        }
        usbOutputPorts.clear()

        midiThread.quitSafely()
    }
}
