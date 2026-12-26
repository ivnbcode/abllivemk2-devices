package com.omnilab.touch.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateCheckerTest {

    @Test
    fun parseVersionManifestExtractsAllFields() {
        val json = """
            {
              "versionCode": 4,
              "versionName": "1.3.0",
              "apkUrl": "https://github.com/ivnbcode/abllivemk2-devices/raw/main/OMNI-TOUCH_MkII_Android.apk",
              "releaseUrl": "https://github.com/ivnbcode/abllivemk2-devices/releases/tag/v1.3.0",
              "changelog": "Auto-Bass OM-84 y bancos de memoria."
            }
        """.trimIndent()

        val info = AppUpdateChecker.parseVersionManifest(json)
        assertNotNull(info)
        assertEquals(4, info!!.versionCode)
        assertEquals("1.3.0", info.versionName)
        assertEquals(
            "https://github.com/ivnbcode/abllivemk2-devices/raw/main/OMNI-TOUCH_MkII_Android.apk",
            info.apkUrl
        )
        assertEquals("Auto-Bass OM-84 y bancos de memoria.", info.changelog)
    }

    @Test
    fun parseGitHubReleaseExtractsTagAndApkAsset() {
        val json = """
            {
              "tag_name": "v1.4.2",
              "html_url": "https://github.com/ivnbcode/abllivemk2-devices/releases/tag/v1.4.2",
              "body": "Soporte de entrada MIDI USB-OTG",
              "assets": [
                {
                  "name": "OMNI-TOUCH_MkII_Android.apk",
                  "browser_download_url": "https://github.com/ivnbcode/abllivemk2-devices/releases/download/v1.4.2/OMNI-TOUCH_MkII_Android.apk"
                }
              ]
            }
        """.trimIndent()

        val info = AppUpdateChecker.parseGitHubRelease(json)
        assertNotNull(info)
        assertEquals("1.4.2", info!!.versionName)
        assertEquals(
            "https://github.com/ivnbcode/abllivemk2-devices/releases/download/v1.4.2/OMNI-TOUCH_MkII_Android.apk",
            info.apkUrl
        )
        assertTrue(info.changelog.contains("MIDI USB-OTG"))
    }

    @Test
    fun semanticVersionComparisonHandlesMajorMinorPatchAndPrefixes() {
        assertTrue(AppUpdateChecker.compareSemanticVersions("1.3.0", "1.2.0") > 0)
        assertTrue(AppUpdateChecker.compareSemanticVersions("v2.0.0", "1.9.9") > 0)
        assertTrue(AppUpdateChecker.compareSemanticVersions("1.2.1", "1.2.0") > 0)
        assertEquals(0, AppUpdateChecker.compareSemanticVersions("v1.2.0", "1.2.0"))
        assertTrue(AppUpdateChecker.compareSemanticVersions("1.1.0", "1.2.0") < 0)
    }

    @Test
    fun isUpdateAvailableChecksBothVersionCodeAndVersionName() {
        val same = AppUpdateChecker.UpdateInfo(3, "1.2.0", "url", "rel", "")
        val newerCode = AppUpdateChecker.UpdateInfo(4, "1.2.0", "url", "rel", "")
        val newerSemver = AppUpdateChecker.UpdateInfo(0, "1.3.0", "url", "rel", "")
        val older = AppUpdateChecker.UpdateInfo(2, "1.1.0", "url", "rel", "")

        assertFalse(AppUpdateChecker.isUpdateAvailable(3, "1.2.0", same))
        assertTrue(AppUpdateChecker.isUpdateAvailable(3, "1.2.0", newerCode))
        assertTrue(AppUpdateChecker.isUpdateAvailable(3, "1.2.0", newerSemver))
        assertFalse(AppUpdateChecker.isUpdateAvailable(3, "1.2.0", older))
    }

    @Test
    fun pickNewerChoosesHigherVersionAcrossSources() {
        val manifest = AppUpdateChecker.UpdateInfo(3, "1.2.0", "m.apk", "m", "")
        val release = AppUpdateChecker.UpdateInfo(0, "1.3.0", "r.apk", "r", "")

        assertEquals(release, AppUpdateChecker.pickNewer(manifest, release))
        assertEquals(manifest, AppUpdateChecker.pickNewer(manifest, null))
        assertNull(AppUpdateChecker.pickNewer(null, null))
    }
}
