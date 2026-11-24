package com.ishay.summery.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ishay.summery.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun ImportSettingsScreen(onBack: () -> Unit) {
    val vm: SettingsViewModel = hiltViewModel()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            val previous = settings?.watchedFolderUri
            if (previous != null && previous != uri.toString()) releasePermission(context, previous)
            vm.update { it.copy(watchedFolderUri = uri.toString()) }
        }
    }

    SettingsScaffold(title = stringResource(R.string.set_import_title), onBack = onBack) {
        val s = settings
        if (s == null) {
            LoadingBox()
            return@SettingsScaffold
        }
        ScrollColumn {
            SectionHeader(stringResource(R.string.set_import_folder))
            val folder = s.watchedFolderUri
            val folderName by produceState<String?>(null, folder) {
                value = folder?.let { folderDisplayName(context, it) }
            }
            ListItem(
                headlineContent = {
                    Text(if (folder == null) stringResource(R.string.set_import_none) else folderName ?: folder)
                },
                supportingContent = if (folder == null) null else {
                    { Text(stringResource(R.string.set_import_active)) }
                },
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
                Button(onClick = { picker.launch(null) }) {
                    Text(stringResource(if (folder == null) R.string.set_import_choose else R.string.set_import_change))
                }
                if (folder != null) {
                    OutlinedButton(onClick = {
                        releasePermission(context, folder)
                        vm.update { it.copy(watchedFolderUri = null) }
                    }) { Text(stringResource(R.string.set_import_clear)) }
                }
            }
            Card(Modifier.fillMaxWidth().padding(16.dp)) {
                Text(
                    stringResource(R.string.set_import_explain),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
    }
}

private fun releasePermission(context: Context, uriString: String) {
    runCatching {
        context.contentResolver.releasePersistableUriPermission(
            Uri.parse(uriString),
            Intent.FLAG_GRANT_READ_URI_PERMISSION,
        )
    }
}

private suspend fun folderDisplayName(context: Context, uriString: String): String? = withContext(Dispatchers.IO) {
    runCatching { DocumentFile.fromTreeUri(context, Uri.parse(uriString))?.name }.getOrNull()
        ?: Uri.parse(uriString).lastPathSegment?.substringAfterLast(':')
}
