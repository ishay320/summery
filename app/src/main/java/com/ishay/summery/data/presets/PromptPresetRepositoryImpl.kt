package com.ishay.summery.data.presets

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.ishay.summery.data.di.PresetsStore
import com.ishay.summery.domain.PromptPreset
import com.ishay.summery.domain.PromptPresetRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class PresetDto(val id: String, val name: String, val prompt: String)

@Serializable
data class PresetStateDto(
    /** Edited built-ins, keyed by built-in id. */
    val overrides: List<PresetDto> = emptyList(),
    /** User-created presets in creation order. */
    val custom: List<PresetDto> = emptyList(),
)

@Singleton
class PromptPresetRepositoryImpl @Inject constructor(
    @PresetsStore private val store: DataStore<Preferences>,
) : PromptPresetRepository {

    override fun observeAll(): Flow<List<PromptPreset>> = store.data
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map { merge(it.readState()) }

    override suspend fun get(id: String): PromptPreset? = observeAll().first().firstOrNull { it.id == id }

    override suspend fun upsert(preset: PromptPreset) {
        store.edit { prefs ->
            val state = prefs.readState()
            val dto = PresetDto(preset.id, preset.name, preset.prompt)
            val next = if (BuiltInPresets.isBuiltIn(preset.id)) {
                state.copy(overrides = state.overrides.replaceOrAppend(dto))
            } else {
                state.copy(custom = state.custom.replaceOrAppend(dto))
            }
            prefs[KEY] = json.encodeToString(PresetStateDto.serializer(), next)
        }
    }

    override suspend fun deleteOrReset(id: String) {
        store.edit { prefs ->
            val state = prefs.readState()
            val next = state.copy(
                overrides = state.overrides.filterNot { it.id == id },
                custom = state.custom.filterNot { it.id == id },
            )
            prefs[KEY] = json.encodeToString(PresetStateDto.serializer(), next)
        }
    }

    private fun merge(state: PresetStateDto): List<PromptPreset> {
        val overrides = state.overrides.associateBy { it.id }
        val builtIns = BuiltInPresets.all.map { base ->
            overrides[base.id]?.let { base.copy(name = it.name, prompt = it.prompt) } ?: base
        }
        val custom = state.custom
            .filterNot { BuiltInPresets.isBuiltIn(it.id) }
            .map { PromptPreset(it.id, it.name, it.prompt, builtIn = false) }
        return builtIns + custom
    }

    private fun Preferences.readState(): PresetStateDto =
        this[KEY]?.let { runCatching { json.decodeFromString(PresetStateDto.serializer(), it) }.getOrNull() }
            ?: PresetStateDto()

    private fun List<PresetDto>.replaceOrAppend(dto: PresetDto): List<PresetDto> =
        if (any { it.id == dto.id }) map { if (it.id == dto.id) dto else it } else this + dto

    private companion object {
        val KEY = stringPreferencesKey("state")
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    }
}
