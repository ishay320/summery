package com.ishay.summery.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.ishay.summery.BuildConfig
import com.ishay.summery.R
import com.ishay.summery.domain.AppSettings
import com.ishay.summery.domain.ModelManager
import com.ishay.summery.domain.PromptPreset
import com.ishay.summery.domain.PromptPresetRepository
import com.ishay.summery.domain.DigestKind
import com.ishay.summery.domain.SettingsRepository
import com.ishay.summery.domain.TranscriptionEngine
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

private const val ROUTE_MAIN = "main"
private const val ROUTE_MODELS = "models"
private const val ROUTE_OPTIONS = "options"
private const val ROUTE_DIARIZATION = "diarization"
private const val ROUTE_IMPORT = "import"
private const val ROUTE_PROVIDER = "provider"
private const val ROUTE_PRESETS = "presets"
private const val ROUTE_PRESET_PREFIX = "preset:"
private const val ROUTE_PRESET_NEW = "preset:new"
private const val ROUTE_DIGEST_PREFIX = "preset:digest:"
private const val ROUTE_AUTOMATION = "automation"
private const val ROUTE_USAGE = "usage"
private const val ROUTE_TASKS = "tasks"
private const val ROUTE_PEOPLE = "people"
private const val ROUTE_TAGS = "tags"

@HiltViewModel
class SettingsMainViewModel @Inject constructor(
    settingsRepository: SettingsRepository,
    presetRepository: PromptPresetRepository,
    private val modelManager: ModelManager,
) : ViewModel() {
    val settings: StateFlow<AppSettings?> =
        settingsRepository.settings.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val presets: StateFlow<List<PromptPreset>> =
        presetRepository.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun modelLabel(id: String): String = modelManager.catalog.firstOrNull { it.id == id }?.label ?: id
}

@Composable
fun SettingsScreen(onBack: () -> Unit) {
    var route by rememberSaveable { mutableStateOf(ROUTE_MAIN) }
    val toMain = { route = ROUTE_MAIN }

    BackHandler(enabled = route != ROUTE_MAIN) {
        route = if (route.startsWith(ROUTE_PRESET_PREFIX)) ROUTE_PRESETS else ROUTE_MAIN
    }

    when {
        route == ROUTE_MAIN -> SettingsMain(onBack = onBack, onNavigate = { route = it })
        route == ROUTE_MODELS -> ModelsSettingsScreen(onBack = toMain)
        route == ROUTE_OPTIONS -> TranscriptionOptionsScreen(onBack = toMain)
        route == ROUTE_DIARIZATION -> DiarizationSettingsScreen(onBack = toMain)
        route == ROUTE_IMPORT -> ImportSettingsScreen(onBack = toMain)
        route == ROUTE_TAGS -> TagsSettingsScreen(onBack = toMain)
        route == ROUTE_PROVIDER -> ProviderSettingsScreen(onBack = toMain)
        route == ROUTE_PRESETS -> PresetsSettingsScreen(
            onBack = toMain,
            onEdit = { id -> route = if (id == null) ROUTE_PRESET_NEW else ROUTE_PRESET_PREFIX + id },
            onEditDigest = { kind -> route = ROUTE_DIGEST_PREFIX + kind.name },
        )
        route.startsWith(ROUTE_DIGEST_PREFIX) -> DigestTemplateScreen(
            kind = DigestKind.valueOf(route.removePrefix(ROUTE_DIGEST_PREFIX)),
            onClose = { route = ROUTE_PRESETS },
        )
        route.startsWith(ROUTE_PRESET_PREFIX) -> PresetEditorScreen(
            presetId = route.removePrefix(ROUTE_PRESET_PREFIX).takeIf { route != ROUTE_PRESET_NEW },
            onClose = { route = ROUTE_PRESETS },
        )
        route == ROUTE_AUTOMATION -> AutomationSettingsScreen(onBack = toMain)
        route == ROUTE_TASKS -> TaskAccountsScreen(onBack = toMain)
        route == ROUTE_PEOPLE -> PeopleSettingsScreen(onBack = toMain)
        route == ROUTE_USAGE -> UsageSettingsScreen(onBack = toMain)
        else -> Unit
    }
}

