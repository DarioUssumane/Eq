package com.example.updater

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.Immutable
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

@Immutable
data class AvailableUpdate(
    val versionName: String,
    val versionCode: Int,
    val downloadUrl: String,
    val isZipArtifact: Boolean,
    val isGitHubApiAsset: Boolean,
    val releaseNotes: String,
    val htmlUrl: String,
    val fileSizeBytes: Long,
)

sealed interface UpdateCheckResult {
    data class Found(val update: AvailableUpdate) : UpdateCheckResult
    data class NoRelease(val reason: String) : UpdateCheckResult
}

/**
 * Checks GitHub Releases (or latest successful Actions APK artifact as fallback), compares the
 * remote version against the installed app version, downloads safely into cacheDir/updates/,
 * verifies EQualizer's package ID, and opens Android's native install prompt.
 */
class AppUpdater {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(false)
        .build()

    private fun apiRequest(url: String, token: String, accept: String = "application/vnd.github+json"): Request.Builder {
        require(url.startsWith("https://api.github.com/")) { "Blocked non-GitHub endpoint" }
        val builder = Request.Builder()
            .url(url)
            .header("Accept", accept)
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "EQualizer-Updater")
        if (token.trim().isNotEmpty()) {
            builder.header("Authorization", "Bearer ${token.trim()}")
        }
        return builder
    }

    suspend fun checkLatestUpdate(config: UpdateSourceConfig): Result<UpdateCheckResult> = withContext(Dispatchers.IO) {
        runCatching {
            require(config.isConfigured) { "Enter a GitHub repository as owner/repo." }
            // Prefer GitHub Releases (works with zero token on public repos!)
            val releaseUpdate = fetchLatestRelease(config) ?: fetchFirstReleaseWithApk(config)
            if (releaseUpdate != null) return@runCatching UpdateCheckResult.Found(releaseUpdate)

            // Fallback: check latest successful Actions build run (requires token to download artifact zips)
            val artifactUpdate = fetchLatestWorkflowArtifact(config)
            if (artifactUpdate != null) return@runCatching UpdateCheckResult.Found(artifactUpdate)

            // Give the user the exact reason from GitHub's API instead of a generic error
            UpdateCheckResult.NoRelease(diagnoseMissingRelease(config))
        }
    }

    private fun fetchLatestRelease(config: UpdateSourceConfig): AvailableUpdate? {
        val url = "https://api.github.com/repos/${config.owner}/${config.repoName}/releases/latest"
        return client.newCall(apiRequest(url, config.token).get().build()).execute().use { resp ->
            if (resp.code == 404) return@use null
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("GitHub returned ${resp.code}: ${extractMessage(body)}")
            }
            parseReleaseObject(JSONObject(body), config)
        }
    }

    private fun fetchFirstReleaseWithApk(config: UpdateSourceConfig): AvailableUpdate? {
        val url = "https://api.github.com/repos/${config.owner}/${config.repoName}/releases?per_page=10"
        return client.newCall(apiRequest(url, config.token).get().build()).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val arr = JSONArray(resp.body?.string().orEmpty())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                if (obj.optBoolean("draft", false)) continue
                parseReleaseObject(obj, config)?.let { return@use it }
            }
            null
        }
    }

    private fun parseReleaseObject(json: JSONObject, config: UpdateSourceConfig): AvailableUpdate? {
        val tag = json.optString("tag_name").trim()
        val cleanVersion = tag.removePrefix("v").removePrefix("V").ifBlank { tag }
        val notes = json.optString("body").trim()
        val htmlUrl = json.optString("html_url").trim()
        val parsedCode = parseVersionCode(cleanVersion, notes)
        val assets = json.optJSONArray("assets") ?: JSONArray()
        var apkAssetUrl = ""
        var apkAssetSize = 0L
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name")
            if (name.endsWith(".apk", ignoreCase = true)) {
                apkAssetUrl = if (config.token.isNotBlank()) {
                    asset.optString("url")
                } else {
                    asset.optString("browser_download_url")
                }
                apkAssetSize = asset.optLong("size", 0L)
                break
            }
        }
        if (apkAssetUrl.isBlank()) return null
        return AvailableUpdate(
            versionName = cleanVersion.ifBlank { "latest" },
            versionCode = parsedCode,
            downloadUrl = apkAssetUrl,
            isZipArtifact = false,
            isGitHubApiAsset = config.token.isNotBlank(),
            releaseNotes = notes.ifBlank { "New build ready from ${config.repo}." },
            htmlUrl = htmlUrl,
            fileSizeBytes = apkAssetSize,
        )
    }

    private fun fetchLatestWorkflowArtifact(config: UpdateSourceConfig): AvailableUpdate? {
        if (config.token.isBlank()) return null
        val runsUrl = "https://api.github.com/repos/${config.owner}/${config.repoName}/actions/runs?status=success&per_page=10"
        val runObj = client.newCall(apiRequest(runsUrl, config.token).get().build()).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("workflow_runs") ?: return@use null
            if (arr.length() == 0) null else arr.optJSONObject(0)
        } ?: return null

        val runId = runObj.optLong("id", 0L)
        if (runId <= 0L) return null
        val runNumber = runObj.optInt("run_number", 0)
        val htmlUrl = runObj.optString("html_url")
        val commitMsg = runObj.optJSONObject("head_commit")?.optString("message")?.lineSequence()?.firstOrNull().orEmpty()

        val artifactsUrl = "https://api.github.com/repos/${config.owner}/${config.repoName}/actions/runs/$runId/artifacts"
        val artifact = client.newCall(apiRequest(artifactsUrl, config.token).get().build()).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("artifacts") ?: return@use null
            var chosen: JSONObject? = null
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                if (!item.optBoolean("expired", false)) {
                    val name = item.optString("name")
                    if (name == "equalizer-apk" || name.contains("apk", ignoreCase = true)) {
                        chosen = item
                        break
                    }
                    if (chosen == null) chosen = item
                }
            }
            chosen
        } ?: return null

        val artifactId = artifact.optLong("id", 0L)
        if (artifactId <= 0L) return null
        val zipUrl = "https://api.github.com/repos/${config.owner}/${config.repoName}/actions/artifacts/$artifactId/zip"
        return AvailableUpdate(
            versionName = "1.$runNumber",
            versionCode = runNumber + 1,
            downloadUrl = zipUrl,
            isZipArtifact = true,
            isGitHubApiAsset = true,
            releaseNotes = commitMsg.ifBlank { "Successful cloud build #$runNumber." },
            htmlUrl = htmlUrl,
            fileSizeBytes = artifact.optLong("size_in_bytes", 0L),
        )
    }

    private fun diagnoseMissingRelease(config: UpdateSourceConfig): String {
        val repoUrl = "https://api.github.com/repos/${config.owner}/${config.repoName}"
        val repoCode = runCatching {
            client.newCall(apiRequest(repoUrl, config.token).get().build()).execute().use { it.code }
        }.getOrDefault(0)
        if (repoCode == 404) {
            return if (config.token.isBlank()) {
                "Repository not found or it is private. Add a read-only GitHub token below."
            } else {
                "Repository not found or token lacks access to ${config.repo}."
            }
        }
        val runsUrl = "https://api.github.com/repos/${config.owner}/${config.repoName}/actions/runs?per_page=3"
        return runCatching {
            client.newCall(apiRequest(runsUrl, config.token).get().build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@use "No APK release found yet. Check GitHub Releases or Actions."
                }
                val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("workflow_runs")
                if (arr == null || arr.length() == 0) {
                    return@use "No GitHub Actions builds found yet. Push to GitHub so the workflow builds and publishes an APK."
                }
                val latest = arr.optJSONObject(0) ?: return@use "No APK release found yet."
                val runNum = latest.optInt("run_number", 0)
                val status = latest.optString("status")
                val conclusion = latest.optString("conclusion")
                when {
                    status == "in_progress" || status == "queued" ->
                        "GitHub build #$runNum is still running ($status). Check again in a couple minutes."
                    conclusion == "failure" ->
                        "Latest GitHub build #$runNum failed. Open the Actions tab on GitHub to view the error."
                    conclusion == "success" && config.token.isBlank() ->
                        "Build #$runNum succeeded, but no Release APK was published. Enable Read & write workflow permissions in GitHub or add a token below."
                    else ->
                        "No APK release found yet. Push the latest code so the build workflow creates a release."
                }
            }
        }.getOrDefault("No APK release found yet. Push to GitHub so the build workflow creates a release.")
    }

    suspend fun downloadAndVerifyApk(
        context: Context,
        config: UpdateSourceConfig,
        update: AvailableUpdate,
        onProgress: (Float) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val baseDir = updatesDir(context)
            baseDir.listFiles()?.forEach { it.delete() }

            val req = if (update.isGitHubApiAsset) {
                val accept = if (update.isZipArtifact) "application/vnd.github+json" else "application/octet-stream"
                apiRequest(update.downloadUrl, config.token, accept = accept).get().build()
            } else {
                require(update.downloadUrl.startsWith("https://")) { "Blocked insecure download URL" }
                Request.Builder()
                    .url(update.downloadUrl)
                    .header("User-Agent", "EQualizer-Updater")
                    .get()
                    .build()
            }

            val targetFile = File(baseDir, if (update.isZipArtifact) "update.zip" else "equalizer-update.apk")
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Download failed (HTTP ${resp.code}).")
                }
                val body = resp.body ?: throw IllegalStateException("Empty download response.")
                val total = if (body.contentLength() > 0L) body.contentLength() else update.fileSizeBytes
                body.byteStream().use { input ->
                    FileOutputStream(targetFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        var copied = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            copied += read
                            if (total > 0L) {
                                onProgress((copied.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                            }
                        }
                    }
                }
                onProgress(1f)
            }

            val apkFile = if (update.isZipArtifact) {
                extractApkSafely(baseDir, targetFile)
            } else {
                targetFile
            }

            verifyPackageMatches(context, apkFile)
            apkFile
        }
    }

    private fun extractApkSafely(baseDir: File, zipFile: File): File {
        val baseCanonical = baseDir.canonicalPath + File.separator
        var extractedApk: File? = null
        ZipInputStream(FileInputStream(zipFile)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                if (!entry.isDirectory && entry.name.endsWith(".apk", ignoreCase = true)) {
                    val safeName = File(entry.name).name.ifBlank { "equalizer-update.apk" }
                    val outFile = File(baseDir, safeName)
                    require(outFile.canonicalPath.startsWith(baseCanonical)) {
                        "Blocked unsafe archive path."
                    }
                    FileOutputStream(outFile).use { fos -> zis.copyTo(fos) }
                    extractedApk = outFile
                }
                zis.closeEntry()
            }
        }
        zipFile.delete()
        return extractedApk ?: throw IllegalStateException("No APK found inside build artifact.")
    }

    private fun verifyPackageMatches(context: Context, apkFile: File) {
        val pm = context.packageManager
        val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.PackageInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(apkFile.absolutePath, 0)
        } ?: throw IllegalStateException("Downloaded APK is invalid or corrupted.")

        require(pkgInfo.packageName == context.packageName) {
            "Package mismatch: expected ${context.packageName}, got ${pkgInfo.packageName}."
        }
    }

    private fun parseVersionCode(versionName: String, notes: String): Int {
        VERSION_CODE_NOTE_REGEX.find(notes)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
        val parts = versionName.split('.').mapNotNull { it.toIntOrNull() }
        return when {
            parts.size >= 2 -> parts[0] * 1000 + parts[1]
            parts.size == 1 -> parts[0]
            else -> 0
        }
    }

    private fun extractMessage(body: String): String = runCatching {
        JSONObject(body).optString("message").ifBlank { body.take(120) }
    }.getOrDefault(body.take(120))

    companion object {
        private val VERSION_CODE_NOTE_REGEX = Regex("versionCode\\s+(\\d+)", RegexOption.IGNORE_CASE)
        private const val UPDATES_DIR = "updates"

        fun updatesDir(context: Context): File =
            File(context.cacheDir, UPDATES_DIR).apply { mkdirs() }

        fun canInstallPackages(context: Context): Boolean =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.packageManager.canRequestPackageInstalls()
            } else {
                true
            }

        fun openInstallPermissionSettings(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val intent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
            }
        }

        fun launchInstallerPrompt(context: Context, apkFile: File): Result<Unit> = runCatching {
            val baseCanonical = updatesDir(context).canonicalPath + File.separator
            require(apkFile.exists() && apkFile.canonicalPath.startsWith(baseCanonical)) {
                "Update file is missing."
            }
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.updater.fileprovider",
                apkFile,
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }

        fun isNewerVersion(installedCode: Int, installedName: String, candidate: AvailableUpdate): Boolean {
            if (candidate.versionCode > installedCode) return true
            if (candidate.versionCode > 0 && candidate.versionCode < installedCode) return false
            return compareSemver(candidate.versionName, installedName) > 0
        }

        private fun compareSemver(remote: String, local: String): Int {
            val r = remote.split('.').mapNotNull { it.toIntOrNull() }
            val l = local.split('.').mapNotNull { it.toIntOrNull() }
            val maxLen = maxOf(r.size, l.size)
            for (i in 0 until maxLen) {
                val rv = r.getOrElse(i) { 0 }
                val lv = l.getOrElse(i) { 0 }
                if (rv != lv) return rv.compareTo(lv)
            }
            return 0
        }
    }
}
