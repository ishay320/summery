package com.ishay.summery.data.repo

import androidx.room.withTransaction
import com.ishay.summery.data.db.AppDatabase
import com.ishay.summery.data.db.DigestEntity
import com.ishay.summery.domain.Digest
import com.ishay.summery.domain.DigestKind
import com.ishay.summery.domain.DigestRange
import com.ishay.summery.domain.DigestRepository
import com.ishay.summery.domain.DigestRequest
import com.ishay.summery.domain.DigestResult
import com.ishay.summery.domain.DigestSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DigestRepositoryImpl @Inject constructor(
    private val db: AppDatabase,
) : DigestRepository {
    private val dao = db.digestDao()

    override fun observe(kind: DigestKind, key: String): Flow<Digest?> =
        dao.observe(kind.name, key).map { it?.toDomain() }

    override fun observeAll(): Flow<List<Digest>> = dao.observeAll().map { list -> list.map { it.toDomain() } }

    override suspend fun get(kind: DigestKind, key: String): Digest? = dao.get(kind.name, key)?.toDomain()

    override suspend fun setPending(request: DigestRequest) = db.withTransaction {
        val row = dao.get(request.kind.name, request.key)
        dao.upsert(
            DigestEntity(
                kind = request.kind.name,
                groupKey = request.key,
                resultJson = row?.resultJson,
                pendingJson = json.encodeToString(request.toDto()),
                error = null,
                callsDone = 0,
                callsTotal = 0,
            ),
        )
    }

    override suspend fun setProgress(kind: DigestKind, key: String, callsDone: Int, callsTotal: Int) = db.withTransaction {
        val row = dao.get(kind.name, key) ?: return@withTransaction
        if (row.pendingJson.decodePending() == null) return@withTransaction
        dao.upsert(row.copy(callsDone = callsDone, callsTotal = callsTotal))
    }

    override suspend fun setError(kind: DigestKind, key: String, message: String) = db.withTransaction {
        val row = dao.get(kind.name, key) ?: return@withTransaction
        if (row.pendingJson.decodePending() == null) return@withTransaction
        dao.upsert(row.copy(error = message))
    }

    override suspend fun save(result: DigestResult) = db.withTransaction {
        val request = result.request
        val row = dao.get(request.kind.name, request.key) ?: return@withTransaction
        if (row.pendingJson.decodePending() != request) return@withTransaction
        dao.upsert(
            row.copy(
                resultJson = json.encodeToString(result.toDto()),
                pendingJson = null,
                error = null,
                callsDone = 0,
                callsTotal = 0,
            ),
        )
    }

    override suspend fun clearPending(kind: DigestKind, key: String) = db.withTransaction {
        val row = dao.get(kind.name, key) ?: return@withTransaction
        if (row.resultJson.decodeResult() == null) {
            dao.delete(kind.name, key)
        } else {
            dao.upsert(row.copy(pendingJson = null, error = null, callsDone = 0, callsTotal = 0))
        }
    }

    override suspend fun delete(kind: DigestKind, key: String) = dao.delete(kind.name, key)

    private fun DigestEntity.toDomain(): Digest = Digest(
        kind = DigestKind.valueOf(kind),
        key = groupKey,
        result = resultJson.decodeResult(),
        pending = pendingJson.decodePending(),
        error = error,
        callsDone = callsDone,
        callsTotal = callsTotal,
    )
}

private val json = Json { ignoreUnknownKeys = true }

@Serializable
private data class SourceDto(val recordingId: Long, val title: String, val startMs: Long, val summaryAt: Long, val included: Boolean)

@Serializable
private data class RequestDto(
    val kind: String,
    val key: String,
    val title: String,
    val range: String,
    val sinceMs: Long,
    val sources: List<SourceDto>,
    val ownerName: String?,
)

@Serializable
private data class ResultDto(val request: RequestDto, val markdown: String, val model: String, val createdAt: Long)

private fun DigestRequest.toDto() = RequestDto(
    kind = kind.name,
    key = key,
    title = title,
    range = range.name,
    sinceMs = sinceMs,
    sources = sources.map { SourceDto(it.recordingId, it.title, it.startMs, it.summaryAt, it.included) },
    ownerName = ownerName,
)

private fun DigestResult.toDto() = ResultDto(request.toDto(), markdown, model, createdAt)

private fun RequestDto.toDomain() = DigestRequest(
    kind = DigestKind.valueOf(kind),
    key = key,
    title = title,
    range = DigestRange.valueOf(range),
    sinceMs = sinceMs,
    sources = sources.map { DigestSource(it.recordingId, it.title, it.startMs, it.summaryAt, it.included) },
    ownerName = ownerName,
)

private fun String?.decodePending(): DigestRequest? =
    this?.let { runCatching { json.decodeFromString<RequestDto>(it).toDomain() }.getOrNull() }

private fun String?.decodeResult(): DigestResult? = this?.let {
    runCatching {
        val dto = json.decodeFromString<ResultDto>(it)
        DigestResult(dto.request.toDomain(), dto.markdown, dto.model, dto.createdAt)
    }.getOrNull()
}
