package com.ishay.summery.data.db

import com.ishay.summery.domain.Recording
import com.ishay.summery.domain.Segment
import com.ishay.summery.domain.Subtask
import com.ishay.summery.domain.Summary
import com.ishay.summery.domain.SummaryNote
import com.ishay.summery.domain.SummaryVersion
import com.ishay.summery.domain.UsageRecord
import com.ishay.summery.domain.UsageTotals
import com.ishay.summery.domain.SyncTask
import com.ishay.summery.domain.Task
import com.ishay.summery.domain.TaskSources
import com.ishay.summery.domain.TaskSyncState

fun RecordingEntity.toDomain() = Recording(
    id = id,
    title = title,
    subtitle = subtitle,
    audioPath = audioPath,
    source = source,
    durationMs = durationMs,
    createdAt = createdAt,
    transcriptStatus = transcriptStatus,
    transcriptProgress = transcriptProgress,
    summaryStatus = summaryStatus,
    speakersStatus = speakersStatus,
    numSpeakers = numSpeakers,
    presetId = presetId,
    error = error,
    sourceName = sourceName,
)

fun Recording.toEntity() = RecordingEntity(
    id = id,
    title = title,
    subtitle = subtitle,
    audioPath = audioPath,
    source = source,
    durationMs = durationMs,
    createdAt = createdAt,
    transcriptStatus = transcriptStatus,
    transcriptProgress = transcriptProgress,
    summaryStatus = summaryStatus,
    speakersStatus = speakersStatus,
    numSpeakers = numSpeakers,
    presetId = presetId,
    error = error,
    sourceName = sourceName,
)

fun SegmentEntity.toDomain() = Segment(startMs = startMs, endMs = endMs, text = text, speaker = speaker)

fun Segment.toEntity(recordingId: Long) =
    SegmentEntity(recordingId = recordingId, startMs = startMs, endMs = endMs, text = text, speaker = speaker)

fun SummaryEntity.toDomain() = Summary(
    recordingId = recordingId,
    markdown = markdown,
    provider = provider,
    model = model,
    presetId = presetId,
    createdAt = createdAt,
)

fun Summary.toEntity() = SummaryEntity(
    recordingId = recordingId,
    markdown = markdown,
    provider = provider,
    model = model,
    presetId = presetId,
    createdAt = createdAt,
)

fun SummaryNoteEntity.toDomain() = SummaryNote(
    id = id,
    recordingId = recordingId,
    text = text,
    createdAt = createdAt,
    viaVoice = viaVoice,
)

fun SummaryVersionEntity.toDomain() = SummaryVersion(
    id = id,
    recordingId = recordingId,
    markdown = markdown,
    provider = provider,
    model = model,
    presetId = presetId,
    createdAt = createdAt,
    notesCount = notesCount,
)

/** A new version row for [this] summary; [notesCount] = notes it was generated with. */
fun Summary.toVersionEntity(notesCount: Int) = SummaryVersionEntity(
    id = 0,
    recordingId = recordingId,
    markdown = markdown,
    provider = provider,
    model = model,
    presetId = presetId,
    createdAt = createdAt,
    notesCount = notesCount,
)

fun SummaryVersionEntity.toSummaryEntity() = SummaryEntity(
    recordingId = recordingId,
    markdown = markdown,
    provider = provider,
    model = model,
    presetId = presetId,
    createdAt = createdAt,
)

fun UsageEntity.toDomain() = UsageRecord(
    id = id,
    recordingId = recordingId,
    provider = provider,
    model = model,
    inputTokens = inputTokens,
    outputTokens = outputTokens,
    costUsd = costUsd,
    createdAt = createdAt,
)

fun UsageRecord.toEntity(costUsd: Double?) = UsageEntity(
    id = id,
    recordingId = recordingId,
    provider = provider,
    model = model,
    inputTokens = inputTokens,
    outputTokens = outputTokens,
    costUsd = costUsd,
    createdAt = createdAt,
)

fun UsageTotalsRow.toDomain() = UsageTotals(
    calls = calls,
    inputTokens = inputTokens,
    outputTokens = outputTokens,
    costUsd = costUsd,
    hasUnpricedCalls = unpricedCalls > 0,
)

fun TaskWithSubtasks.toDomain() = Task(
    id = task.id,
    title = task.title,
    notes = task.notes,
    status = task.status,
    createdAt = task.createdAt,
    updatedAt = task.updatedAt,
    completedAt = task.completedAt,
    dueAt = task.dueAt,
    subtasks = subtasks.sortedBy { it.position }.map { Subtask(id = it.id, title = it.title, done = it.done, externalId = it.externalId) },
    sourceRecordingId = task.sourceRecordingId,
    source = task.source,
    listId = task.listId,
    externalId = task.externalId,
)

fun TaskWithSubtasks.toSyncTask() = SyncTask(
    task = toDomain(),
    state = task.syncState,
    remoteUpdatedAt = task.remoteUpdatedAt,
)

fun Task.toEntity(syncState: TaskSyncState, remoteUpdatedAt: Long?) = TaskEntity(
    id = id,
    title = title,
    notes = notes,
    status = status,
    createdAt = createdAt,
    updatedAt = updatedAt,
    completedAt = completedAt,
    dueAt = dueAt,
    externalId = externalId,
    sourceRecordingId = sourceRecordingId,
    source = source,
    listId = listId,
    syncState = syncState,
    remoteUpdatedAt = remoteUpdatedAt,
)

/** Sync state of a task written by the user: LOCAL tasks stay CLEAN, remote-owned tasks must be pushed. */
fun writeSyncState(source: String): TaskSyncState =
    if (source == TaskSources.LOCAL) TaskSyncState.CLEAN else TaskSyncState.DIRTY

fun Subtask.toEntity(taskId: Long, position: Int, storedId: Long, externalId: String? = this.externalId) = SubtaskEntity(
    id = storedId,
    taskId = taskId,
    title = title,
    done = done,
    position = position,
    externalId = externalId,
)
