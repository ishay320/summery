package com.ishay.summery.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.ishay.summery.data.di.SettingsStore
import com.ishay.summery.domain.AppSettings
import com.ishay.summery.domain.AutoProcess
import com.ishay.summery.domain.ImportRules
import com.ishay.summery.domain.ModelPrice
import com.ishay.summery.domain.ProviderConfig
import com.ishay.summery.domain.SettingsRepository
import com.ishay.summery.domain.TranscriptionEngine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SettingsRepositoryImpl @Inject constructor(
    @SettingsStore private val store: DataStore<Preferences>,
) : SettingsRepository {

    override val settings: Flow<AppSettings> = store.data
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map { it.toSettings() }

    override suspend fun current(): AppSettings = settings.first()

    override suspend fun update(transform: (AppSettings) -> AppSettings) {
        store.edit { prefs -> prefs.write(transform(prefs.toSettings())) }
    }

    private object Keys {
        val activeModelId = stringPreferencesKey("activeModelId")
        val wifiOnlyDownloads = booleanPreferencesKey("wifiOnlyDownloads")
        val whisperThreads = intPreferencesKey("whisperThreads")
        val whisperUseGpu = booleanPreferencesKey("whisperUseGpu")
        val transcriptionEngine = stringPreferencesKey("transcriptionEngine")
        val zipformerModelId = stringPreferencesKey("zipformerModelId")
        val liveTranscribe = booleanPreferencesKey("liveTranscribe")
        val autoSubtitle = booleanPreferencesKey("autoSubtitle")
        val digestDayTemplate = stringPreferencesKey("digestDayTemplate")
        val digestPersonTemplate = stringPreferencesKey("digestPersonTemplate")
        val language = stringPreferencesKey("language")
        val glossary = stringPreferencesKey("glossary")
        val watchedFolderUri = stringPreferencesKey("watchedFolderUri")
        val watchedFolderUris = stringSetPreferencesKey("watchedFolderUris")
        // watchedFolderUri above is the legacy single-folder key: read as fallback only, removed on write.
        val watchedFolderTags = stringPreferencesKey("watchedFolderTags")
        val watchedFolderPresets = stringPreferencesKey("watchedFolderPresets")
        val importMinDurationSec = intPreferencesKey("importMinDurationSec")
        val importOnlyCallers = stringPreferencesKey("importOnlyCallers")
        val importIgnoreCallers = stringPreferencesKey("importIgnoreCallers")
        val importProcessing = stringPreferencesKey("importProcessing")
        val callNamePattern = stringPreferencesKey("callNamePattern")
        val provider = stringPreferencesKey("provider")
        val defaultPresetId = stringPreferencesKey("defaultPresetId")
        val prices = stringPreferencesKey("prices")
        val autoTranscribe = booleanPreferencesKey("autoTranscribe")
        val autoSummarize = booleanPreferencesKey("autoSummarize")
        val notifyOnDone = booleanPreferencesKey("notifyOnDone")
        val transcribeOnlyWhileCharging = booleanPreferencesKey("transcribeOnlyWhileCharging")
        val deleteAudioAfterTranscribe = booleanPreferencesKey("deleteAudioAfterTranscribe")
        val diarization = stringPreferencesKey("diarization")
        val tasks = stringPreferencesKey("tasks")
    }

    internal companion object {
        val json = settingsJson
        val pricesSerializer = ListSerializer(ModelPriceDto.serializer())

        internal fun Preferences.toSettings(): AppSettings {
            val d = AppSettings()
            return AppSettings(
                activeModelId = this[Keys.activeModelId],
                wifiOnlyDownloads = this[Keys.wifiOnlyDownloads] ?: d.wifiOnlyDownloads,
                whisperThreads = this[Keys.whisperThreads] ?: d.whisperThreads,
                whisperUseGpu = this[Keys.whisperUseGpu] ?: d.whisperUseGpu,
                transcriptionEngine = TranscriptionEngine.entries.firstOrNull { it.name == this[Keys.transcriptionEngine] }
                    ?: d.transcriptionEngine,
                zipformerModelId = this[Keys.zipformerModelId],
                liveTranscribe = this[Keys.liveTranscribe] ?: d.liveTranscribe,
                autoSubtitle = this[Keys.autoSubtitle] ?: d.autoSubtitle,
                digestDayTemplate = this[Keys.digestDayTemplate] ?: d.digestDayTemplate,
                digestPersonTemplate = this[Keys.digestPersonTemplate] ?: d.digestPersonTemplate,
                language = this[Keys.language] ?: d.language,
                glossary = this[Keys.glossary] ?: d.glossary,
                watchedFolderUris = this[Keys.watchedFolderUris]?.takeIf { it.isNotEmpty() }?.toList()
                    ?: listOfNotNull(this[Keys.watchedFolderUri]),
                watchedFolderTags = this[Keys.watchedFolderTags].toFolderTagMap() ?: d.watchedFolderTags,
                watchedFolderPresets = this[Keys.watchedFolderPresets].toFolderPresetMap() ?: d.watchedFolderPresets,
                provider = this[Keys.provider]?.let { s ->
                    runCatching { json.decodeFromString(ProviderConfigDto.serializer(), s).toDomain() }.getOrNull()
                } ?: d.provider,
                defaultPresetId = this[Keys.defaultPresetId] ?: d.defaultPresetId,
                prices = this[Keys.prices]?.let { s ->
                    runCatching { json.decodeFromString(pricesSerializer, s).mapNotNull { it.toDomain() } }.getOrNull()
                } ?: d.prices,
                autoTranscribe = this[Keys.autoTranscribe] ?: d.autoTranscribe,
                autoSummarize = this[Keys.autoSummarize] ?: d.autoSummarize,
                notifyOnDone = this[Keys.notifyOnDone] ?: d.notifyOnDone,
                transcribeOnlyWhileCharging = this[Keys.transcribeOnlyWhileCharging] ?: d.transcribeOnlyWhileCharging,
                deleteAudioAfterTranscribe = this[Keys.deleteAudioAfterTranscribe] ?: d.deleteAudioAfterTranscribe,
                diarization = decodeDiarization(this[Keys.diarization]),
                tasks = decodeTasks(this[Keys.tasks]),
                importRules = ImportRules(
                    minDurationSec = this[Keys.importMinDurationSec] ?: d.importRules.minDurationSec,
                    onlyCallers = this[Keys.importOnlyCallers].toCallerList() ?: d.importRules.onlyCallers,
                    ignoreCallers = this[Keys.importIgnoreCallers].toCallerList() ?: d.importRules.ignoreCallers,
                    processing = AutoProcess.entries.firstOrNull { it.name == this[Keys.importProcessing] }
                        ?: AutoProcess.FULL,
                ),
                callNamePattern = this[Keys.callNamePattern] ?: d.callNamePattern,
            )
        }

        internal fun MutablePreferences.write(s: AppSettings) {
            setOrRemove(Keys.activeModelId, s.activeModelId)
            this[Keys.wifiOnlyDownloads] = s.wifiOnlyDownloads
            this[Keys.whisperThreads] = s.whisperThreads
            this[Keys.whisperUseGpu] = s.whisperUseGpu
            this[Keys.transcriptionEngine] = s.transcriptionEngine.name
            setOrRemove(Keys.zipformerModelId, s.zipformerModelId)
            this[Keys.liveTranscribe] = s.liveTranscribe
            this[Keys.autoSubtitle] = s.autoSubtitle
            this[Keys.digestDayTemplate] = s.digestDayTemplate
            this[Keys.digestPersonTemplate] = s.digestPersonTemplate
            this[Keys.language] = s.language
            this[Keys.glossary] = s.glossary
            this[Keys.watchedFolderUris] = s.watchedFolderUris.toSet()
            this[Keys.watchedFolderTags] = s.watchedFolderTags.entries.joinToString("\n") { "${it.key}\t${it.value}" }
            this[Keys.watchedFolderPresets] = s.watchedFolderPresets.entries.joinToString("\n") { "${it.key}\t${it.value}" }
            remove(Keys.watchedFolderUri)
            this[Keys.provider] = json.encodeToString(ProviderConfigDto.serializer(), s.provider.toDto())
            this[Keys.defaultPresetId] = s.defaultPresetId
            this[Keys.prices] = json.encodeToString(pricesSerializer, s.prices.map(ModelPrice::toDto))
            this[Keys.autoTranscribe] = s.autoTranscribe
            this[Keys.autoSummarize] = s.autoSummarize
            this[Keys.notifyOnDone] = s.notifyOnDone
            this[Keys.transcribeOnlyWhileCharging] = s.transcribeOnlyWhileCharging
            this[Keys.deleteAudioAfterTranscribe] = s.deleteAudioAfterTranscribe
            this[Keys.diarization] = encodeDiarization(s.diarization)
            this[Keys.tasks] = encodeTasks(s.tasks)
            this[Keys.importMinDurationSec] = s.importRules.minDurationSec
            this[Keys.importOnlyCallers] = s.importRules.onlyCallers.joinToString("\n")
            this[Keys.importIgnoreCallers] = s.importRules.ignoreCallers.joinToString("\n")
            this[Keys.importProcessing] = s.importRules.processing.name
            this[Keys.callNamePattern] = s.callNamePattern
        }

        /** Newline-separated caller list; blank entries dropped. Null when the key is absent. */
        fun String?.toCallerList(): List<String>? =
            this?.split('\n')?.map { it.trim() }?.filter { it.isNotEmpty() }

        /** Newline-separated `uri<TAB>tagId` lines; malformed lines dropped. Null when the key is absent. */
        fun String?.toFolderTagMap(): Map<String, Long>? =
            this?.split('\n')?.mapNotNull { line ->
                val tab = line.lastIndexOf('\t')
                val id = if (tab < 0) null else line.substring(tab + 1).toLongOrNull()
                if (id == null) null else line.substring(0, tab) to id
            }?.toMap()

        /** Newline-separated `uri<TAB>presetId` lines; blank or malformed lines dropped. Null when the key is absent. */
        fun String?.toFolderPresetMap(): Map<String, String>? =
            this?.split('\n')?.mapNotNull { line ->
                val tab = line.lastIndexOf('\t')
                if (tab < 0) return@mapNotNull null
                val uri = line.substring(0, tab)
                val presetId = line.substring(tab + 1)
                if (uri.isBlank() || presetId.isBlank()) null else uri to presetId
            }?.toMap()

        fun MutablePreferences.setOrRemove(key: Preferences.Key<String>, value: String?) {
            if (value == null) remove(key) else this[key] = value
        }
    }
}
