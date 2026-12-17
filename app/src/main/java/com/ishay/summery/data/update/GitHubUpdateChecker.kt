package com.ishay.summery.data.update

import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.util.Log
import com.ishay.summery.R
import com.ishay.summery.domain.AppUpdate
import com.ishay.summery.domain.UpdateChecker
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request

@Serializable
private data class Release(
    @SerialName("tag_name") val tagName: String,
    val name: String? = null,
    val body: String? = null,
    val assets: List<Asset> = emptyList(),
)

@Serializable
private data class Asset(
    val name: String,
    @SerialName("browser_download_url") val downloadUrl: String,
    val size: Long = 0,
)

/** The release found by the last [GitHubUpdateChecker.check]: its build number and the APK asset to download. */
private data class Found(val versionCode: Int, val asset: Asset)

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

    /** HTTP/1.1 without a call timeout: large downloads over HTTP/2 were failing with stream resets. */
    private val downloadClient: OkHttpClient = client.newBuilder()
        .protocols(listOf(Protocol.HTTP_1_1))
        .readTimeout(2, TimeUnit.MINUTES)
        .callTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    /** The release found by the last [check]; null when that check found no update. */
    @Volatile private var found: Found? = null

    /** Read at runtime: BuildConfig.VERSION_CODE is inlined at compile time and goes stale in incremental builds. */
    private fun installedVersionCode(): Int =
        context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode.toInt()

    /** The release name without a trailing build number, e.g. "1.3 (4)" -> "1.3". */
    private fun versionLabel(release: Release): String =
        release.name.orEmpty().replace(TRAILING_BUILD_NUMBER, "").ifBlank { release.tagName }

    override suspend fun check(): AppUpdate? {
        found = null
        return try {
            val release = fetchLatestRelease() ?: return null
            val versionCode = release.tagName.removePrefix("build-").toIntOrNull() ?: return null
            if (versionCode <= installedVersionCode()) return null
            val asset = release.assets.firstOrNull { it.name.endsWith(".apk") } ?: return null
            found = Found(versionCode, asset)
            AppUpdate(versionLabel(release), asset.size, release.body.orEmpty().trim())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Update check failed", e)
            null
        }
    }

    override suspend fun download(onProgress: (Long, Long) -> Unit): Result<Unit> {
        val asset = found?.asset ?: return Result.failure(Exception(context.getString(R.string.upd_not_checked)))
        return try {
            withContext(Dispatchers.IO) { fetchApk(asset, onProgress) }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Update download failed", e)
            Result.failure(Exception(describe(context.getString(R.string.upd_download_failed), e), e))
        }
    }

    override suspend fun install(): Result<Unit> {
        val apk = apkFile()
        if (!apk.isFile) return Result.failure(Exception(context.getString(R.string.upd_not_downloaded)))
        if (!context.packageManager.canRequestPackageInstalls()) {
            val settings = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + context.packageName))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(settings)
            return Result.failure(Exception(context.getString(R.string.upd_allow_installs)))
        }
        return withContext(Dispatchers.IO) {
            try {
                val installer = context.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                    .apply { setSize(apk.length()) }
                val sessionId = installer.createSession(params)
                installer.openSession(sessionId).use { session ->
                    try {
                        session.openWrite(APK_NAME, 0, apk.length()).use { out ->
                            apk.inputStream().use { it.copyTo(out, BUFFER_SIZE) }
                            session.fsync(out)
                        }
                        val receiver = Intent(context, UpdateInstallReceiver::class.java).setPackage(context.packageName)
                        val pending = PendingIntent.getBroadcast(
                            context,
                            sessionId,
                            receiver,
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                        )
                        session.commit(pending.intentSender)
                    } catch (e: Throwable) {
                        session.abandon()
                        throw e
                    }
                }
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Could not install the update", e)
                Result.failure(Exception(describe(context.getString(R.string.upd_install_error), e), e))
            }
        }
    }

    override suspend fun saveToDownloads(): Result<String> {
        val versionCode = found?.versionCode ?: return Result.failure(Exception(context.getString(R.string.upd_not_checked)))
        return withContext(Dispatchers.IO) {
            val source = apkFile()
            if (!source.isFile) return@withContext Result.failure(Exception(context.getString(R.string.upd_not_downloaded)))
            val resolver = context.contentResolver
            var pending: Uri? = null
            try {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, "summery-$versionCode.apk")
                    put(MediaStore.Downloads.MIME_TYPE, APK_MIME)
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IOException("MediaStore returned no row")
                pending = uri
                resolver.openOutputStream(uri)?.use { out -> source.inputStream().use { it.copyTo(out) } }
                    ?: throw IOException("Could not open $uri for writing")
                resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
                val name = resolver.query(uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
                Result.success(name ?: "summery-$versionCode.apk")
            } catch (e: Exception) {
                pending?.let { resolver.delete(it, null, null) }
                if (e is CancellationException) throw e
                Log.e(TAG, "Saving the update to Downloads failed", e)
                Result.failure(Exception(describe(context.getString(R.string.upd_save_failed), e), e))
            }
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

    /**
     * Streams the asset into `updates/update.apk.part`, then renames it to `update.apk`. A complete `update.apk` of the
     * asset's size is reused. Deletes the partial file on any failure.
     */
    private suspend fun fetchApk(asset: Asset, onProgress: (Long, Long) -> Unit) {
        val dir = updatesDir().apply { mkdirs() }
        val apk = apkFile()
        if (asset.size > 0 && apk.length() == asset.size) {
            onProgress(asset.size, asset.size)
            return
        }
        val part = File(dir, PART_NAME)
        try {
            val request = Request.Builder().url(asset.downloadUrl).build()
            downloadClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                val body = response.body ?: throw IOException("Empty download")
                val total = body.contentLength()
                var read = 0L
                var lastReport = System.currentTimeMillis()
                part.outputStream().use { out ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(BUFFER_SIZE)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buffer)
                            if (n == -1) break
                            out.write(buffer, 0, n)
                            read += n
                            val now = System.currentTimeMillis()
                            if (now - lastReport >= PROGRESS_INTERVAL_MS) {
                                lastReport = now
                                onProgress(read, total)
                            }
                        }
                    }
                }
                if (total >= 0 && read != total) throw IOException("Incomplete download: $read of $total bytes")
                onProgress(read, total)
            }
            apk.delete()
            if (!part.renameTo(apk)) throw IOException("Could not rename ${part.name} to ${apk.name}")
        } catch (e: Throwable) {
            part.delete()
            throw e
        }
    }

    private fun updatesDir(): File = File(context.cacheDir, "updates")

    private fun apkFile(): File = File(updatesDir(), APK_NAME)

    private fun describe(generic: String, e: Throwable): String = "$generic: ${e.javaClass.simpleName}: ${e.message}"

    private companion object {
        const val TAG = "GitHubUpdate"
        const val LATEST_RELEASE_URL = "https://api.github.com/repos/ishay320/summery/releases/latest"
        const val APK_MIME = "application/vnd.android.package-archive"
        val TRAILING_BUILD_NUMBER = Regex("""\s*\(\d+\)$""")
        const val APK_NAME = "update.apk"
        const val PART_NAME = "update.apk.part"
        const val BUFFER_SIZE = 64 * 1024
        const val PROGRESS_INTERVAL_MS = 250L
    }
}
