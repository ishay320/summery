package com.ishay.summery.diarize

import android.os.Bundle

/** Job parameters sent to the ":diarize" process. */
internal data class DiarizeRequest(
    val audioPath: String,
    /** Path of the speaker embedding model. */
    val embeddingModel: String,
    val threads: Int,
    /** Duration known to the app (0 = unknown; the decoder's own value is used too). */
    val durationMs: Long,
    /** Where the window embeddings are saved (see [EmbeddingCache]). */
    val embeddingCachePath: String,
    /** Transcript speech regions (ms); only windows that are mostly speech get embedded. */
    val segmentStartsMs: LongArray,
    val segmentEndsMs: LongArray,
) {
    fun toBundle(): Bundle = Bundle().apply {
        putString(K_AUDIO, audioPath)
        putString(K_EMB, embeddingModel)
        putInt(K_THREADS, threads)
        putLong(K_DURATION, durationMs)
        putString(K_EMB_CACHE, embeddingCachePath)
        putLongArray(K_SEG_STARTS, segmentStartsMs)
        putLongArray(K_SEG_ENDS, segmentEndsMs)
    }

    companion object {
        private const val K_AUDIO = "audio"
        private const val K_EMB = "emb"
        private const val K_THREADS = "threads"
        private const val K_DURATION = "duration"
        private const val K_EMB_CACHE = "embcache"
        private const val K_SEG_STARTS = "segStarts"
        private const val K_SEG_ENDS = "segEnds"

        fun fromBundle(b: Bundle) = DiarizeRequest(
            audioPath = b.getString(K_AUDIO).orEmpty(),
            embeddingModel = b.getString(K_EMB).orEmpty(),
            threads = b.getInt(K_THREADS, 2),
            durationMs = b.getLong(K_DURATION, 0L),
            embeddingCachePath = b.getString(K_EMB_CACHE).orEmpty(),
            segmentStartsMs = b.getLongArray(K_SEG_STARTS) ?: LongArray(0),
            segmentEndsMs = b.getLongArray(K_SEG_ENDS) ?: LongArray(0),
        )
    }
}
