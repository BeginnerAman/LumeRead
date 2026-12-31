package com.lumeread.app.update

import org.json.JSONObject
import java.util.Locale

data class RemoteVersionInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val sha256: String = "",
    val minSupportedCode: Int = 1,
    val changelog: String = ""
)

sealed interface UpdateCheckResult {
    data class Available(val info: RemoteVersionInfo) : UpdateCheckResult
    data object UpToDate : UpdateCheckResult
    data object Offline : UpdateCheckResult
    data object SkippedCooldown : UpdateCheckResult
    data class Error(val message: String) : UpdateCheckResult
}

/**
 * Pure-Kotlin update validation and JSON parsing rules (zero Android dependencies for JVM tests).
 */
object UpdatePolicy {

    const val REPO_OWNER = "BeginnerAman"
    const val REPO_NAME = "LumeRead"
    const val ALLOWED_RELEASE_PREFIX =
        "https://github.com/$REPO_OWNER/$REPO_NAME/releases/download/"
    const val AUTO_CHECK_COOLDOWN_MS = 5L * 60 * 1000 // 5 minutes
    const val MAX_APK_BYTES = 30L * 1024 * 1024 // 30 MB safety cap

    private val SHA256_REGEX = Regex("^[a-f0-9]{64}$")

    fun parseVersionJson(rawJson: String): RemoteVersionInfo? {
        if (rawJson.isBlank()) return null
        return runCatching {
            val obj = JSONObject(rawJson)
            val code = obj.optInt("versionCode", 0)
            val name = obj.optString("versionName").trim()
            val url = obj.optString("apkUrl").trim()
            val sha = obj.optString("sha256").trim().lowercase(Locale.ROOT)
            val minCode = obj.optInt("minSupportedCode", 1).coerceAtLeast(1)
            val changelog = obj.optString("changelog").trim()

            if (code <= 0 || name.isEmpty() || !isAllowedApkUrl(url)) return null
            if (sha.isNotEmpty() && !SHA256_REGEX.matches(sha)) return null

            RemoteVersionInfo(
                versionCode = code,
                versionName = name,
                apkUrl = url,
                sha256 = sha,
                minSupportedCode = minCode,
                changelog = changelog
            )
        }.getOrNull()
    }

    fun isAllowedApkUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val trimmed = url.trim()
        return trimmed.startsWith(ALLOWED_RELEASE_PREFIX, ignoreCase = false) &&
            trimmed.endsWith(".apk", ignoreCase = true) &&
            !trimmed.contains("..") &&
            !trimmed.contains('\\')
    }

    fun isUpdateAvailable(currentVersionCode: Int, remote: RemoteVersionInfo): Boolean {
        return remote.versionCode > currentVersionCode
    }

    fun isCooldownElapsed(lastCheckMs: Long, nowMs: Long): Boolean {
        if (lastCheckMs <= 0L) return true
        return (nowMs - lastCheckMs) >= AUTO_CHECK_COOLDOWN_MS
    }

    fun hashesMatch(expectedSha256: String, actualSha256: String): Boolean {
        val expected = expectedSha256.trim().lowercase(Locale.ROOT)
        if (expected.isEmpty()) return true
        return expected == actualSha256.trim().lowercase(Locale.ROOT)
    }

    fun sanitizeCacheFileName(versionName: String): String {
        val clean = versionName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return "LumeRead-v$clean.apk"
    }
}
