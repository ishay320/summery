package com.ishay.summery.recording

import com.ishay.summery.domain.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/** Call [start] once at app start (MainActivity): crash recovery plus watched-folder scheduling. */
@Singleton
class RecordingBootstrap @Inject constructor(
    private val settings: SettingsRepository,
    private val scheduler: WatchedFolderScheduler,
    private val recovery: RecordingRecovery,
) {
    private val started = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch { recovery.runOnce() }
        scope.launch {
            settings.settings
                .distinctUntilChangedBy { it.watchedFolderUris }
                .collect { scheduler.apply(it) }
        }
    }
}
