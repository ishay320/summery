package com.ishay.summery.models

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.ishay.summery.domain.DownloadState
import com.ishay.summery.domain.DownloadStatus
import com.ishay.summery.domain.InstalledModel
import com.ishay.summery.domain.ModelManager
import com.ishay.summery.domain.ModelSpec
import com.ishay.summery.domain.SettingsRepository
import com.ishay.summery.domain.ModelKind
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ModelManagerImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: ModelStore,
    private val states: DownloadStateStore,
    private val settings: SettingsRepository,
) : ModelManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override val catalog: List<ModelSpec> get() = store.catalog

    override fun observeInstalled(): Flow<List<InstalledModel>> = store.installed

    override fun observeDownloads(): Flow<Map<String, DownloadState>> = states.states

    override fun enqueueDownload(modelId: String) {
        val spec = store.find(modelId) ?: return
        states.set(DownloadState(modelId, DownloadStatus.QUEUED, store.downloadedBytes(spec), spec.sizeBytes))
        scope.launch {
            val unmetered = settings.current().wifiOnlyDownloads
            val request = OneTimeWorkRequestBuilder<ModelDownloadWorker>()
                .setInputData(workDataOf(ModelDownloadWorker.KEY_MODEL_ID to modelId))
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(if (unmetered) NetworkType.UNMETERED else NetworkType.CONNECTED)
                        .setRequiresStorageNotLow(true)
                        .build(),
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork(ModelDownloadWorker.workName(modelId), ExistingWorkPolicy.KEEP, request)
        }
    }

    override fun cancelDownload(modelId: String) {
        WorkManager.getInstance(context).cancelUniqueWork(ModelDownloadWorker.workName(modelId))
        states.clear(modelId)
    }

    override suspend fun delete(modelId: String) {
        cancelDownload(modelId)
        withContext(Dispatchers.IO) {
            store.deleteFiles(modelId)
            store.refresh()
        }
        settings.update { s ->
            val others = store.installed.value.filter { it.id != modelId }
            fun next(kind: ModelKind) = others.firstOrNull { store.find(it.id)?.kind == kind }?.id
            var r = s
            if (r.activeModelId == modelId) r = r.copy(activeModelId = next(ModelKind.WHISPER))
            if (r.diarization.segmentationModelId == modelId) {
                r = r.copy(diarization = r.diarization.copy(segmentationModelId = next(ModelKind.SPEAKER_SEGMENTATION)))
            }
            if (r.diarization.embeddingModelId == modelId) {
                r = r.copy(diarization = r.diarization.copy(embeddingModelId = next(ModelKind.SPEAKER_EMBEDDING)))
            }
            if (r.zipformerModelId == modelId) r = r.copy(zipformerModelId = next(ModelKind.ASR_ZIPFORMER))
            r
        }
    }

    override suspend fun pathOf(modelId: String): String? = withContext(Dispatchers.IO) {
        store.refresh()
        store.installed.value.firstOrNull { it.id == modelId }?.path
    }

    override suspend fun activeModelPath(): String? {
        val id = settings.current().activeModelId ?: return null
        return withContext(Dispatchers.IO) {
            store.refresh()
            store.installed.value.firstOrNull { it.id == id }?.path
        }
    }

    override suspend fun addCustom(label: String, url: String, sizeBytes: Long): ModelSpec =
        withContext(Dispatchers.IO) { store.addCustom(label, url, sizeBytes) }
}
