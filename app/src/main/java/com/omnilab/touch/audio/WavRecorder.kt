package com.omnilab.touch.audio

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Lock-free, real-time-safe 16-bit Stereo PCM WAV Recorder.
 *
 * Audio thread calls [offerPcmBlock] without blocking or allocating; a background I/O thread
 * drains pre-allocated buffers to disk and exports the finalized WAV into `Music/OMNI-TOUCH/`
 * via MediaStore (API 29+) or app-scoped external Music dir (API 21-28) with zero extra permissions.
 */
class WavRecorder(
    private val context: Context,
    private val sampleRate: Int,
    private val blockShortsCapacity: Int,
    private val onStateChanged: (String) -> Unit
) {

    companion object {
        private const val CHANNELS = 2
        private const val BITS_PER_SAMPLE = 16
        private const val POOL_SIZE = 32

        /**
         * Builds a standard 44-byte RIFF/WAVE PCM header (pure Kotlin, directly JVM unit-testable).
         */
        fun buildWavHeader(sampleRate: Int, channels: Int, dataSizeBytes: Int): ByteArray {
            val byteRate = sampleRate * channels * (BITS_PER_SAMPLE / 8)
            val blockAlign = channels * (BITS_PER_SAMPLE / 8)
            val chunkSize = 36 + dataSizeBytes
            val header = ByteArray(44)

            // "RIFF"
            header[0] = 'R'.code.toByte()
            header[1] = 'I'.code.toByte()
            header[2] = 'F'.code.toByte()
            header[3] = 'F'.code.toByte()
            writeIntLE(header, 4, chunkSize)

            // "WAVE"
            header[8] = 'W'.code.toByte()
            header[9] = 'A'.code.toByte()
            header[10] = 'V'.code.toByte()
            header[11] = 'E'.code.toByte()

            // "fmt "
            header[12] = 'f'.code.toByte()
            header[13] = 'm'.code.toByte()
            header[14] = 't'.code.toByte()
            header[15] = ' '.code.toByte()
            writeIntLE(header, 16, 16) // PCM fmt chunk size
            writeShortLE(header, 20, 1) // AudioFormat = 1 (PCM)
            writeShortLE(header, 22, channels)
            writeIntLE(header, 24, sampleRate)
            writeIntLE(header, 28, byteRate)
            writeShortLE(header, 32, blockAlign)
            writeShortLE(header, 34, BITS_PER_SAMPLE)

            // "data"
            header[36] = 'd'.code.toByte()
            header[37] = 'a'.code.toByte()
            header[38] = 't'.code.toByte()
            header[39] = 'a'.code.toByte()
            writeIntLE(header, 40, dataSizeBytes)
            return header
        }

        private fun writeIntLE(dst: ByteArray, offset: Int, value: Int) {
            dst[offset] = (value and 0xFF).toByte()
            dst[offset + 1] = ((value ushr 8) and 0xFF).toByte()
            dst[offset + 2] = ((value ushr 16) and 0xFF).toByte()
            dst[offset + 3] = ((value ushr 24) and 0xFF).toByte()
        }

        private fun writeShortLE(dst: ByteArray, offset: Int, value: Int) {
            dst[offset] = (value and 0xFF).toByte()
            dst[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        }
    }

    private class PcmChunk(capacityShorts: Int) {
        val data = ShortArray(capacityShorts)
        var length = 0
    }

    @Volatile var isRecording: Boolean = false
        private set
    @Volatile var lastSavedMessage: String = "Listo para grabar WAV 16-bit estéreo"
        private set
    @Volatile private var recordingStartMs: Long = 0L

    private val freePool = ArrayBlockingQueue<PcmChunk>(POOL_SIZE)
    private val filledQueue = ArrayBlockingQueue<PcmChunk>(POOL_SIZE)
    private var writerThread: Thread? = null
    private var tempFile: File? = null

    init {
        for (i in 0 until POOL_SIZE) {
            freePool.offer(PcmChunk(blockShortsCapacity))
        }
    }

    fun getElapsedSeconds(): Int {
        if (!isRecording || recordingStartMs == 0L) return 0
        return ((SystemClock.uptimeMillis() - recordingStartMs) / 1000L).toInt().coerceAtLeast(0)
    }

    fun startRecording(): Boolean {
        if (isRecording) return false
        val cacheDir = context.cacheDir ?: return false
        val tmp = File(cacheDir, "omnitouch_rec_tmp.wav")
        if (tmp.exists()) tmp.delete()
        tempFile = tmp

        // Drain any leftover chunks back to pool
        while (true) {
            val stale = filledQueue.poll() ?: break
            freePool.offer(stale)
        }

        isRecording = true
        recordingStartMs = SystemClock.uptimeMillis()
        lastSavedMessage = "Grabando audio estéreo..."
        onStateChanged(lastSavedMessage)

        writerThread = Thread({
            runWriterLoop(tmp)
        }, "OmniWavWriter").apply {
            priority = Thread.MIN_PRIORITY
            isDaemon = true
            start()
        }
        return true
    }

    /**
     * Called on the real-time audio thread. Never blocks and never allocates.
     */
    fun offerPcmBlock(pcm: ShortArray, count: Int) {
        if (!isRecording) return
        val chunk = freePool.poll() ?: return // Drop block gracefully if I/O falls behind
        val safeLen = count.coerceAtMost(chunk.data.size)
        System.arraycopy(pcm, 0, chunk.data, 0, safeLen)
        chunk.length = safeLen
        if (!filledQueue.offer(chunk)) {
            freePool.offer(chunk)
        }
    }

    fun stopRecording() {
        if (!isRecording) return
        isRecording = false
    }

    private fun runWriterLoop(tmpFile: File) {
        var dataBytesWritten = 0
        val byteScratch = ByteArray(blockShortsCapacity * 2)
        try {
            BufferedOutputStream(FileOutputStream(tmpFile), 16384).use { out ->
                // Placeholder 44-byte WAV header
                out.write(buildWavHeader(sampleRate, CHANNELS, 0))

                while (isRecording || filledQueue.isNotEmpty()) {
                    val chunk = filledQueue.poll(40L, TimeUnit.MILLISECONDS) ?: continue
                    val n = chunk.length
                    var bi = 0
                    for (i in 0 until n) {
                        val s = chunk.data[i].toInt()
                        byteScratch[bi++] = (s and 0xFF).toByte()
                        byteScratch[bi++] = ((s ushr 8) and 0xFF).toByte()
                    }
                    out.write(byteScratch, 0, bi)
                    dataBytesWritten += bi
                    freePool.offer(chunk)
                }
                out.flush()
            }

            if (dataBytesWritten <= 0) {
                tmpFile.delete()
                lastSavedMessage = "Grabación vacía descartada"
                onStateChanged(lastSavedMessage)
                return
            }

            // Patch exact WAV header sizes
            val finalHeader = buildWavHeader(sampleRate, CHANNELS, dataBytesWritten)
            RandomAccessFile(tmpFile, "rw").use { raf ->
                raf.seek(0)
                raf.write(finalHeader)
            }

            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val fileName = "OMNI-TOUCH_$stamp.wav"
            val savedPath = exportFinalWav(tmpFile, fileName)
            tmpFile.delete()

            lastSavedMessage = if (savedPath != null) {
                "WAV guardado: $savedPath"
            } else {
                "Error guardando archivo WAV"
            }
            onStateChanged(lastSavedMessage)
        } catch (_: Exception) {
            tmpFile.delete()
            lastSavedMessage = "Error en grabación WAV"
            onStateChanged(lastSavedMessage)
        } finally {
            isRecording = false
            recordingStartMs = 0L
        }
    }

    private fun exportFinalWav(sourceFile: File, fileName: String): String? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Audio.Media.MIME_TYPE, "audio/wav")
                put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/OMNI-TOUCH")
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(sourceFile).use { input ->
                        input.copyTo(out, 16384)
                    }
                }
                values.clear()
                values.put(MediaStore.Audio.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                "Music/OMNI-TOUCH/$fileName"
            } catch (_: Exception) {
                resolver.delete(uri, null, null)
                null
            }
        } else {
            val musicDir = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir
            val targetDir = File(musicDir, "OMNI-TOUCH").apply { mkdirs() }
            val dest = File(targetDir, fileName)
            FileInputStream(sourceFile).use { input ->
                FileOutputStream(dest).use { out ->
                    input.copyTo(out, 16384)
                }
            }
            dest.name
        }
    }
}
