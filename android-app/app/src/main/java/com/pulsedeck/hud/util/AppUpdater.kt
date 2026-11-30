package com.pulsedeck.hud.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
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
    private const val RELEASE_LATEST_API =
        "https://api.github.com/repos/RolandToth4/pulsedeck/releases/latest"
    private const val DIRECT_APK_URL =
        "https://github.com/RolandToth4/pulsedeck/releases/latest/download/PulseDeck.apk"

    private val gson = Gson()
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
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
        val label = info?.releaseName ?: "latest"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            withContext(Dispatchers.Main) {
                onProgress("Allow 'Install unknown apps', then tap Update again.")
                try {
                    val permIntent = Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${context.packageName}")
                    ).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(permIntent)
                } catch (e: Exception) {
                    onProgress("Enable unknown app installs in Settings (${e.message ?: "error"})")
                }
            }
            return
        }

        val apkFile = withContext(Dispatchers.IO) {
            try {
                val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
                val finalApk = File(updatesDir, "PulseDeck.apk")
                val tmpApk = File(updatesDir, "PulseDeck.apk.tmp")
                if (tmpApk.exists()) tmpApk.delete()

                val req = Request.Builder()
                    .url(targetUrl)
                    .header("User-Agent", "PulseDeck-Updater")
                    .build()

                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        withContext(Dispatchers.Main) {
                            onProgress("Download failed (HTTP ${resp.code})")
                        }
                        return@withContext null
                    }
                    val body = resp.body ?: run {
                        withContext(Dispatchers.Main) {
                            onProgress("Download failed (empty body)")
                        }
                        return@withContext null
                    }
                    val totalBytes = body.contentLength()
                    var downloaded = 0L
                    var lastPct = -1
                    var lastUiUpdateMs = 0L

                    body.byteStream().use { input ->
                        FileOutputStream(tmpApk).use { output ->
                            val buf = ByteArray(16 * 1024)
                            while (true) {
                                val read = input.read(buf)
                                if (read == -1) break
                                output.write(buf, 0, read)
                                downloaded += read

                                val nowMs = System.currentTimeMillis()
                                if (totalBytes > 0) {
                                    val pct = ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                    if ((pct - lastPct >= 5 || pct == 100) && (nowMs - lastUiUpdateMs >= 250L || pct == 100)) {
                                        lastPct = pct
                                        lastUiUpdateMs = nowMs
                                        withContext(Dispatchers.Main) {
                                            onProgress("Downloading $label ($pct%)")
                                        }
                                    }
                                } else if (nowMs - lastUiUpdateMs >= 400L) {
                                    lastUiUpdateMs = nowMs
                                    val mb = downloaded / (1024.0 * 1024.0)
                                    withContext(Dispatchers.Main) {
                                        onProgress(String.format("Downloading %s (%.1f MB)", label, mb))
                                    }
                                }
                            }
                            output.flush()
                        }
                    }

                    if (finalApk.exists()) finalApk.delete()
                    if (!tmpApk.renameTo(finalApk)) {
                        tmpApk.copyTo(finalApk, overwrite = true)
                        tmpApk.delete()
                    }
                    finalApk
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    onProgress("Update error: ${e.message ?: e.javaClass.simpleName}")
                }
                null
            }
        } ?: return

        withContext(Dispatchers.Main) {
            try {
                val apkUri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    apkFile
                )
                val installIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(apkUri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(installIntent)
                onProgress("Ready to install $label")
            } catch (e: Exception) {
                onProgress("Install prompt error: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }
}
