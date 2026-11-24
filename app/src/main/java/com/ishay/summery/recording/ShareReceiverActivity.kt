package com.ishay.summery.recording

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.widget.Toast
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import androidx.work.Data
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.ishay.summery.R

/**
 * Invisible entry point for ACTION_SEND / SEND_MULTIPLE / VIEW. The import itself runs in [ImportWorker]; this activity
 * stays alive until the worker finishes (bounded) because the sender's temporary read grant dies with the activity.
 */
class ShareReceiverActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())
    private var workInfo: LiveData<WorkInfo?>? = null
    private val observer = Observer<WorkInfo?> { info -> if (info != null && info.state.isFinished) finish() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)

        val uris = extractUris(intent)
        if (uris.isEmpty()) {
            finish()
            return
        }
        if (intent.flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION != 0) {
            for (uri in uris) {
                runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            }
        }

        val request = OneTimeWorkRequest.Builder(ImportWorker::class.java)
            .setInputData(
                Data.Builder()
                    .putStringArray(ImportWorker.KEY_URIS, uris.map { it.toString() }.toTypedArray())
                    .build(),
            )
            .build()
        val manager = WorkManager.getInstance(applicationContext)
        manager.enqueue(request)
        Toast.makeText(this, R.string.rec_toast_importing, Toast.LENGTH_SHORT).show()

        workInfo = manager.getWorkInfoByIdLiveData(request.id).also { it.observeForever(observer) }
        handler.postDelayed({ finish() }, MAX_WAIT_MS)
    }

    override fun onDestroy() {
        workInfo?.removeObserver(observer)
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun extractUris(intent: Intent): List<Uri> {
        val found = LinkedHashSet<Uri>()
        when (intent.action) {
            Intent.ACTION_SEND -> streamExtra(intent)?.let(found::add)
            Intent.ACTION_SEND_MULTIPLE -> found.addAll(streamListExtra(intent))
            Intent.ACTION_VIEW -> intent.data?.let(found::add)
        }
        val clip = intent.clipData
        if (found.isEmpty() && clip != null) {
            for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let(found::add)
        }
        return found.toList()
    }

    private fun streamExtra(intent: Intent): Uri? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }

    private fun streamListExtra(intent: Intent): List<Uri> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
        }

    private companion object {
        const val MAX_WAIT_MS = 90_000L
    }
}
