package com.omnilab.touch.update

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight, zero-dependency In-App Update Checker for OMNI-TOUCH MkII.
 *
 * Checks the repository's version manifest (`version.json` on `main`) and GitHub Releases API
 * strictly on user request, keeping 0 background network overhead and adding virtually no APK size.
 */
class AppUpdateChecker(
    context: Context,
    private val onStatusChanged: () -> Unit
) {

    enum class UpdateStatus {
        IDLE,
        CHECKING,
        UP_TO_DATE,
        UPDATE_AVAILABLE,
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
        const val FALLBACK_VERSION_CODE = 4
        const val FALLBACK_VERSION_NAME = "2.0.0"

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
    @Volatile var detailMessage: String = "v$FALLBACK_VERSION_NAME: 4 voces, STOP rápido, háptica y actualizador"
        private set
    @Volatile var latestUpdate: UpdateInfo? = null
        private set

    private val checkingInFlight = AtomicBoolean(false)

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
        return if (status == UpdateStatus.UPDATE_AVAILABLE && remote != null) {
            remote.apkUrl
        } else {
            remote?.releaseUrl ?: REPO_URL
        }
    }

    fun checkForUpdates() {
        if (!checkingInFlight.compareAndSet(false, true)) return

        status = UpdateStatus.CHECKING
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
                            "Toca 'Descargar APK' para instalar la actualización"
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
                checkingInFlight.set(false)
                onStatusChanged()
            }
        }, "OmniUpdateCheck").apply {
            isDaemon = true
            start()
        }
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
