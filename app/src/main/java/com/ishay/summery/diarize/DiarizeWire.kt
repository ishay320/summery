package com.ishay.summery.diarize

import android.os.Bundle

/** Job parameters sent to the ":diarize" process. */
internal data class DiarizeRequest(
    val audioPath: String,
    val segmentationModel: String,
    val embeddingModel: String,
    /** -1 = detect with [threshold]. */
    val numClusters: Int,
    val threshold: Float,
    val minDurationOnSec: Float,
    val minDurationOffSec: Float,
    val threads: Int,
    /** Duration known to the app (0 = unknown; the decoder's own value is used too). */
    val durationMs: Long,
    /** Where the windowed embeddings are saved (see [EmbeddingCache]). */
    val embeddingCachePath: String,
) {
    fun toBundle(): Bundle = Bundle().apply {
        putString(K_AUDIO, audioPath)
        putString(K_SEG, segmentationModel)
        putString(K_EMB, embeddingModel)
        putInt(K_CLUSTERS, numClusters)
        putFloat(K_THRESHOLD, threshold)
        putFloat(K_ON, minDurationOnSec)
        putFloat(K_OFF, minDurationOffSec)
        putInt(K_THREADS, threads)
        putLong(K_DURATION, durationMs)
        putString(K_EMB_CACHE, embeddingCachePath)
    }

    companion object {
        private const val K_AUDIO = "audio"
        private const val K_SEG = "seg"
        private const val K_EMB = "emb"
        private const val K_CLUSTERS = "clusters"
        private const val K_THRESHOLD = "threshold"
        private const val K_ON = "on"
        private const val K_OFF = "off"
        private const val K_THREADS = "threads"
        private const val K_DURATION = "duration"
        private const val K_EMB_CACHE = "embcache"

        fun fromBundle(b: Bundle) = DiarizeRequest(
            audioPath = b.getString(K_AUDIO).orEmpty(),
            segmentationModel = b.getString(K_SEG).orEmpty(),
            embeddingModel = b.getString(K_EMB).orEmpty(),
            numClusters = b.getInt(K_CLUSTERS, -1),
            threshold = b.getFloat(K_THRESHOLD, 0.5f),
            minDurationOnSec = b.getFloat(K_ON, 0.2f),
            minDurationOffSec = b.getFloat(K_OFF, 0.5f),
            threads = b.getInt(K_THREADS, 2),
            durationMs = b.getLong(K_DURATION, 0L),
            embeddingCachePath = b.getString(K_EMB_CACHE).orEmpty(),
        )
    }
}

/** Turns as parallel primitive arrays (cheap to parcel). */
internal class TurnArrays(val startsMs: LongArray, val endsMs: LongArray, val speakers: IntArray)

internal object TurnCodec {
    fun encode(turns: List<SpeakerTurn>) = TurnArrays(
        LongArray(turns.size) { turns[it].startMs },
        LongArray(turns.size) { turns[it].endMs },
        IntArray(turns.size) { turns[it].speaker },
    )

    fun decode(a: TurnArrays): List<SpeakerTurn> {
        require(a.startsMs.size == a.endsMs.size && a.startsMs.size == a.speakers.size) { "Turn array sizes differ" }
        return List(a.startsMs.size) { SpeakerTurn(a.startsMs[it], a.endsMs[it], a.speakers[it]) }
    }
}
