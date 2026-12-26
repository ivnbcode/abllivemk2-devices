package com.omnilab.touch.update

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight, zero-dependency In-App Update Checker & Direct APK Downloader for OMNI-TOUCH MkII.
 *
 * Checks the repository's version manifest (`version.json` on `main`) and GitHub Releases API
 * strictly on user request, downloads the updated APK directly into app cache with progress,
 * and launches Android's native PackageInstaller via [ApkFileProvider].
 */
class AppUpdateChecker(
    private val context: Context,
    private val onStatusChanged: () -> Unit
) {

    enum class UpdateStatus {
        IDLE,
        CHECKING,
        UP_TO_DATE,
        UPDATE_AVAILABLE,
        DOWNLOADING,
        READY_TO_INSTALL,
        ERROR
    }

    data class UpdateInfo(
        val versionCode: Int,
        val versionName: String,
        val apkUrl: String,
        val releaseUrl: String,
        val changelog: String
    )

    companion object {
        const val FALLBACK_VERSION_CODE = 6
        const val FALLBACK_VERSION_NAME = "2.2.0"

        const val REPO_URL = "https://github.com/ivnbcode/abllivemk2-devices"
        const val DEFAULT_APK_URL =
            "https://github.com/ivnbcode/abllivemk2-devices/raw/main/OMNI-TOUCH_MkII_Android.apk"
        const val VERSION_MANIFEST_URL =
            "https://raw.githubusercontent.com/ivnbcode/abllivemk2-devices/main/version.json"
        const val GITHUB_RELEASES_API_URL =
            "https://api.github.com/repos/ivnbcode/abllivemk2-devices/releases/latest"

        private val INT_FIELD_REGEX_CACHE = HashMap<String, Regex>()

        /**
         * Parses the flat `version.json` manifest without depending on Android's org.json runtime,
         * enabling direct JVM unit testing.
         */
        fun parseVersionManifest(json: String): UpdateInfo? {
            val versionName = extractJsonString(json, "versionName") ?: return null
            val versionCode = extractJsonInt(json, "versionCode") ?: 0
            val apkUrl = extractJsonString(json, "apkUrl") ?: DEFAULT_APK_URL
            val releaseUrl = extractJsonString(json, "releaseUrl") ?: REPO_URL
            val changelog = extractJsonString(json, "changelog") ?: ""
            return UpdateInfo(
                versionCode = versionCode,
                versionName = versionName.removePrefix("v").trim(),
                apkUrl = apkUrl,
                releaseUrl = releaseUrl,
                changelog = changelog
            )
        }

        /**
         * Parses a GitHub Releases API payload (`releases/latest`).
         */
        fun parseGitHubRelease(json: String): UpdateInfo? {
            val tag = extractJsonString(json, "tag_name") ?: return null
            val cleanVersion = tag.removePrefix("v").removePrefix("V").trim()
            if (cleanVersion.isEmpty()) return null

            val releaseUrl = extractJsonString(json, "html_url") ?: REPO_URL
            val apkUrl = extractApkDownloadUrl(json) ?: DEFAULT_APK_URL
            val body = extractJsonString(json, "body")
                ?.replace("\\r\\n", " ")
                ?.replace("\\n", " ")
                ?.trim()
                ?.take(140)
                ?: ""

            return UpdateInfo(
                versionCode = 0,
                versionName = cleanVersion,
                apkUrl = apkUrl,
                releaseUrl = releaseUrl,
                changelog = body
            )
        }

        fun compareSemanticVersions(remote: String, local: String): Int {
            val rParts = parseVersionParts(remote)
            val lParts = parseVersionParts(local)
            val maxLen = maxOf(rParts.size, lParts.size)
            for (i in 0 until maxLen) {
                val r = if (i < rParts.size) rParts[i] else 0
                val l = if (i < lParts.size) lParts[i] else 0
                if (r != l) return r.compareTo(l)
            }
            return 0
        }

        fun isUpdateAvailable(
            currentVersionCode: Int,
            currentVersionName: String,
            remote: UpdateInfo
        ): Boolean {
            if (remote.versionCode > 0 && remote.versionCode > currentVersionCode) {
                return true
            }
            return compareSemanticVersions(remote.versionName, currentVersionName) > 0
        }

        fun pickNewer(first: UpdateInfo?, second: UpdateInfo?): UpdateInfo? {
            if (first == null) return second
            if (second == null) return first
            val cmp = compareSemanticVersions(first.versionName, second.versionName)
            return when {
                cmp > 0 -> first
                cmp < 0 -> second
                first.versionCode >= second.versionCode -> first
                else -> second
            }
        }

        private fun parseVersionParts(version: String): IntArray {
            val clean = version.trim().removePrefix("v").removePrefix("V").substringBefore("-")
            val tokens = clean.split(".")
            return IntArray(tokens.size) { idx -> tokens[idx].toIntOrNull() ?: 0 }
        }

        private fun extractJsonInt(json: String, key: String): Int? {
            val regex = synchronized(INT_FIELD_REGEX_CACHE) {
                INT_FIELD_REGEX_CACHE.getOrPut(key) {
                    Regex("\"${Regex.escape(key)}\"\\s*:\\s*(\\d+)")
                }
            }
            return regex.find(json)?.groupValues?.getOrNull(1)?.toIntOrNull()
        }

        private fun extractJsonString(json: String, key: String): String? {
            val pattern = Regex("\"${Regex.escape(key)}\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
            val raw = pattern.find(json)?.groupValues?.getOrNull(1) ?: return null
            return unescapeJsonString(raw)
        }

        private fun extractApkDownloadUrl(json: String): String? {
            val pattern = Regex("\"browser_download_url\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*\\.apk)\"")
            val raw = pattern.find(json)?.groupValues?.getOrNull(1) ?: return null
            return unescapeJsonString(raw)
        }

        private fun unescapeJsonString(raw: String): String {
            return raw
                .replace("\\/", "/")
                .replace("\\\"", "\"")
                .replace("\\\\", "\\")
        }
    }

    val currentVersionCode: Int
    val currentVersionName: String

    @Volatile var status: UpdateStatus = UpdateStatus.IDLE
        private set
    @Volatile var statusMessage: String = "Toca 'Buscar actualización' para verificar GitHub"
        private set
    @Volatile var detailMessage: String = "v$FALLBACK_VERSION_NAME: firma fija in-place, háptica Pro y 12 progresiones"
        private set
    @Volatile var latestUpdate: UpdateInfo? = null
        private set
    @Volatile var downloadProgress: Int = 0
        private set

    private val busyFlag = AtomicBoolean(false)

    init {
        var resolvedCode = FALLBACK_VERSION_CODE
        var resolvedName = FALLBACK_VERSION_NAME
        try {
            val pm = context.packageManager
            val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(context.packageName, 0)
            }
            resolvedName = pkgInfo.versionName ?: FALLBACK_VERSION_NAME
            resolvedCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkgInfo.longVersionCode.toInt()
            } else {
                @Suppress("DEPRECATION")
                pkgInfo.versionCode
            }
        } catch (_: Exception) {
        }
        currentVersionCode = resolvedCode
        currentVersionName = resolvedName
    }

    fun getActionDownloadUrl(): String {
        val remote = latestUpdate
        return if ((status == UpdateStatus.UPDATE_AVAILABLE || status == UpdateStatus.READY_TO_INSTALL) && remote != null) {
            remote.apkUrl
        } else {
            remote?.releaseUrl ?: REPO_URL
        }
    }

    fun checkForUpdates() {
        if (!busyFlag.compareAndSet(false, true)) return

        status = UpdateStatus.CHECKING
        downloadProgress = 0
        statusMessage = "Consultando GitHub..."
        detailMessage = "Verificando versión más reciente de OMNI-TOUCH MkII"
        onStatusChanged()

        Thread({
            try {
                val manifestBody = httpGetText(VERSION_MANIFEST_URL)
                val fromManifest = manifestBody?.let { parseVersionManifest(it) }

                val releaseBody = httpGetText(GITHUB_RELEASES_API_URL)
                val fromRelease = releaseBody?.let { parseGitHubRelease(it) }

                val newest = pickNewer(fromManifest, fromRelease)
                if (newest == null) {
                    status = UpdateStatus.ERROR
                    statusMessage = "Sin conexión o GitHub no respondió"
                    detailMessage = "Revisa tu Wi-Fi/datos e inténtalo de nuevo"
                } else {
                    latestUpdate = newest
                    if (isUpdateAvailable(currentVersionCode, currentVersionName, newest)) {
                        status = UpdateStatus.UPDATE_AVAILABLE
                        statusMessage = "¡Nueva versión disponible: v${newest.versionName}!"
                        detailMessage = newest.changelog.ifBlank {
                            "Toca 'Instalar actualización' para actualizar sin desinstalar"
                        }
                    } else {
                        status = UpdateStatus.UP_TO_DATE
                        statusMessage = "Al día — ya tienes la última versión (v$currentVersionName)"
                        detailMessage = newest.changelog.ifBlank {
                            "OMNI-TOUCH MkII v$currentVersionName (build $currentVersionCode)"
                        }
                    }
                }
            } catch (_: Exception) {
                status = UpdateStatus.ERROR
                statusMessage = "Error al comprobar actualizaciones"
                detailMessage = "Verifica tu conexión a internet"
            } finally {
                busyFlag.set(false)
                onStatusChanged()
            }
        }, "OmniUpdateCheck").apply {
            isDaemon = true
            start()
        }
    }

    /**
     * Downloads the update APK directly into app cache and invokes [onApkReady] to launch
     * Android's native PackageInstaller in-place (preserving user data & saved chord banks).
     */
    fun downloadAndInstallUpdate(
        onApkReady: (File) -> Unit,
        onFallbackBrowser: (String) -> Unit
    ) {
        val targetUrl = getActionDownloadUrl()
        if (status != UpdateStatus.UPDATE_AVAILABLE && status != UpdateStatus.READY_TO_INSTALL) {
            onFallbackBrowser(targetUrl)
            return
        }
        if (!busyFlag.compareAndSet(false, true)) return

        status = UpdateStatus.DOWNLOADING
        downloadProgress = 0
        statusMessage = "Descargando actualización..."
        detailMessage = "Preparando instalador nativo Android (conserva tus acordes)"
        onStatusChanged()

        Thread({
            val destFile = ApkFileProvider.getUpdateApkFile(context)
            val tmpFile = File(destFile.parentFile, "update_download.tmp")
            var success = false
            try {
                success = downloadFileWithRedirects(targetUrl, tmpFile)
                if (success && isValidApkArchive(tmpFile)) {
                    if (destFile.exists()) destFile.delete()
                    if (!tmpFile.renameTo(destFile)) {
                        tmpFile.copyTo(destFile, overwrite = true)
                        tmpFile.delete()
                    }
                    status = UpdateStatus.READY_TO_INSTALL
                    downloadProgress = 100
                    statusMessage = "Descarga completa — abriendo instalador..."
                    detailMessage = "Confirma 'Actualizar' en el diálogo de Android"
                    onStatusChanged()
                    onApkReady(destFile)
                } else {
                    tmpFile.delete()
                    status = UpdateStatus.UPDATE_AVAILABLE
                    statusMessage = "No se pudo descargar directo; abriendo navegador..."
                    onStatusChanged()
                    onFallbackBrowser(targetUrl)
                }
            } catch (_: Exception) {
                tmpFile.delete()
                status = UpdateStatus.UPDATE_AVAILABLE
                statusMessage = "Error de descarga directa; abriendo navegador..."
                onStatusChanged()
                onFallbackBrowser(targetUrl)
            } finally {
                busyFlag.set(false)
                onStatusChanged()
            }
        }, "OmniApkDownload").apply {
            isDaemon = true
            start()
        }
    }

    private fun isValidApkArchive(file: File): Boolean {
        if (!file.exists() || file.length() < 16_384L) return false
        return try {
            file.inputStream().use { input ->
                val b0 = input.read()
                val b1 = input.read()
                b0 == 0x50 && b1 == 0x4B // 'P', 'K' ZIP/APK magic bytes
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun downloadFileWithRedirects(initialUrl: String, destFile: File): Boolean {
        var currentUrl = initialUrl
        var redirects = 0
        while (redirects < 6) {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    requestMethod = "GET"
                    connectTimeout = 10_000
                    readTimeout = 20_000
                    setRequestProperty("User-Agent", "OMNI-TOUCH-MkII/$currentVersionName (Android)")
                }
                val code = conn.responseCode
                if (code in 300..399) {
                    val location = conn.getHeaderField("Location") ?: return false
                    currentUrl = URL(URL(currentUrl), location).toString()
                    redirects++
                    continue
                }
                if (code !in 200..299) return false

                val totalBytes = conn.contentLengthLong
                var downloaded = 0L
                var lastPct = -1
                val buf = ByteArray(8192)
                BufferedInputStream(conn.inputStream, 16384).use { input ->
                    FileOutputStream(destFile).use { output ->
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            output.write(buf, 0, read)
                            downloaded += read
                            if (totalBytes > 0L) {
                                val pct = ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                if (pct != lastPct && (pct - lastPct >= 5 || pct == 100)) {
                                    lastPct = pct
                                    downloadProgress = pct
                                    statusMessage = "Descargando actualización... $pct%"
                                    onStatusChanged()
                                }
                            }
                        }
                        output.flush()
                    }
                }
                return downloaded > 0L
            } finally {
                conn?.disconnect()
            }
        }
        return false
    }

    private fun httpGetText(urlStr: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 6000
                readTimeout = 6000
                setRequestProperty("Accept", "application/vnd.github+json, application/json")
                setRequestProperty("User-Agent", "OMNI-TOUCH-MkII/$currentVersionName (Android)")
            }
            if (conn.responseCode !in 200..299) {
                return null
            }
            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                val sb = StringBuilder()
                var line = reader.readLine()
                while (line != null) {
                    sb.append(line)
                    line = reader.readLine()
                }
                sb.toString()
            }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}
