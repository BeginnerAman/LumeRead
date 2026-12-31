package com.lumeread.app

import com.lumeread.app.update.UpdatePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatePolicyTest {

    private val validSha = "a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90"

    @Test
    fun parsesValidVersionJson() {
        val raw = """
            {
              "versionCode": 8,
              "versionName": "1.3.1",
              "apkUrl": "https://github.com/BeginnerAman/LumeRead/releases/download/v1.3.1/LumeRead-release.apk",
              "sha256": "$validSha",
              "minSupportedCode": 7,
              "changelog": "- Faster PDF scrolling\n- Crisp dark glass"
            }
        """.trimIndent()
        val info = UpdatePolicy.parseVersionJson(raw)
        assertNotNull(info)
        assertEquals(8, info!!.versionCode)
        assertEquals("1.3.1", info.versionName)
        assertEquals(validSha, info.sha256)
        assertEquals("- Faster PDF scrolling\n- Crisp dark glass", info.changelog)
        assertTrue(UpdatePolicy.isUpdateAvailable(7, info))
        assertFalse(UpdatePolicy.isUpdateAvailable(8, info))
    }

    @Test
    fun rejectsUntrustedUrlsAndInvalidHashes() {
        assertFalse(UpdatePolicy.isAllowedApkUrl("https://evil.example/LumeRead.apk"))
        assertFalse(UpdatePolicy.isAllowedApkUrl("http://github.com/BeginnerAman/LumeRead/releases/download/v1/a.apk"))
        assertFalse(UpdatePolicy.isAllowedApkUrl("https://github.com/BeginnerAman/LumeRead/releases/download/../../a.apk"))
        assertTrue(UpdatePolicy.isAllowedApkUrl("https://github.com/BeginnerAman/LumeRead/releases/download/v1.3.0/LumeRead-release.apk"))

        val badShaJson = """
            {
              "versionCode": 8,
              "versionName": "1.3.1",
              "apkUrl": "https://github.com/BeginnerAman/LumeRead/releases/download/v1.3.1/LumeRead-release.apk",
              "sha256": "not-a-sha"
            }
        """.trimIndent()
        assertNull(UpdatePolicy.parseVersionJson(badShaJson))
    }

    @Test
    fun checksCooldownHashesAndSafeFileName() {
        assertTrue(UpdatePolicy.isCooldownElapsed(0L, 1000L))
        assertFalse(UpdatePolicy.isCooldownElapsed(10_000L, 10_000L + 60_000L))
        assertTrue(UpdatePolicy.isCooldownElapsed(10_000L, 10_000L + UpdatePolicy.AUTO_CHECK_COOLDOWN_MS))
        assertTrue(UpdatePolicy.hashesMatch(validSha, validSha.uppercase()))
        assertFalse(UpdatePolicy.hashesMatch(validSha, "0".repeat(64)))
        assertEquals("LumeRead-v1.3.0_beta.apk", UpdatePolicy.sanitizeCacheFileName("1.3.0/beta"))
    }
}
