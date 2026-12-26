package com.omnilab.touch

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Toast
import com.omnilab.touch.audio.OmnichordSynthEngine
import com.omnilab.touch.audio.WavRecorder
import com.omnilab.touch.midi.MidiOutputEngine
import com.omnilab.touch.ui.OmnichordInstrumentView
import com.omnilab.touch.update.ApkFileProvider
import com.omnilab.touch.update.AppUpdateChecker

class MainActivity : Activity() {

    companion object {
        private const val REQ_BLE_PERMS = 1001
        private const val REQ_ENABLE_BT = 1002
    }

    private lateinit var synthEngine: OmnichordSynthEngine
    private lateinit var wavRecorder: WavRecorder
    private lateinit var midiEngine: MidiOutputEngine
    private lateinit var updateChecker: AppUpdateChecker
    private lateinit var instrumentView: OmnichordInstrumentView
    private var localAudioEnabled: Boolean = true
    private var noisyReceiverRegistered: Boolean = false
    private var pendingInstallApk: Boolean = false

    private val becomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                if (::instrumentView.isInitialized) {
                    instrumentView.stopSustainedPlayback()
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Keep screen on while playing instrument
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        synthEngine = OmnichordSynthEngine(applicationContext)
        wavRecorder = WavRecorder(
            context = applicationContext,
            sampleRate = synthEngine.sampleRate,
            blockShortsCapacity = synthEngine.framesPerBlock * 2,
            onStateChanged = { msg ->
                runOnUiThread {
                    if (::instrumentView.isInitialized) {
                        instrumentView.invalidate()
                    }
                    if (msg.startsWith("WAV guardado:") || msg.startsWith("Error")) {
                        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                    }
                }
            }
        )
        synthEngine.wavRecorder = wavRecorder

        midiEngine = MidiOutputEngine(
            context = applicationContext,
            onStatusChanged = {
                runOnUiThread {
                    if (::instrumentView.isInitialized) {
                        instrumentView.invalidate()
                    }
                }
            },
            onExternalChordDetected = { rootIdx, typeIdx ->
                runOnUiThread {
                    if (::instrumentView.isInitialized) {
                        instrumentView.applyExternalMidiChord(rootIdx, typeIdx)
                    }
                }
            }
        )
        updateChecker = AppUpdateChecker(
            context = applicationContext,
            onStatusChanged = {
                runOnUiThread {
                    if (::instrumentView.isInitialized) {
                        instrumentView.invalidate()
                    }
                }
            }
        )

        instrumentView = OmnichordInstrumentView(
            context = this,
            synth = synthEngine,
            midi = midiEngine,
            wavRecorder = wavRecorder,
            updateChecker = updateChecker,
            onToggleOrientation = { toggleScreenOrientation() },
            onRequestToggleBleMidi = { handleToggleBleMidi() },
            onLocalAudioModeChanged = { enabled -> handleLocalAudioModeChanged(enabled) },
            onRequestCheckUpdate = { updateChecker.checkForUpdates() },
            onRequestOpenUpdateUrl = { handleInAppUpdateAction() }
        )
        localAudioEnabled = instrumentView.isLocalAudioEnabled()

        setContentView(instrumentView)
        enableImmersiveFullscreen()
    }

    private fun handleInAppUpdateAction() {
        updateChecker.downloadAndInstallUpdate(
            onApkReady = {
                runOnUiThread { launchApkInstaller() }
            },
            onFallbackBrowser = { url ->
                runOnUiThread { openExternalUrl(url) }
            }
        )
    }

    private fun launchApkInstaller() {
        val apkFile = ApkFileProvider.getUpdateApkFile(applicationContext)
        if (!apkFile.exists()) {
            openExternalUrl(updateChecker.getActionDownloadUrl())
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
            pendingInstallApk = true
            Toast.makeText(
                this,
                "Activa 'Permitir desde esta fuente' y vuelve para actualizar OMNI-TOUCH MkII",
                Toast.LENGTH_LONG
            ).show()
            try {
                val permIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:$packageName")
                )
                startActivity(permIntent)
            } catch (_: Exception) {
                pendingInstallApk = false
                openExternalUrl(updateChecker.getActionDownloadUrl())
            }
            return
        }

