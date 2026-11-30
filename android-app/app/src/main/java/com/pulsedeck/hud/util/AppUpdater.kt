package com.pulsedeck.hud.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

data class UpdateInfo(
    val releaseName: String,
    val publishedAt: String,
    val downloadUrl: String,
    val hasNewerBuild: Boolean
)

private data class GitHubRelease(
    @SerializedName("tag_name") val tagName: String = "",
    @SerializedName("name") val name: String = "",
    @SerializedName("published_at") val publishedAt: String = "",
    @SerializedName("assets") val assets: List<GitHubAsset> = emptyList()
)

private data class GitHubAsset(
    @SerializedName("name") val name: String = "",
    @SerializedName("browser_download_url") val browserDownloadUrl: String = ""
)

object AppUpdater {
    private const val RELEASE_LATEST_API =
        "https://api.github.com/repos/RolandToth4/pulsedeck/releases/latest"
    private const val DIRECT_APK_URL =
        "https://github.com/RolandToth4/pulsedeck/releases/latest/download/PulseDeck.apk"

    private val gson = Gson()
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private fun parseVersionSegments(raw: String): List<Int> {
        val cleaned = raw.trim().removePrefix("v").removePrefix("V")
        return cleaned.split(".", "-", "+")
            .mapNotNull { it.takeWhile(Char::isDigit).toIntOrNull() }
    }

    private fun isVersionNewer(remoteTag: String, localVersion: String): Boolean {
        val remote = parseVersionSegments(remoteTag)
        val local = parseVersionSegments(localVersion)
        if (remote.isEmpty()) return true
        val maxLen = maxOf(remote.size, local.size)
        for (i in 0 until maxLen) {
            val r = remote.getOrElse(i) { 0 }
            val l = local.getOrElse(i) { 0 }
            if (r > l) return true
            if (r < l) return false
        }
        return false
    }

    suspend fun checkForUpdate(currentVersionName: String): UpdateInfo? = withContext(Dispatchers.IO) {
        val release = fetchRelease(RELEASE_LATEST_API) ?: return@withContext null
        val apkAsset = release.assets.firstOrNull { it.name.equals("PulseDeck.apk", ignoreCase = true) }
            ?: release.assets.firstOrNull { it.name.endsWith(".apk", ignoreCase = true) }
        val url = apkAsset?.browserDownloadUrl?.takeIf { it.isNotBlank() } ?: DIRECT_APK_URL
        val displayName = release.tagName.ifBlank { release.name.ifBlank { "latest" } }
        val versionRef = release.tagName.ifBlank { release.name }
        val isNewer = isVersionNewer(versionRef, currentVersionName)
        UpdateInfo(
            releaseName = displayName,
            publishedAt = release.publishedAt,
            downloadUrl = url,
            hasNewerBuild = isNewer
        )
    }

    private fun fetchRelease(apiUrl: String): GitHubRelease? {
        return try {
            val req = Request.Builder()
                .url(apiUrl)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "PulseDeck-Updater")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string() ?: return null
                gson.fromJson(body, GitHubRelease::class.java)
            }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun downloadAndInstall(
        context: Context,
        onProgress: (String) -> Unit
    ) {
        withContext(Dispatchers.Main) {
            onProgress("Checking latest release...")
        }

        val currentVersion = try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""
        } catch (_: Exception) {
            ""
        }

        val info = checkForUpdate(currentVersion)
        if (info != null && !info.hasNewerBuild) {
            withContext(Dispatchers.Main) {
                onProgress("Up to date (${info.releaseName})")
            }
            return
        }

        val targetUrl = info?.downloadUrl ?: DIRECT_APK_URL
        withContext(Dispatchers.Main) {
            try {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                onProgress("Opening ${info?.releaseName ?: "latest APK"} in browser.")
            } catch (e: Exception) {
                onProgress("Update error: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }
}
