package com.ishay.summery.transcribe

import com.ishay.summery.domain.Segment
import kotlin.math.roundToLong

/**
 * Splits one transducer result (SentencePiece pieces + per-token emission times in seconds, relative to the window start)
 * into subtitle-sized [Segment]s on the file timeline. Pure Kotlin.
 *
 * Pieces starting with '▁' or a plain space begin a word (sherpa-onnx turns '▁' into ' '); `<0xHH>` byte-fallback pieces are decoded as UTF-8; other `<...>` specials are dropped.
 * A new segment starts at a gap > [Config.gapSec] between consecutive tokens, or when the current one would exceed
 * [Config.maxSegmentSec] seconds or [Config.maxWords] words. A segment ends [Config.tailSec] after its last token
 * (never past the next word or the window end).
 */
object TokenSegmenter {
    data class Config(
        val gapSec: Float = 0.7f,
        val maxSegmentSec: Float = 12f,
        val maxWords: Int = 25,
        val tailSec: Float = 0.3f,
    )

    private const val WORD_MARK = '▁'
    private val BYTE_PIECE = Regex("<0x([0-9A-Fa-f]{2})>")

    private class Word(val text: String, val startSec: Float, var lastTokenSec: Float)

    fun split(
        tokens: List<String>,
        timestampsSec: FloatArray,
        fallbackText: String,
        windowStartMs: Long,
        windowEndMs: Long,
        config: Config = Config(),
    ): List<Segment> {
        val words = if (tokens.size == timestampsSec.size) buildWords(tokens, timestampsSec) else emptyList()
        if (words.isEmpty()) {
            val t = fallbackText.trim()
            return if (t.isEmpty()) emptyList() else listOf(Segment(windowStartMs, windowEndMs, t))
        }

        val out = ArrayList<Segment>()
        var from = 0
        fun emit(toExclusive: Int, nextStartSec: Float?) {
            val first = words[from]
            val last = words[toExclusive - 1]
            var endSec = last.lastTokenSec + config.tailSec
            if (nextStartSec != null && endSec > nextStartSec) endSec = nextStartSec
            val startMs = windowStartMs + (first.startSec * 1000f).roundToLong()
            val endMs = (windowStartMs + (endSec * 1000f).roundToLong()).coerceAtMost(windowEndMs).coerceAtLeast(startMs)
            val text = (from until toExclusive).joinToString(" ") { words[it].text }
            val starts = (from until toExclusive).map { windowStartMs + (words[it].startSec * 1000f).roundToLong() }
            out.add(Segment(startMs, endMs, text, wordStartsMs = starts))
            from = toExclusive
        }
        for (i in 1 until words.size) {
            val prev = words[i - 1]
            val cur = words[i]
            val count = i - from
            val gap = cur.startSec - prev.lastTokenSec > config.gapSec
            val tooLong = cur.startSec - words[from].startSec > config.maxSegmentSec
            if (gap || tooLong || count >= config.maxWords) emit(i, cur.startSec)
        }
        emit(words.size, null)
        return out
    }

    private fun buildWords(tokens: List<String>, ts: FloatArray): List<Word> {
        val words = ArrayList<Word>()
        val text = StringBuilder()
        val pendingBytes = java.io.ByteArrayOutputStream()
        var startSec = 0f
        var lastSec = 0f
        var open = false

        fun flushBytes() {
            if (pendingBytes.size() > 0) {
                text.append(pendingBytes.toByteArray().toString(Charsets.UTF_8))
                pendingBytes.reset()
            }
        }

        fun closeWord() {
            flushBytes()
            if (open) {
                // a piece may carry internal spaces; split so every word is non-empty and space-free
                for (part in text.split(' ')) if (part.isNotEmpty()) words.add(Word(part, startSec, lastSec))
            }
            text.setLength(0)
            open = false
        }

        for (i in tokens.indices) {
            var piece = tokens[i]
            val boundary = piece.startsWith(WORD_MARK) || piece.startsWith(' ')
            if (boundary) piece = piece.trimStart(WORD_MARK, ' ')
            val byte = BYTE_PIECE.matchEntire(piece)
            if (byte == null && piece.length > 2 && piece.startsWith("<") && piece.endsWith(">")) continue
            if (boundary || !open) {
                closeWord()
                open = true
                startSec = ts[i]
            }
            lastSec = ts[i]
            if (byte != null) {
                pendingBytes.write(byte.groupValues[1].toInt(16))
            } else {
                flushBytes()
                text.append(piece)
            }
        }
        closeWord()
        return words
    }
}
