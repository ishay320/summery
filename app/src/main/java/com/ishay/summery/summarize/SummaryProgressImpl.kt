package com.ishay.summery.summarize

import com.ishay.summery.domain.SummaryProgress
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

@Singleton
class SummaryProgressImpl @Inject constructor() : SummaryProgress {
    private val logs = MutableStateFlow<Map<Long, List<String>>>(emptyMap())
    private val startedAt = MutableStateFlow<Map<Long, Long>>(emptyMap())

    override fun observe(recordingId: Long): Flow<List<String>> = logs.map { it[recordingId].orEmpty() }

    override fun observeStartedAt(recordingId: Long): Flow<Long?> = startedAt.map { it[recordingId] }

    fun start(recordingId: Long) {
        logs.value = logs.value + (recordingId to emptyList())
        startedAt.value = startedAt.value + (recordingId to System.currentTimeMillis())
    }

    fun log(recordingId: Long, message: String) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        logs.value = logs.value.let { m -> m + (recordingId to (m[recordingId].orEmpty() + "$time $message").takeLast(MAX_LINES)) }
    }

    private companion object {
        const val MAX_LINES = 40
    }
}
