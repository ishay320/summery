package com.ishay.summery.diarize

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ishay.summery.domain.Segment
import com.ishay.summery.transcribe.AudioDecoder
import com.ishay.summery.transcribe.PCM_SAMPLE_RATE
import com.ishay.summery.transcribe.SpeechWindow
import com.ishay.summery.transcribe.VadConfig
import com.ishay.summery.transcribe.VadSegmenter
import com.ishay.summery.transcribe.ZipformerEngine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The user's real recording (first 6 minutes) through the app's flows.
 *  - [splitsFirstSixMinutesOfRealRecording]: offline transcription, embeddings, clustering, cuts, assignment, agreement
 *    with the user's old labels (lab/phone/db_dump.json recording 3, staged by lab/device/push_real.sh).
 *  - [liveOnRealRecording]: the same segments streamed through LiveSpeakerSession at 2x audio speed, compared with the
 *    offline cuts.
 * Reports go to cacheDir/test_data/ (pull with run-as, see lab/device/results/).
 */
@RunWith(AndroidJUnit4::class)
class RealRecordingSplitTest {

    private class Row(val seg: Int, val piece: Segment, val speaker: Int?, val cut: Boolean)

    private class Old(val startMs: Long, val endMs: Long, val speaker: Int)

    private class Agree {
        var n = 0
        var ok = 0
    }

    private class Transcript(val pcm: FloatArray, val segs: List<Segment>, val windows: Int, val speechRatio: Double)

    private class Offline(
        val perSeg: List<List<Segment>>,
        val rows: List<Row>,
        val k: Int,
        val secsText: String,
        val embStartsMs: LongArray,
        val labels: IntArray,
    )

    @Test
    fun splitsFirstSixMinutesOfRealRecording() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val audio = audioFile(ctx)
        val report = StringBuilder()
        fun line(s: String) {
            report.append(s).append('\n')
            DeviceTestData.report(s)
        }

        val t = transcribe(ctx, audio)
        line("decoded seconds=${f2(t.pcm.size / 16_000.0)}")
        line("vad windows=${t.windows} speechRatio=${f2(t.speechRatio)}")
        val segs = t.segs
        val segDur = segs.map { (it.endMs - it.startMs) / 1000.0 }
        val old = loadOld()
        val oldSegDur = old.map { (it.endMs - it.startMs) / 1000.0 }
        line("segments before=${segs.size} >12s=${segDur.count { it > 12.0 }} histogram(${histogram(segDur)})")
        line("user's old segments (all ${old.size}, first 6 min ${old.count { it.startMs < LIMIT_MS }}) " +
            ">12s=${oldSegDur.count { it > 12.0 }} >=20s=${oldSegDur.count { it >= 20.0 }} histogram(${histogram(oldSegDur)})")
        line("segments with wordStartsMs=${segs.count { it.wordStartsMs != null }}")

        val off = offline(ctx, audio, t)
        val pieces = off.perSeg.flatten()
        val cuts = pieces.size - segs.size
        val minutes = LIMIT_MS / 60_000.0
        line("segments before=${segs.size} after=${pieces.size} cuts=$cuts cutsPerMin=${f2(cuts / minutes)} " +
            "originalSegmentsCut=${off.perSeg.count { it.size > 1 }} afterHistogram(${histogram(pieces.map { (it.endMs - it.startMs) / 1000.0 })}) " +
            "after>12s=${pieces.count { it.endMs - it.startMs > 12_000L }}")
        line("speakers clusterK=${off.k} assignedDistinct=${off.rows.mapNotNull { it.speaker }.toSet().size} " +
            "clusterSpeakerSeconds=${off.secsText}")
        val pieceSeconds = off.rows.filter { it.speaker != null }.groupBy { it.speaker!! }
            .mapValues { (_, rs) -> rs.sumOf { (it.piece.endMs - it.piece.startMs) / 1000.0 } }
        line("speaker seconds (assigned pieces) " + pieceSeconds.toSortedMap().entries.joinToString { "${it.key}=${f2(it.value)}" } +
            " unassigned=${off.rows.count { it.speaker == null }}")