        pendingInstallApk = false
        try {
            val apkUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                ApkFileProvider.getUpdateApkUri()
            } else {
                Uri.fromFile(apkFile)
            }
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(installIntent)
        } catch (_: Exception) {
            openExternalUrl(updateChecker.getActionDownloadUrl())
        }
    }

    private fun openExternalUrl(url: String) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(this, "No se pudo abrir el enlace de actualización", Toast.LENGTH_SHORT).show()
        }
    }

    private fun handleLocalAudioModeChanged(enabled: Boolean) {
        localAudioEnabled = enabled
        if (enabled) {
            synthEngine.start()
        } else {
            synthEngine.stop()
        }
    }

    private fun handleToggleBleMidi() {
        if (midiEngine.bleEnabled) {
            midiEngine.stopBleMidi()
            Toast.makeText(this, "BLE MIDI desactivado", Toast.LENGTH_SHORT).show()
            instrumentView.invalidate()
            return
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            Toast.makeText(this, "Bluetooth BLE MIDI requiere Android 6.0+", Toast.LENGTH_SHORT).show()
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !midiEngine.hasBlePermissions()) {
            requestPermissions(
                arrayOf(
                    Manifest.permission.BLUETOOTH_ADVERTISE,
                    Manifest.permission.BLUETOOTH_CONNECT
                ),
                REQ_BLE_PERMS
            )
            return
        }

        startBleMidiAfterPermission()
    }

    @SuppressLint("MissingPermission")
    private fun startBleMidiAfterPermission() {
        val btManager = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = btManager?.adapter
        if (adapter == null) {
            Toast.makeText(this, "Este dispositivo no tiene Bluetooth", Toast.LENGTH_SHORT).show()
            return
        }

        if (!adapter.isEnabled) {
            try {
                @Suppress("DEPRECATION")
                startActivityForResult(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQ_ENABLE_BT)
            } catch (_: Exception) {
                Toast.makeText(this, "Activa Bluetooth en los ajustes de Android", Toast.LENGTH_SHORT).show()
            }
            return
        }

        val msg = midiEngine.startBleMidi()
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        instrumentView.invalidate()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_BLE_PERMS) {
            val allGranted = grantResults.isNotEmpty() &&
                grantResults.all { it == PackageManager.PERMISSION_GRANTED }
            if (allGranted) {
                startBleMidiAfterPermission()
            } else {
                Toast.makeText(
                    this,
                    "Permiso Bluetooth requerido para transmitir BLE MIDI",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    @Deprecated("Legacy activity result for Bluetooth enable prompt")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_ENABLE_BT && resultCode == RESULT_OK) {
            startBleMidiAfterPermission()
        }
    }

    private fun toggleScreenOrientation() {
        val currentOrientation = resources.configuration.orientation
        requestedOrientation = if (currentOrientation == Configuration.ORIENTATION_LANDSCAPE) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    private fun enableImmersiveFullscreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let { controller ->
                controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                controller.systemBarsBehavior =
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_FULLSCREEN
            )
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            enableImmersiveFullscreen()
        }
    }

    override fun onResume() {
        super.onResume()
        enableImmersiveFullscreen()
        if (!noisyReceiverRegistered) {
            val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(becomingNoisyReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                registerReceiver(becomingNoisyReceiver, filter)
            }
            noisyReceiverRegistered = true
        }
        if (localAudioEnabled) {
            synthEngine.start()
        }
        midiEngine.rescanUsbMidiDevices()
        if (pendingInstallApk && (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || packageManager.canRequestPackageInstalls())) {
            launchApkInstaller()
        }
    }

    override fun onPause() {
        if (noisyReceiverRegistered) {
            try {
                unregisterReceiver(becomingNoisyReceiver)
            } catch (_: Exception) {
            }
            noisyReceiverRegistered = false
        }
        midiEngine.sendAllNotesOff()
        synthEngine.stop()
        super.onPause()
    }

    override fun onDestroy() {
        wavRecorder.stopRecording()
        midiEngine.release()
        synthEngine.stop()
        super.onDestroy()
    }
}
