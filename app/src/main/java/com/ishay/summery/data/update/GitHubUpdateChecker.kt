package com.ishay.summery.data.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import com.ishay.summery.BuildConfig
import com.ishay.summery.R
import com.ishay.summery.domain.AppUpdate
import com.ishay.summery.domain.UpdateChecker
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

@Serializable
private data class Release(
    @SerialName("tag_name") val tagName: String,
    val name: String? = null,
    val assets: List<Asset> = emptyList(),
)

@Serializable
private data class Asset(
    val name: String,
    @SerialName("browser_download_url") val downloadUrl: String,
)

private val releaseJson = Json { ignoreUnknownKeys = true }

/**
 * Reads the latest GitHub Release of the public repo. The release tag is `build-<versionCode>`; the release's
 * `.apk` asset is downloaded and handed to the system installer. No sign-in needed.
 */
@Singleton
class GitHubUpdateChecker @Inject constructor(
    @ApplicationContext private val context: Context,
    @Named("download") private val client: OkHttpClient,
) : UpdateChecker {

    /** Download url of the asset found by the last [check]; null when that check found no update. */
    @Volatile private var apkUrl: String? = null

    override suspend fun check(): AppUpdate? {
        apkUrl = null
        return try {
            val release = fetchLatestRelease() ?: return null
            val versionCode = release.tagName.removePrefix("build-").toIntOrNull() ?: return null
            if (versionCode <= BuildConfig.VERSION_CODE) return null
            val asset = release.assets.firstOrNull { it.name.endsWith(".apk") } ?: return null
            apkUrl = asset.downloadUrl
            AppUpdate("${release.name.orEmpty().ifBlank { release.tagName }} ($versionCode)")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    override suspend fun install(): Result<Unit> {
        val url = apkUrl ?: return Result.failure(Exception(context.getString(R.string.upd_not_checked)))
        if (!context.packageManager.canRequestPackageInstalls()) {
            val settings = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + context.packageName))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(settings)
            return Result.failure(Exception(context.getString(R.string.upd_allow_installs)))
        }
        return try {
            val file = withContext(Dispatchers.IO) { downloadApk(url) }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
            val view = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, APK_MIME)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(view)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(Exception(context.getString(R.string.upd_install_failed), e))
        }
    }

    private suspend fun fetchLatestRelease(): Release? = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(LATEST_RELEASE_URL)
            .header("Accept", "application/vnd.github+json")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) null
            else releaseJson.decodeFromString<Release>(response.body?.string().orEmpty())
        }
    }

    /** Streams the asset into cache/updates/update.apk, replacing any previous download. Deletes the partial file on failure. */
    private fun downloadApk(url: String): File {
        val file = File(context.cacheDir, "updates/update.apk")
        file.parentFile?.mkdirs()
        try {
            val request = Request.Builder().url(url).build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                val body = response.body ?: throw IOException("Empty download")
                file.outputStream().use { out -> body.byteStream().use { it.copyTo(out) } }
            }
        } catch (e: Exception) {
            file.delete()
            throw e
        }
        return file
    }

    private companion object {
        const val LATEST_RELEASE_URL = "https://api.github.com/repos/ishay320/summery/releases/latest"
        const val APK_MIME = "application/vnd.android.package-archive"
    }
}