        line("PIECES (cut-created marked [CUT])")
        for (r in off.rows) {
            line("${f2(r.piece.startMs / 1000.0)}-${f2(r.piece.endMs / 1000.0)} spk=${r.speaker ?: "-"} " +
                "${if (r.cut) "[CUT]" else "     "} ${r.piece.text}")
        }

        // Agreement with the user's old labels; new speaker indices mapped to old ones by max overlap
        val overlap = HashMap<Pair<Int, Int>, Long>()
        for (r in off.rows) {
            val ns = r.speaker ?: continue
            for (o in old) {
                val ov = min(r.piece.endMs, o.endMs) - max(r.piece.startMs, o.startMs)
                if (ov > 0) overlap.merge(ns to o.speaker, ov, Long::plus)
            }
        }
        val mapping = HashMap<Int, Int>()
        val usedOld = HashSet<Int>()
        for ((key, _) in overlap.entries.sortedByDescending { it.value }) {
            if (key.first in mapping || key.second in usedOld) continue
            mapping[key.first] = key.second
            usedOld += key.second
        }
        val cutAgree = Agree()
        val plainAgree = Agree()
        var noRef = 0
        for (r in off.rows) {
            val mid = (r.piece.startMs + r.piece.endMs) / 2
            val ref = old.firstOrNull { mid >= it.startMs && mid < it.endMs }
            if (ref == null) {
                noRef++
                continue
            }
            val target = if (r.cut) cutAgree else plainAgree
            target.n++
            if (r.speaker != null && mapping[r.speaker] == ref.speaker) target.ok++
        }
        line("mapping new->old=$mapping (overlap ms ${overlap.entries.joinToString { "${it.key}:${it.value}" }})")
        line("agreement overall=${pct(cutAgree.ok + plainAgree.ok, cutAgree.n + plainAgree.n)} " +
            "cutPieces=${pct(cutAgree.ok, cutAgree.n)} (n=${cutAgree.n}) " +
            "uncutPieces=${pct(plainAgree.ok, plainAgree.n)} (n=${plainAgree.n}) noOldLabelAtMidpoint=$noRef")

        // Representative cut examples: distinct original segments that were cut, evenly spread
        val cutSegs = off.rows.filter { it.cut }.map { it.seg }.distinct()
        val picks = min(12, cutSegs.size)
        line("CUT EXAMPLES ($picks of ${cutSegs.size} cut segments)")
        for (j in 0 until picks) {
            val s = cutSegs[j * cutSegs.size / picks]
            val orig = segs[s]
            line("EX ${j + 1} original ${f2(orig.startMs / 1000.0)}-${f2(orig.endMs / 1000.0)} ${orig.text}")
            for (p in off.perSeg[s]) {
                line("   piece ${f2(p.startMs / 1000.0)}-${f2(p.endMs / 1000.0)} spk=${off.rows.first { it.piece === p }.speaker ?: "-"} ${p.text}")
            }
        }

