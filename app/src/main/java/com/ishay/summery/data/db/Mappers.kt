package com.ishay.summery.data.db

import com.ishay.summery.domain.Recording
import com.ishay.summery.domain.Segment
import com.ishay.summery.domain.Subtask
import com.ishay.summery.domain.Summary
import com.ishay.summery.domain.UsageRecord
import com.ishay.summery.domain.UsageTotals
import com.ishay.summery.domain.Task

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
    subtasks = subtasks.sortedBy { it.position }.map { Subtask(id = it.id, title = it.title, done = it.done) },
    externalId = task.externalId,
    sourceRecordingId = task.sourceRecordingId,
)

fun Task.toEntity() = TaskEntity(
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
)

fun Subtask.toEntity(taskId: Long, position: Int, storedId: Long) = SubtaskEntity(
    id = storedId,
    taskId = taskId,
    title = title,
    done = done,
    position = position,
)
