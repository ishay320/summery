package com.ishay.summery.data.db

import com.ishay.summery.domain.Recording
import com.ishay.summery.domain.Segment
import com.ishay.summery.domain.Summary
import com.ishay.summery.domain.UsageRecord
import com.ishay.summery.domain.UsageTotals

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