@Composable
private fun SettingsMain(onBack: () -> Unit, onNavigate: (String) -> Unit) {
    val vm: SettingsMainViewModel = hiltViewModel()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val presets by vm.presets.collectAsStateWithLifecycle()
    val tagsVm: TagsViewModel = hiltViewModel()
    val tags by tagsVm.tags.collectAsStateWithLifecycle()

    SettingsScaffold(title = stringResource(R.string.set_title), onBack = onBack) {
        val s = settings
        if (s == null) {
            LoadingBox()
            return@SettingsScaffold
        }
        val none = stringResource(R.string.set_summary_none)
        val on = stringResource(R.string.set_summary_on)
        val off = stringResource(R.string.set_summary_off)
        ScrollColumn {
            SectionHeader(stringResource(R.string.set_group_transcription))
            NavRow(
                stringResource(R.string.set_models_title),
                if (s.transcriptionEngine == TranscriptionEngine.ZIPFORMER_HE) {
                    stringResource(R.string.set_engine_zip)
                } else {
                    s.activeModelId?.let { vm.modelLabel(it) } ?: stringResource(R.string.set_summary_no_model)
                },
            ) { onNavigate(ROUTE_MODELS) }
            NavRow(
                stringResource(R.string.set_options_title),
                stringResource(R.string.set_summary_options, s.language, if (s.whisperThreads == 0) stringResource(R.string.set_options_threads_auto) else s.whisperThreads.toString()),
            ) { onNavigate(ROUTE_OPTIONS) }
            NavRow(
                stringResource(R.string.set_dia_title),
                stringResource(if (s.diarization.enabled) R.string.set_summary_on else R.string.set_summary_off),
            ) { onNavigate(ROUTE_DIARIZATION) }

            SectionHeader(stringResource(R.string.ppl_ui_section))
            NavRow(stringResource(R.string.ppl_ui_nav_title), stringResource(R.string.ppl_ui_nav_summary)) {
                onNavigate(ROUTE_PEOPLE)
            }

            SectionHeader(stringResource(R.string.set_group_import))
            NavRow(
                stringResource(R.string.set_import_title),
                if (s.watchedFolderUris.isEmpty()) none else LocalContext.current.resources.getQuantityString(R.plurals.imp_folders_count, s.watchedFolderUris.size, s.watchedFolderUris.size),
            ) { onNavigate(ROUTE_IMPORT) }

            SectionHeader(stringResource(R.string.set_group_summarization))
            NavRow(
                stringResource(R.string.set_provider_title),
                providerLabel(s.provider.type) + (s.provider.model.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
            ) { onNavigate(ROUTE_PROVIDER) }
            NavRow(
                stringResource(R.string.set_presets_title),
                presets.firstOrNull { it.id == s.defaultPresetId }?.name?.let { stringResource(R.string.set_summary_default_preset, it) } ?: none,
            ) { onNavigate(ROUTE_PRESETS) }
            NavRow(
                stringResource(R.string.tagset_menu_title),
                if (tags.isEmpty()) none else LocalContext.current.resources.getQuantityString(R.plurals.tagset_count, tags.size, tags.size),
            ) { onNavigate(ROUTE_TAGS) }

            SectionHeader(stringResource(R.string.set_group_pipeline))
            NavRow(
                stringResource(R.string.set_auto_title),
                stringResource(
                    R.string.set_summary_automation,
                    if (s.autoTranscribe) on else off,
                    if (s.autoSummarize) on else off,
                    if (s.notifyOnDone) on else off,
                ),
            ) { onNavigate(ROUTE_AUTOMATION) }

            SectionHeader(stringResource(R.string.tacc_title))
            NavRow(stringResource(R.string.tacc_nav_title), stringResource(R.string.tacc_nav_summary)) {
                onNavigate(ROUTE_TASKS)
            }

            SectionHeader(stringResource(R.string.set_group_cost))
            NavRow(stringResource(R.string.set_usage_title), stringResource(R.string.set_usage_summary)) {
                onNavigate(ROUTE_USAGE)
            }

            SectionHeader(stringResource(R.string.set_group_about))
            ListItem(
                headlineContent = { Text(stringResource(R.string.set_about_version)) },
                supportingContent = { Text("${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})") },
            )
            HorizontalDivider()
        }
    }
}

@Composable
private fun NavRow(title: String, summary: String, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(summary, maxLines = 2) },
        trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) },
        modifier = Modifier.clickable(onClick = onClick),
    )
    HorizontalDivider()
}
