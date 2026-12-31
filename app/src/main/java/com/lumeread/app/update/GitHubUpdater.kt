package com.lumeread.app.update

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Base64
import androidx.core.content.FileProvider
import com.lumeread.app.BuildConfig
import com.lumeread.app.data.DocStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Ultra-lightweight zero-dependency GitHub in-app updater using built-in `HttpURLConnection`,
 * SHA-256 verification, and `FileProvider` for seamless in-place updates (zero uninstall needed).
 */
class GitHubUpdater(
    context: Context,
    private val store: DocStore
) {
    private val appContext = context.applicationContext
    private val updatesDir: File get() = File(appContext.cacheDir, "updates")

    fun getCachedUpdate(): RemoteVersionInfo? {
        val raw = store.getCachedUpdateJson() ?: return null
        val info = UpdatePolicy.parseVersionJson(raw) ?: run {
            store.setCachedUpdateJson(null)
            return null
        }
        if (!UpdatePolicy.isUpdateAvailable(BuildConfig.VERSION_CODE, info)) {
            store.setCachedUpdateJson(null)
            cleanupOldApks(keepFileName = null)
            return null
        }
        return info
    }

    fun hasVerifiedApk(info: RemoteVersionInfo): Boolean {
        val file = cachedApkFile(info)
        if (!file.exists() || file.length() <= 0L) return false
        return if (info.sha256.isEmpty()) true else UpdatePolicy.hashesMatch(info.sha256, computeSha256(file))
    }

    suspend fun checkForUpdate(force: Boolean): UpdateCheckResult = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (!force && !UpdatePolicy.isCooldownElapsed(store.getLastUpdateCheckMs(), now)) {
            val cached = getCachedUpdate()
            return@withContext if (cached != null) {
                UpdateCheckResult.Available(cached)
            } else {
                UpdateCheckResult.SkippedCooldown
            }
        }

        if (!isOnline()) return@withContext UpdateCheckResult.Offline

        store.setLastUpdateCheckMs(now)

        // 1. Fast raw.githubusercontent.com fetch with cache-busting query
        val rawInfo = fetchFromRaw(now)
        // 2. Fallback to GitHub Contents API when raw CDN is stale or unreachable
        val resolved = if (rawInfo != null && UpdatePolicy.isUpdateAvailable(BuildConfig.VERSION_CODE, rawInfo)) {
            rawInfo
        } else {
            val apiInfo = fetchFromApi()
            when {
                apiInfo != null && UpdatePolicy.isUpdateAvailable(BuildConfig.VERSION_CODE, apiInfo) -> apiInfo
                rawInfo != null -> rawInfo
                else -> apiInfo
            }
        }

        if (resolved == null) {
            return@withContext UpdateCheckResult.Error("Could not reach update server. Please try again.")
        }

        if (UpdatePolicy.isUpdateAvailable(BuildConfig.VERSION_CODE, resolved)) {
            store.setCachedUpdateJson(
                JSONObject()
                    .put("versionCode", resolved.versionCode)
                    .put("versionName", resolved.versionName)
                    .put("apkUrl", resolved.apkUrl)
                    .put("sha256", resolved.sha256)
                    .put("minSupportedCode", resolved.minSupportedCode)
                    .put("changelog", resolved.changelog)
                    .toString()
            )
            cleanupOldApks(keepFileName = UpdatePolicy.sanitizeCacheFileName(resolved.versionName))
            UpdateCheckResult.Available(resolved)
        } else {
            store.setCachedUpdateJson(null)
            cleanupOldApks(keepFileName = null)
            UpdateCheckResult.UpToDate
        }
    }

    suspend fun downloadUpdate(
        info: RemoteVersionInfo,
        onProgress: (Int) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            if (!UpdatePolicy.isAllowedApkUrl(info.apkUrl)) {
                error("Blocked untrusted update URL.")
            }
            if (!updatesDir.exists()) updatesDir.mkdirs()

            val target = cachedApkFile(info)
            if (hasVerifiedApk(info)) {
                onProgress(100)
                return@runCatching target
            }

            val part = File(updatesDir, "${target.name}.part")
            if (part.exists()) part.delete()

            val conn = openRedirectAwareConnection(info.apkUrl)
            try {
                val code = conn.responseCode
                if (code !in 200..299) error("Download failed (HTTP $code).")
                val totalLen = conn.contentLengthLong
                if (totalLen > UpdatePolicy.MAX_APK_BYTES) error("Update file exceeds safety limit.")

                conn.inputStream.use { input ->
                    part.outputStream().buffered().use { output ->
                        val buf = ByteArray(16 * 1024)
                        var downloaded = 0L
                        var lastPct = -1
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            downloaded += n
                            if (downloaded > UpdatePolicy.MAX_APK_BYTES) {
                                error("Update file exceeds safety limit.")
                            }
                            output.write(buf, 0, n)
                            if (totalLen > 0L) {
                                val pct = ((downloaded * 100L) / totalLen).toInt().coerceIn(0, 100)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    onProgress(pct)
                                }
                            }
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }

            if (info.sha256.isNotEmpty()) {
                val actual = computeSha256(part)
                if (!UpdatePolicy.hashesMatch(info.sha256, actual)) {
                    part.delete()
                    error("Security check failed (SHA-256 mismatch). Download discarded.")
                }
            }

            if (target.exists()) target.delete()
            if (!part.renameTo(target)) {
                part.copyTo(target, overwrite = true)
                part.delete()
            }
            cleanupOldApks(keepFileName = target.name)
            onProgress(100)
            target
        }
    }

    fun canInstallPackages(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            appContext.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun launchInstallPermissionSettings(hostContext: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${appContext.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { hostContext.startActivity(intent) }
        }
    }

    fun launchInstaller(hostContext: Context, info: RemoteVersionInfo): Boolean {
        val apk = cachedApkFile(info)
        if (!apk.exists()) return false
        return runCatching {
            val uri = FileProvider.getUriForFile(
                appContext,
                "${appContext.packageName}.fileprovider",
                apk
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            hostContext.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    private fun cachedApkFile(info: RemoteVersionInfo): File =
        File(updatesDir, UpdatePolicy.sanitizeCacheFileName(info.versionName))

    private fun cleanupOldApks(keepFileName: String?) {
        val files = updatesDir.listFiles() ?: return
        for (f in files) {
            if (keepFileName == null || f.name != keepFileName) {
                runCatching { f.delete() }
            }
        }
    }

    private fun fetchFromRaw(nowMs: Long): RemoteVersionInfo? = runCatching {
        val url = "https://raw.githubusercontent.com/${UpdatePolicy.REPO_OWNER}/${UpdatePolicy.REPO_NAME}/main/version.json?t=$nowMs"
        val body = httpGetString(url) ?: return@runCatching null
        UpdatePolicy.parseVersionJson(body)
    }.getOrNull()

    private fun fetchFromApi(): RemoteVersionInfo? = runCatching {
        val url = "https://api.github.com/repos/${UpdatePolicy.REPO_OWNER}/${UpdatePolicy.REPO_NAME}/contents/version.json"
        val body = httpGetString(url, accept = "application/vnd.github+json") ?: return@runCatching null
        val obj = JSONObject(body)
        val b64 = obj.optString("content").replace("\n", "").replace("\r", "")
        if (b64.isEmpty()) return@runCatching null
        val decoded = String(Base64.decode(b64, Base64.DEFAULT), Charsets.UTF_8)
        UpdatePolicy.parseVersionJson(decoded)
    }.getOrNull()

    private fun httpGetString(url: String, accept: String = "application/json"): String? {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 8000
            setRequestProperty("Accept", accept)
            setRequestProperty("Cache-Control", "no-cache")
            setRequestProperty("User-Agent", "LumeRead/${BuildConfig.VERSION_NAME}")
        }
        return try {
            if (conn.responseCode in 200..299) {
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } else null
        } finally {
            conn.disconnect()
        }
    }

    private fun openRedirectAwareConnection(initialUrl: String): HttpURLConnection {
        var current = initialUrl
        repeat(5) {
            val parsed = URL(current)
            if (!parsed.protocol.equals("https", ignoreCase = true)) {
                error("Non-HTTPS redirect blocked.")
            }
            val conn = (parsed.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                requestMethod = "GET"
                connectTimeout = 12000
                readTimeout = 20000
                setRequestProperty("User-Agent", "LumeRead/${BuildConfig.VERSION_NAME}")
            }
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) error("Invalid redirect.")
                current = loc
            } else {
                return conn
            }
        }
        error("Too many redirects.")
    }

    private fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun isOnline(): Boolean {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
