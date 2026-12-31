package com.lumeread.app.update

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
 * Pure-Kotlin update validation and JSON parsing rules (zero Android/org.json dependencies
 * so JVM unit tests execute the exact same parser used at runtime on Android).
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
        val fields = parseFlatJsonObject(rawJson) ?: return null

        val code = fields["versionCode"]?.toIntOrNull() ?: 0
        val name = fields["versionName"]?.trim().orEmpty()
        val url = fields["apkUrl"]?.trim().orEmpty()
        val sha = fields["sha256"]?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val minCode = (fields["minSupportedCode"]?.toIntOrNull() ?: 1).coerceAtLeast(1)
        val changelog = fields["changelog"]?.trim().orEmpty()

        if (code <= 0 || name.isEmpty() || !isAllowedApkUrl(url)) return null
        if (sha.isNotEmpty() && !SHA256_REGEX.matches(sha)) return null

        return RemoteVersionInfo(
            versionCode = code,
            versionName = name,
            apkUrl = url,
            sha256 = sha,
            minSupportedCode = minCode,
            changelog = changelog
        )
    }

    /**
     * Parses flat top-level JSON string/number fields cleanly, supporting standard JSON escapes.
     */
    private fun parseFlatJsonObject(src: String): Map<String, String>? {
        val text = src.trim()
        if (!text.startsWith("{") || !text.endsWith("}")) return null
        val result = LinkedHashMap<String, String>()
        var i = 1
        val len = text.length - 1

        fun skipWs() {
            while (i < len && text[i].isWhitespace()) i++
        }

        fun readJsonString(): String? {
            if (i >= len || text[i] != '"') return null
            i++
            val sb = StringBuilder()
            while (i < len) {
                val c = text[i++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (i >= len) return null
                        when (val esc = text[i++]) {
                            '"', '\\', '/' -> sb.append(esc)
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'u' -> {
                                if (i + 4 > len) return null
                                val hex = text.substring(i, i + 4).toIntOrNull(16) ?: return null
                                sb.append(hex.toChar())
                                i += 4
                            }
                            else -> sb.append(esc)
                        }
                    }
                    else -> sb.append(c)
                }
            }
            return null
        }

        while (i < len) {
            skipWs()
            if (i >= len) break
            if (text[i] == ',') {
                i++
                continue
            }
            val key = readJsonString() ?: return null
            skipWs()
            if (i >= len || text[i] != ':') return null
            i++
            skipWs()
            if (i >= len) return null

            val value = if (text[i] == '"') {
                readJsonString() ?: return null
            } else {
                val start = i
                while (i < len && text[i] != ',' && text[i] != '}') i++
                text.substring(start, i).trim()
            }
            result[key] = value
        }
        return result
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
