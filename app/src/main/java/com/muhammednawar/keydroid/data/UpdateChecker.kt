package com.muhammednawar.keydroid.data

import android.content.Context
import android.os.Build
import com.muhammednawar.keydroid.BuildConfig
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class AppUpdateInfo(
    val versionName: String,
    val versionCode: Int,
    val downloadUrl: String,
    val releasePageUrl: String,
    val notes: String,
    val isUpdateAvailable: Boolean
)

/**
 * Lightweight, zero-dependency, Play-Store-safe in-app update checker.
 * Reads GitHub's public Releases API (read-only GET, zero user data transmitted).
 */
object UpdateChecker {

    private const val LATEST_RELEASE_API =
        "https://api.github.com/repos/muhammednnnawar-ops/Keydroid/releases/latest"
    private const val FALLBACK_APK_URL =
        "https://github.com/muhammednnnawar-ops/Keydroid/releases/download/latest/Keydroid.apk"
    private const val FALLBACK_RELEASE_URL =
        "https://github.com/muhammednnnawar-ops/Keydroid/releases/tag/latest"

    private val VERSION_NAME_REGEX = Regex("""v?(\d+\.\d+(?:\.\d+)?)""")
    private val VERSION_CODE_REGEX = Regex("""(?:versionCode\s*[:=]\s*|\()(\d+)""")

    fun checkLatestRelease(): AppUpdateInfo? {
        return runCatching {
            val conn = (URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 6000
                readTimeout = 6000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "Keydroid/${BuildConfig.VERSION_NAME}")
            }
            try {
                if (conn.responseCode != HttpURLConnection.HTTP_OK) return null
                val bodyText = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                parseReleaseJson(bodyText, BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME)
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    internal fun parseReleaseJson(
        rawJson: String,
        currentCode: Int,
        currentName: String
    ): AppUpdateInfo? {
        val json = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val name = json.optString("name", "")
        val body = json.optString("body", "")
        val htmlUrl = json.optString("html_url", FALLBACK_RELEASE_URL).ifBlank { FALLBACK_RELEASE_URL }

        val combined = "$name\n$body"
        val remoteName = VERSION_NAME_REGEX.find(combined)?.groupValues?.getOrNull(1) ?: currentName
        val remoteCode = VERSION_CODE_REGEX.find(combined)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0

        var apkUrl = FALLBACK_APK_URL
        val assets = json.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                if (asset.optString("name").endsWith(".apk", ignoreCase = true)) {
                    val url = asset.optString("browser_download_url", "")
                    if (url.isNotBlank()) {
                        apkUrl = url
                        break
                    }
                }
            }
        }

        val hasNewer = when {
            remoteCode > 0 -> remoteCode > currentCode
            else -> isSemverNewer(remoteName, currentName)
        }

        return AppUpdateInfo(
            versionName = remoteName,
            versionCode = remoteCode,
            downloadUrl = apkUrl,
            releasePageUrl = htmlUrl,
            notes = body.trim(),
            isUpdateAvailable = hasNewer
        )
    }

    internal fun isSemverNewer(remote: String, current: String): Boolean {
        val rParts = remote.split('.').map { it.toIntOrNull() ?: 0 }
        val cParts = current.split('.').map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(rParts.size, cParts.size)
        for (i in 0 until maxLen) {
            val r = rParts.getOrElse(i) { 0 }
            val c = cParts.getOrElse(i) { 0 }
            if (r != c) return r > c
        }
        return false
    }

    fun isInstalledFromPlayStore(context: Context): Boolean {
        return runCatching {
            val installer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                context.packageManager.getInstallSourceInfo(context.packageName).installingPackageName
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getInstallerPackageName(context.packageName)
            }
            installer == "com.android.vending"
        }.getOrDefault(false)
    }
}
