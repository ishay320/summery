package com.ishay.summery.data.feedback

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.Base64
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.ishay.summery.data.await
import com.ishay.summery.domain.FeedbackRepository
import com.ishay.summery.domain.FeedbackType
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayOutputStream
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException

@Singleton
class FirestoreFeedbackRepository @Inject constructor(
    @ApplicationContext private val context: Context,
) : FeedbackRepository {

    override suspend fun send(type: FeedbackType, text: String, photo: Uri?): Result<Unit> {
        val body = text.trim()
        if (body.isEmpty() || body.length > MAX_LENGTH) {
            return Result.failure(IllegalArgumentException("Feedback must be 1 to $MAX_LENGTH characters."))
        }
        val encodedPhoto = if (photo == null) {
            null
        } else {
            try {
                withContext(Dispatchers.IO) { encodePhoto(photo) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return Result.failure(Exception("Could not process the selected photo. Try a different one.", e))
            }
        }
        val doc = buildMap {
            put("type", type.name)
            put("text", body)
            put("appVersion", context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty())
            put("deviceModel", "${Build.MANUFACTURER} ${Build.MODEL}".trim().take(100))
            put("androidVersion", Build.VERSION.RELEASE.orEmpty().take(32))
            put("sdkInt", Build.VERSION.SDK_INT)
            put("createdAt", FieldValue.serverTimestamp())
            if (encodedPhoto != null) put("photo", encodedPhoto)
        }
        return try {
            withTimeout(TIMEOUT_MS) {
                FirebaseFirestore.getInstance().collection("feedback").add(doc).await()
            }
            Result.success(Unit)
        } catch (e: TimeoutCancellationException) {
            Result.failure(Exception("Sending timed out. Check your connection and try again."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(Exception(e.message ?: "Could not send feedback.", e))
        }
    }

    /** Decodes (applying EXIF rotation), downscales and JPEG-compresses [uri] to a base64 string of at most [MAX_JPEG_BYTES] bytes. Blocking; call off the main thread. */
    private fun encodePhoto(uri: Uri): String {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        var current = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val longest = maxOf(info.size.width, info.size.height)
            val scale = if (longest > MAX_SIDE_PX) MAX_SIDE_PX.toFloat() / longest else 1f
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetSize(
                (info.size.width * scale).toInt().coerceAtLeast(1),
                (info.size.height * scale).toInt().coerceAtLeast(1),
            )
        }

        var quality = START_QUALITY
        var bytes = compress(current, quality)
        while (bytes.size > MAX_JPEG_BYTES && quality > MIN_QUALITY) {
            quality = maxOf(MIN_QUALITY, quality - QUALITY_STEP)
            bytes = compress(current, quality)
        }
        while (bytes.size > MAX_JPEG_BYTES) {
            val smaller = Bitmap.createScaledBitmap(
                current,
                (current.width * SHRINK_FACTOR).toInt().coerceAtLeast(1),
                (current.height * SHRINK_FACTOR).toInt().coerceAtLeast(1),
                true,
            )
            if (smaller.width <= MIN_SIDE_PX || smaller.height <= MIN_SIDE_PX) throw IOException("Photo is too large.")
            current.recycle()
            current = smaller
            bytes = compress(current, MIN_QUALITY)
        }
        current.recycle()
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    private fun compress(bitmap: Bitmap, quality: Int): ByteArray {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
        return out.toByteArray()
    }

    private companion object {
        const val MAX_LENGTH = 2000
        const val TIMEOUT_MS = 15_000L
        const val MAX_SIDE_PX = 1280
        const val MIN_SIDE_PX = 16
        const val MAX_JPEG_BYTES = 650_000
        const val START_QUALITY = 80
        const val MIN_QUALITY = 30
        const val QUALITY_STEP = 10
        const val SHRINK_FACTOR = 0.8f
    }
}
