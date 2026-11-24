package com.ishay.summery.recording

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.ishay.summery.R
import com.ishay.summery.domain.RecordingImporter
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Imports the uris shared into the app ([ShareReceiverActivity]); input key [KEY_URIS]. */
@HiltWorker
class ImportWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val importer: RecordingImporter,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val uris = inputData.getStringArray(KEY_URIS) ?: return Result.failure()
        var imported = 0
        var duplicates = 0
        var failure: String? = null
        for (raw in uris) {
            try {
                importer.import(Uri.parse(raw))
                imported++
            } catch (e: DuplicateImportException) {
                duplicates++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = e.message ?: e.javaClass.simpleName
            }
        }
        val message = when {
            failure != null -> applicationContext.getString(R.string.rec_toast_import_failed, failure)
            imported > 0 -> applicationContext.getString(R.string.rec_toast_imported, imported)
            else -> applicationContext.getString(R.string.rec_toast_import_duplicates, duplicates)
        }
        withContext(Dispatchers.Main) { Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show() }
        return Result.success()
    }

    companion object {
        const val KEY_URIS = "uris"
    }
}
