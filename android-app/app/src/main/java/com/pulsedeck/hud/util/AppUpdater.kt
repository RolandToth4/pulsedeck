package com.pulsedeck.hud.util

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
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
    private const val RELEASE_TAG_API =
        "https://api.github.com/repos/RolandToth4/pulsedeck/releases/tags/latest"
    private const val RELEASE_LATEST_API =
        "https://api.github.com/repos/RolandToth4/pulsedeck/releases/latest"
    private const val DIRECT_APK_URL =
        "https://github.com/RolandToth4/pulsedeck/releases/download/latest/PulseDeck.apk"

    private val gson = Gson()
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    suspend fun checkForUpdate(currentVersionName: String): UpdateInfo? = withContext(Dispatchers.IO) {
        val release = fetchRelease(RELEASE_TAG_API) ?: fetchRelease(RELEASE_LATEST_API)
        if (release != null) {
            val apkAsset = release.assets.firstOrNull { it.name.equals("PulseDeck.apk", ignoreCase = true) }
                ?: release.assets.firstOrNull { it.name.endsWith(".apk", ignoreCase = true) }
            val url = apkAsset?.browserDownloadUrl?.takeIf { it.isNotBlank() } ?: DIRECT_APK_URL
            val displayName = release.name.ifBlank { release.tagName.ifBlank { "latest" } }
            val isNewer = !displayName.contains(currentVersionName, ignoreCase = true)
            UpdateInfo(
                releaseName = displayName,
                publishedAt = release.publishedAt,
                downloadUrl = url,
                hasNewerBuild = isNewer
            )
        } else {
            null
        }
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
        val candidateUrls = buildList {
            if (info != null) add(info.downloadUrl)
            if (DIRECT_APK_URL !in this) add(DIRECT_APK_URL)
        }

        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        val apkFile = File(updatesDir, "PulseDeck.apk")

        var downloaded = false
        var lastError = "Failed to download update."

        withContext(Dispatchers.IO) {
            for (url in candidateUrls) {
                try {
                    val req = Request.Builder()
                        .url(url)
                        .header("User-Agent", "PulseDeck-Updater")
                        .build()
                    client.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) {
                            lastError = "Download failed (HTTP ${resp.code})"
                            return@use
                        }
                        val body = resp.body ?: run {
                            lastError = "Empty APK response"
                            return@use
                        }

                        if (apkFile.exists()) {
                            apkFile.delete()
                        }

                        val totalBytes = body.contentLength()
                        var bytesReadTotal = 0L
                        var lastReportedPct = -1

                        withContext(Dispatchers.Main) {
                            onProgress("Downloading APK...")
                        }

                        body.byteStream().use { input ->
                            FileOutputStream(apkFile).use { output ->
                                val buffer = ByteArray(16 * 1024)
                                while (true) {
                                    val read = input.read(buffer)
                                    if (read == -1) break
                                    output.write(buffer, 0, read)
                                    bytesReadTotal += read

                                    if (totalBytes > 0) {
                                        val pct = ((bytesReadTotal * 100) / totalBytes).toInt()
                                        if (pct != lastReportedPct && (pct % 5 == 0 || pct == 100)) {
                                            lastReportedPct = pct
                                            withContext(Dispatchers.Main) {
                                                onProgress("Downloading... $pct%")
                                            }
                                        }
                                    }
                                }
                                output.flush()
                            }
                        }

                        if (apkFile.exists() && apkFile.length() > 0) {
                            downloaded = true
                        }
                    }
                } catch (e: Exception) {
                    lastError = "Download error: ${e.message ?: e.javaClass.simpleName}"
                }
                if (downloaded) break
            }
        }

        if (!downloaded || !apkFile.exists() || apkFile.length() <= 0L) {
            withContext(Dispatchers.Main) {
                onProgress(lastError)
            }
            return
        }

        withContext(Dispatchers.Main) {
            try {
                onProgress("Launching installer...")
                val uri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    apkFile
                )
                val installIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(installIntent)
                onProgress("Installer opened.")
            } catch (e: Exception) {
                onProgress("Install error: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }
}
