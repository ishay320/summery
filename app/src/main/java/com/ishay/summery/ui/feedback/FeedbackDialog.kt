package com.ishay.summery.ui.feedback

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.ishay.summery.R
import com.ishay.summery.domain.FeedbackRepository
import com.ishay.summery.domain.FeedbackType
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val FEEDBACK_MAX_LENGTH = 2000
private const val THUMBNAIL_PX = 128

sealed interface FeedbackSendState {
    data object Idle : FeedbackSendState
    data object Sending : FeedbackSendState
    data class Failed(val message: String) : FeedbackSendState
}

@HiltViewModel
class FeedbackViewModel @Inject constructor(
    private val feedbackRepository: FeedbackRepository,
) : ViewModel() {
    private val _send = MutableStateFlow<FeedbackSendState>(FeedbackSendState.Idle)
    val send: StateFlow<FeedbackSendState> = _send

    /** [onSent] runs once the feedback was accepted, so the caller can close the dialog. */
    fun send(type: FeedbackType, text: String, photo: Uri?, onSent: () -> Unit) {
        if (_send.value == FeedbackSendState.Sending) return
        viewModelScope.launch {
            _send.value = FeedbackSendState.Sending
            val result = try {
                feedbackRepository.send(type, text, photo)
            } catch (e: Exception) {
                Result.failure(e)
            }
            result.fold(
                onSuccess = {
                    _send.value = FeedbackSendState.Idle
                    onSent()
                },
                onFailure = { _send.value = FeedbackSendState.Failed(it.message ?: it.javaClass.simpleName) },
            )
        }
    }

    fun clearFailure() {
        if (_send.value is FeedbackSendState.Failed) _send.value = FeedbackSendState.Idle
    }
}

@Composable
fun FeedbackDialog(onDismiss: () -> Unit) {
    val vm: FeedbackViewModel = hiltViewModel()
    val send by vm.send.collectAsStateWithLifecycle()
    val sending = send == FeedbackSendState.Sending

    var type by rememberSaveable { mutableStateOf(FeedbackType.SUGGESTION) }
    var text by rememberSaveable { mutableStateOf("") }
    var photo by rememberSaveable { mutableStateOf<Uri?>(null) }

    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) photo = uri
    }

    DisposableEffect(Unit) { onDispose { vm.clearFailure() } }

    AlertDialog(
        onDismissRequest = { if (!sending) onDismiss() },
        title = { Text(stringResource(R.string.fb_title)) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.verticalScroll(rememberScrollState()),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FeedbackType.entries.forEach { option ->
                        FilterChip(
                            selected = type == option,
                            onClick = { type = option },
                            label = { Text(option.label()) },
                        )
                    }
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = {
                        if (it.length <= FEEDBACK_MAX_LENGTH) {
                            text = it
                            vm.clearFailure()
                        }
                    },
                    label = { Text(stringResource(R.string.fb_text_label)) },
                    supportingText = { Text(stringResource(R.string.fb_counter, text.length, FEEDBACK_MAX_LENGTH)) },
                    minLines = 5,
                    modifier = Modifier.fillMaxWidth(),
                )
                val attached = photo
                if (attached == null) {
                    OutlinedButton(
                        onClick = { pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    ) { Text(stringResource(R.string.fb_attach)) }
                } else {
                    PhotoPreview(uri = attached, onRemove = { photo = null })
                }
                Text(
                    stringResource(R.string.fb_disclosure),
                    style = MaterialTheme.typography.bodySmall,
                )
                if (send is FeedbackSendState.Failed) {
                    Text(
                        stringResource(R.string.fb_failed, (send as FeedbackSendState.Failed).message),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (sending) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                Button(
                    enabled = text.isNotBlank() && !sending,
                    onClick = { vm.send(type, text.trim(), photo, onDismiss) },
                ) { Text(stringResource(R.string.fb_send)) }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !sending) { Text(stringResource(R.string.lib_dialog_cancel)) }
        },
    )
}

@Composable
private fun PhotoPreview(uri: Uri, onRemove: () -> Unit) {
    val context = LocalContext.current
    val thumbnail by produceState<ImageBitmap?>(null, uri) {
        value = withContext(Dispatchers.IO) { decodeThumbnail(context, uri) }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        thumbnail?.let {
            Image(
                bitmap = it,
                contentDescription = stringResource(R.string.fb_photo_thumbnail),
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(64.dp).clip(RoundedCornerShape(8.dp)),
            )
        }
        IconButton(onClick = onRemove) {
            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.fb_remove_photo))
        }
    }
}

/** Decodes [uri] downsampled to roughly [THUMBNAIL_PX], so large photos never load at full size. */
private fun decodeThumbnail(context: Context, uri: Uri): ImageBitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    runCatching { context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } }
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= THUMBNAIL_PX && bounds.outHeight / (sample * 2) >= THUMBNAIL_PX) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    return runCatching {
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    }.getOrNull()?.asImageBitmap()
}

@Composable
private fun FeedbackType.label(): String = stringResource(
    when (this) {
        FeedbackType.SUGGESTION -> R.string.fb_type_suggestion
        FeedbackType.BUG -> R.string.fb_type_bug
        FeedbackType.OTHER -> R.string.fb_type_other
    },
)
