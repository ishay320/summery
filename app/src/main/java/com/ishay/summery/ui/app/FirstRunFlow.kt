package com.ishay.summery.ui.app

import android.Manifest
import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import com.ishay.summery.R
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

@HiltViewModel
class FirstRunViewModel @Inject constructor(private val prefs: UiPrefs) : ViewModel() {
    private val _show = MutableStateFlow(!prefs.firstRunDone)
    val show: StateFlow<Boolean> = _show.asStateFlow()

    fun finish() {
        prefs.firstRunDone = true
        _show.value = false
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FirstRunSheet(onFinished: () -> Unit) {
    val context = LocalContext.current
    var micGranted by remember { mutableStateOf(Permissions.hasRecordAudio(context)) }
    var notificationsGranted by remember { mutableStateOf(Permissions.hasNotifications(context)) }
    var batteryAllowed by remember { mutableStateOf(Permissions.isIgnoringBatteryOptimizations(context)) }

    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { micGranted = it }
    val notificationsLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { notificationsGranted = it }
    val batteryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        batteryAllowed = Permissions.isIgnoringBatteryOptimizations(context)
    }

    ModalBottomSheet(
        onDismissRequest = onFinished,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(R.string.app_first_run_title), style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.app_first_run_privacy), style = MaterialTheme.typography.bodyLarge)

            PermissionRow(
                title = stringResource(R.string.app_first_run_mic_title),
                body = stringResource(R.string.app_first_run_mic_body),
                granted = micGranted,
                actionLabel = stringResource(R.string.app_action_allow),
                onAction = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) },
            )
            if (Permissions.needsNotificationPermission()) {
                PermissionRow(
                    title = stringResource(R.string.app_first_run_notif_title),
                    body = stringResource(R.string.app_first_run_notif_body),
                    granted = notificationsGranted,
                    actionLabel = stringResource(R.string.app_action_allow),
                    onAction = { notificationsLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                )
            }
            PermissionRow(
                title = stringResource(R.string.app_first_run_battery_title),
                body = stringResource(R.string.app_first_run_battery_body),
                granted = batteryAllowed,
                actionLabel = stringResource(R.string.app_action_allow_background),
                onAction = {
                    try {
                        batteryLauncher.launch(Permissions.requestIgnoreBatteryOptimizationsIntent(context))
                    } catch (e: ActivityNotFoundException) {
                        batteryLauncher.launch(Permissions.batteryOptimizationSettingsIntent())
                    } catch (e: SecurityException) {
                        batteryLauncher.launch(Permissions.batteryOptimizationSettingsIntent())
                    }
                },
            )

            Button(onClick = onFinished, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.app_first_run_done))
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun PermissionRow(
    title: String,
    body: String,
    granted: Boolean,
    actionLabel: String,
    onAction: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (granted) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(
                    Icons.Filled.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    stringResource(R.string.app_allowed),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
        } else {
            OutlinedButton(onClick = onAction) { Text(actionLabel) }
        }
    }
}