        val failures = ArrayList<String>()
        for ((j, seg) in segs.withIndex()) {
            val ps = off.perSeg[j]
            if (tokens(seg.text) != ps.flatMap { tokens(it.text) }) failures += "segment $j: text changed by split"
            for (q in 1 until ps.size) {
                if (ps[q - 1].endMs != ps[q].startMs) failures += "segment $j: pieces not contiguous at ${ps[q].startMs}"
            }
            if (ps.first().startMs < seg.startMs || ps.last().endMs > seg.endMs) failures += "segment $j: piece outside segment"
        }
        for (r in off.rows) {
            if (r.speaker == null && hasSpeechWindow(r.piece, off.embStartsMs, off.labels)) {
                failures += "piece ${r.piece.startMs} has no speaker but a speech window"
            }
        }
        ctx.cacheDir.resolve("test_data").mkdirs()
        File(ctx.cacheDir, "test_data/real_split.txt").writeText(report.toString())
        assertTrue(failures.joinToString("; "), failures.isEmpty())
    }

    @Test
    fun liveOnRealRecording() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val audio = audioFile(ctx)
        val report = StringBuilder()
        fun line(s: String) {
            report.append(s).append('\n')
            DeviceTestData.report(s)
        }

        val t = transcribe(ctx, audio)
        val segs = t.segs
        val bySeg = segs.associateBy { it.startMs }
        val off = offline(ctx, audio, t)
        val offCuts = off.perSeg.flatMap { ps -> ps.drop(1).map { it.startMs } }

        // Live run: feed the PCM at SPEED x real time, queue each segment once the audio clock passes its end
        val events = ConcurrentLinkedQueue<Pair<Long, LiveSpeakerEvent>>()
        val sentNs = ConcurrentHashMap<Long, Long>()
        val session = LiveSpeakerSession(DeviceTestData.embeddingModel, DeviceTestData.threads, emptyList()) { evs ->
            val now = System.nanoTime()
            for (e in evs) events.add(now to e)
        }
        val pcm = t.pcm
        val block = FloatArray(LIVE_BLOCK)
        val t0 = System.nanoTime()
        var pos = 0
        var next = 0
        while (pos < pcm.size) {
            val n = min(LIVE_BLOCK, pcm.size - pos)
            System.arraycopy(pcm, pos, block, 0, n)
            session.feed(block, n)
            pos += n
            val fedMs = pos * 1000L / PCM_SAMPLE_RATE
            while (next < segs.size && segs[next].endMs <= fedMs) {
                sentNs[segs[next].startMs] = System.nanoTime()
                session.onSegment(segs[next])
                next++
            }
            val waitNs = t0 + (fedMs * 1_000_000.0 / SPEED).toLong() - System.nanoTime()
            if (waitNs > 0) Thread.sleep(waitNs / 1_000_000)
        }
        while (next < segs.size) {
            sentNs[segs[next].startMs] = System.nanoTime()
            session.onSegment(segs[next])
            next++
        }
        val wallS = (System.nanoTime() - t0) / 1e9
        val final = session.finish()
        line("live stream wall=${f2(wallS)}s for ${f2(pcm.size / 16_000.0)}s audio (speed $SPEED), thermal status see run notes")

        val all = events.toList()
        val splits = all.mapNotNull { (ns, e) -> (e as? LiveSpeakerEvent.Split)?.let { ns to it } }
        val labelStarts = HashSet<Long>()
        for ((_, e) in all) {
            if (e is LiveSpeakerEvent.Labels) for (u in e.updates) labelStarts += u.segmentStartMs
        }
        for ((_, s) in splits) if (s.pieces.isNotEmpty() && s.pieces.all { it.speaker != null }) labelStarts += s.segmentStartMs
        val finalKeys = final?.speakerBySegmentStart?.keys ?: emptySet()
        val unlabelled = segs.filter { it.startMs !in labelStarts && it.startMs !in finalKeys }

        val delays = splits.map { (ns, s) -> (ns - (sentNs[s.segmentStartMs] ?: ns)) / 1e6 * SPEED }.sorted()
        val mean = if (delays.isEmpty()) 0.0 else delays.average()
        val p95 = if (delays.isEmpty()) 0.0 else delays[min(delays.size - 1, (0.95 * delays.size).toInt())]
        line("live split events=${splits.size} (with cuts=${splits.count { it.second.pieces.size > 1 }}) " +
            "segments=${segs.size} labelled=${segs.size - unlabelled.size} unlabelled=${unlabelled.size}")
        line("delay (audio ms) mean=${f1(mean)} p95=${f1(p95)} max=${f1(delays.lastOrNull() ?: 0.0)}")
        line("final k=${final?.centroids?.size ?: "null"} offline k=${off.k} live speakers=${final?.names?.size ?: 0} named")

        data class LiveCut(val time: Long, val left: Segment, val right: Segment, val segStart: Long)
        val liveCuts = splits.flatMap { (_, s) ->
            s.pieces.zipWithNext().map { (a, b) -> LiveCut(b.startMs, a, b, s.segmentStartMs) }
        }
        val matchedOffline = HashSet<Int>()
        var coincide = 0
        val liveOnly = ArrayList<LiveCut>()
        for (c in liveCuts) {
            val j = offCuts.indices.minByOrNull { abs(offCuts[it] - c.time) }
            if (j != null && abs(offCuts[j] - c.time) <= COINCIDE_MS) {
                coincide++
                matchedOffline += j
            } else {
                liveOnly += c
            }
        }
        val offlineOnly = offCuts.indices.filter { it !in matchedOffline }.map { offCuts[it] }
        line("cuts: live=${liveCuts.size} offline=${offCuts.size} coincide(<=2s)=$coincide " +
            "liveOnly=${liveOnly.size} offlineOnly=${offlineOnly.size}")
        line("offlineOnly times: " + offlineOnly.joinToString { f1(it / 1000.0) })
        line("liveOnly times: " + liveOnly.joinToString { f1(it.time / 1000.0) })
        line("LIVE CUTS (all)")
        for (c in liveCuts) {
            line("cut t=${f2(c.time / 1000.0)} seg=${f2(c.segStart / 1000.0)} " +
                "L spk=${c.left.speaker ?: "-"} \"${c.left.text}\" | R spk=${c.right.speaker ?: "-"} \"${c.right.text}\"")
        }

        val failures = ArrayList<String>()
        session.failure?.let { failures += "live session failure: $it" }
        for ((_, s) in splits) {
            val orig = bySeg[s.segmentStartMs]
            if (orig == null) {
                failures += "split for unknown segment ${s.segmentStartMs}"
                continue
            }
            if (s.pieces.isEmpty()) {
                failures += "segment ${s.segmentStartMs}: empty pieces"
                continue
            }
            if (tokens(orig.text) != s.pieces.flatMap { tokens(it.text) }) failures += "segment ${s.segmentStartMs}: live text changed"
            for ((a, b) in s.pieces.zipWithNext()) {
                if (a.endMs != b.startMs) failures += "segment ${s.segmentStartMs}: pieces not contiguous at ${b.startMs}"
            }
            if (s.pieces.first().startMs != orig.startMs || s.pieces.last().endMs != orig.endMs) {
                failures += "segment ${s.segmentStartMs}: pieces do not span the segment"
            }
        }
        if (unlabelled.isNotEmpty()) failures += "${unlabelled.size} segments unlabelled"
        ctx.cacheDir.resolve("test_data").mkdirs()
        File(ctx.cacheDir, "test_data/live_real_split.txt").writeText(report.toString())
        assertTrue(failures.joinToString("; "), failures.isEmpty())
    }

    private fun audioFile(ctx: Context): File =
        File(ctx.filesDir, "recordings/$RECORDING").also { check(it.isFile) { "missing $it" } }

    /** First [LIMIT_MS] of the recording, transcribed with Zipformer and token timings, as TranscriberImpl does. */
    private fun transcribe(ctx: Context, audio: File): Transcript {
        val modelDir = File(ctx.filesDir, "models/$ZIPFORMER")
        check(ZipformerEngine.filesPresent(modelDir)) { "missing model $modelDir" }
        val pcm = DeviceTestData.decodeAll(audio, LIMIT_MS)
        val windows = ArrayList<SpeechWindow>()
        val vad = VadSegmenter(VadConfig(), 0L) { windows += it }
        val block = FloatArray(AudioDecoder.BLOCK_HINT)
        var pos = 0
        while (pos < pcm.size) {
            val n = min(block.size, pcm.size - pos)
            System.arraycopy(pcm, pos, block, 0, n)
            vad.push(block, n)
            pos += n
        }
        vad.flush()
        val segs = ArrayList<Segment>()
        val engine = ZipformerEngine.create(modelDir, DeviceTestData.threads)
        try {
            for (w in windows) engine.decode(w, { false }, segs)
        } finally {
            engine.release()
        }
        return Transcript(pcm, segs, windows.size, vad.speechRatio().toDouble())
    }

    /** Full offline flow on the transcript: embeddings, clustering, cuts, assignment (as DiarizerImpl.group). */
    private fun offline(ctx: Context, audio: File, t: Transcript): Offline {
        val segs = t.segs
        val starts = LongArray(segs.size) { segs[it].startMs }
        val ends = LongArray(segs.size) { segs[it].endMs }
        val cache = File(ctx.cacheDir, "test_data/cache/real_split_6min.emb").apply { parentFile!!.mkdirs(); delete() }
        DiarizeEngine.run(
            DiarizeRequest(
                audioPath = audio.path,
                embeddingModel = DeviceTestData.embeddingModel,
                threads = DeviceTestData.threads,
                durationMs = DeviceTestData.audioDurationMs(audio),
                embeddingCachePath = cache.path,
                segmentStartsMs = starts,
                segmentEndsMs = ends,
            ),
            { false },
        ) { _, _, _ -> }
        val emb = checkNotNull(EmbeddingCache.read(cache)) { "embedding cache unreadable" }
        check(EmbeddingCache.isValidFor(emb, DeviceTestData.embeddingModel, EmbeddingCache.fingerprint(starts, ends))) {
            "embedding cache does not match the segments"
        }
        val speechFrac = SpeakerClustering.speechFraction(emb.startsMs, SpeakerClustering.WINDOW_MS, starts, ends)
        val clustering = SpeakerClustering.diarizeWindows(emb.vectors, speechFrac)
        val labels = clustering.labels
        val perSeg = segs.map { SpeakerSplitter.splitAll(listOf(it), emb.startsMs, labels, SpeakerClustering.HOP_MS) }
        val pieces = perSeg.flatten()
        val turns = SpeakerClustering.labelsToTurns(emb.startsMs, labels)
        val assignment = SpeakerAssigner.mergeTinySpeakers(pieces, SpeakerAssigner.assign(pieces, turns))
        val rows = ArrayList<Row>()
        for ((j, ps) in perSeg.withIndex()) for (p in ps) rows += Row(j, p, assignment[p.startMs], ps.size > 1)
        val secsText = SpeakerClustering.speakerSeconds(speechFrac, labels, clustering.k).joinToString { f2(it) }
        return Offline(perSeg, rows, clustering.k, secsText, emb.startsMs, labels)
    }

    /** Tokens of a text as split on whitespace; a split must keep them in order. */
    private fun tokens(text: String): List<String> = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }

    /** True when a labelled (speech) window overlaps [piece]. */
    private fun hasSpeechWindow(piece: Segment, startsMs: LongArray, labels: IntArray): Boolean {
        for (i in startsMs.indices) {
            if (labels[i] < 0) continue
            if (startsMs[i] < piece.endMs && startsMs[i] + SpeakerClustering.WINDOW_MS > piece.startMs) return true
        }
        return false
    }

    /** The user's old segments of recording 3 with speakers (lab/device push_real.sh). */
    private fun loadOld(): List<Old> {
        val rows = Json.parseToJsonElement(File(DeviceTestData.dir, OLD_SEGMENTS).readText()).jsonArray
        return rows.mapNotNull { el ->
            val o = el.jsonObject
            val speaker = o["speaker"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.int ?: return@mapNotNull null
            Old(o.getValue("startMs").jsonPrimitive.long, o.getValue("endMs").jsonPrimitive.long, speaker)
        }
    }

    private fun histogram(durationsSec: List<Double>): String {
        val labels = listOf("<=5", "5-10", "10-12", "12-15", "15-20", ">20")
        val counts = IntArray(labels.size)
        for (d in durationsSec) {
            val bucket = when {
                d <= 5.0 -> 0
                d <= 10.0 -> 1
                d <= 12.0 -> 2
                d <= 15.0 -> 3
                d <= 20.0 -> 4
                else -> 5
            }
            counts[bucket]++
        }
        return labels.indices.joinToString(" ") { "${labels[it]}:${counts[it]}" }
    }

    private fun pct(ok: Int, n: Int): String = if (n == 0) "n/a" else "${f1(100.0 * ok / n)}% ($ok/$n)"

    private fun f1(x: Double) = String.format(Locale.ROOT, "%.1f", x)

    private fun f2(x: Double) = String.format(Locale.ROOT, "%.2f", x)

    private companion object {
        const val RECORDING = "rec_1797765925041.ogg"
        const val ZIPFORMER = "zipformer-he-66m-int8"
        const val OLD_SEGMENTS = "real_3_segments.json"
        const val LIMIT_MS = 360_000L
        /** Live stream: 100 ms blocks, fed at this multiple of real time. */
        const val SPEED = 2.0
        const val LIVE_BLOCK = 1_600
        /** A live cut within this distance of an offline cut counts as the same cut. */
        const val COINCIDE_MS = 2_000L
    }
}
