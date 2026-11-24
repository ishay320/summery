package com.ishay.summery.models

import com.ishay.summery.domain.DownloadState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/** In-memory download progress shared between [ModelDownloadWorker] and the manager. */
@Singleton
class DownloadStateStore @Inject constructor() {
    private val _states = MutableStateFlow<Map<String, DownloadState>>(emptyMap())
    val states: StateFlow<Map<String, DownloadState>> = _states.asStateFlow()

    fun set(state: DownloadState) = _states.update { it + (state.modelId to state) }

    fun clear(modelId: String) = _states.update { it - modelId }
}
