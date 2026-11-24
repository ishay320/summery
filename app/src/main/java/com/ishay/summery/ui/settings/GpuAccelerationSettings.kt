package com.ishay.summery.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.ishay.summery.R
import com.ishay.summery.domain.AccelerationBenchmark
import com.ishay.summery.domain.AccelerationStatus
import com.ishay.summery.domain.WhisperAcceleration
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

sealed interface BenchmarkState {
    data object Idle : BenchmarkState
    data object Running : BenchmarkState
    data class Done(val result: AccelerationBenchmark) : BenchmarkState
    data class Failed(val message: String) : BenchmarkState
}

private const val WINDOW_MS = 30_000.0

@HiltViewModel
class GpuViewModel @Inject constructor(
    private val acceleration: WhisperAcceleration,
) : ViewModel() {
    val status: StateFlow<AccelerationStatus> = acceleration.status

    private val _benchmark = MutableStateFlow<BenchmarkState>(BenchmarkState.Idle)
    val benchmark: StateFlow<BenchmarkState> = _benchmark

    fun resetGpuFailure() = acceleration.resetGpuFailure()

    fun runBenchmark() {
        if (_benchmark.value == BenchmarkState.Running) return
        _benchmark.value = BenchmarkState.Running
        viewModelScope.launch {
            _benchmark.value = try {
                BenchmarkState.Done(acceleration.benchmark())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                BenchmarkState.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }
}

@Composable
internal fun GpuAccelerationGroup(useGpu: Boolean, onUseGpuChange: (Boolean) -> Unit) {
    val vm: GpuViewModel = hiltViewModel()
    val status by vm.status.collectAsStateWithLifecycle()
    val benchmark by vm.benchmark.collectAsStateWithLifecycle()

    SectionHeader(stringResource(R.string.set_gpu_title))
    SwitchRow(
        title = stringResource(R.string.set_gpu_use),
        supporting = stringResource(R.string.set_gpu_use_desc),
        checked = useGpu && status.gpuInBuild,
        enabled = status.gpuInBuild,
        onCheckedChange = onUseGpuChange,
    )
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Text(
            stringResource(R.string.set_gpu_backend, status.lastBackend ?: stringResource(R.string.set_gpu_backend_none)),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            stringResource(
                R.string.set_gpu_in_build,
                stringResource(if (status.gpuInBuild) R.string.set_gpu_yes else R.string.set_gpu_no),
            ),
            style = MaterialTheme.typography.bodyMedium,
        )
        if (!status.gpuInBuild) {
            Text(
                stringResource(R.string.set_gpu_no_build_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    status.gpuDisabledReason?.let { reason ->
        Card(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.set_gpu_disabled, reason), style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(onClick = vm::resetGpuFailure) { Text(stringResource(R.string.set_gpu_retry)) }
            }
        }
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Button(enabled = benchmark != BenchmarkState.Running, onClick = vm::runBenchmark) {
            Text(stringResource(R.string.set_gpu_benchmark))
        }
        if (benchmark == BenchmarkState.Running) {
            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
            Text(stringResource(R.string.set_gpu_benchmark_running), style = MaterialTheme.typography.bodySmall)
        }
    }
    when (val state = benchmark) {
        is BenchmarkState.Done -> BenchmarkResultCard(state.result)
        is BenchmarkState.Failed -> Text(
            stringResource(R.string.set_gpu_benchmark_failed, state.message),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        else -> Unit
    }
    HelperText(stringResource(R.string.set_gpu_benchmark_note))
}

@Composable
private fun BenchmarkResultCard(result: AccelerationBenchmark) {
    val cpuMs = result.cpuMs
    val gpuMs = result.gpuMs
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                if (cpuMs != null) timing(R.string.set_gpu_result_cpu, cpuMs) else stringResource(R.string.set_gpu_result_cpu_na),
                style = MaterialTheme.typography.bodyMedium,
            )
            when {
                gpuMs != null -> Text(timing(R.string.set_gpu_result_gpu, gpuMs), style = MaterialTheme.typography.bodyMedium)
                else -> Text(
                    stringResource(R.string.set_gpu_result_gpu_error, result.gpuError ?: stringResource(R.string.set_gpu_result_unknown)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (cpuMs != null && gpuMs != null && cpuMs > 0 && gpuMs > 0 && cpuMs != gpuMs) {
                val faster = gpuMs < cpuMs
                val percent = Math.abs(cpuMs - gpuMs) * 100.0 / cpuMs
                Text(
                    stringResource(
                        if (faster) R.string.set_gpu_verdict_faster else R.string.set_gpu_verdict_slower,
                        String.format(Locale.getDefault(), "%.0f", percent),
                    ),
                    style = MaterialTheme.typography.titleSmall,
                )
            }
        }
    }
}

@Composable
private fun timing(formatRes: Int, ms: Long): String {
    val seconds = String.format(Locale.getDefault(), "%.1f", ms / 1000.0)
    val realtime = if (ms > 0) String.format(Locale.getDefault(), "%.1f", WINDOW_MS / ms) else "∞"
    return stringResource(formatRes, seconds, realtime)
}
