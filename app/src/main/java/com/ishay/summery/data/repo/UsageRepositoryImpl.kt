package com.ishay.summery.data.repo

import com.ishay.summery.data.db.AppDatabase
import com.ishay.summery.data.db.toDomain
import com.ishay.summery.data.db.toEntity
import com.ishay.summery.domain.SettingsRepository
import com.ishay.summery.domain.UsageRecord
import com.ishay.summery.domain.UsageRepository
import com.ishay.summery.domain.UsageTotals
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class UsageRepositoryImpl @Inject constructor(
    db: AppDatabase,
    private val settings: SettingsRepository,
) : UsageRepository {
    private val dao = db.usageDao()

    override suspend fun record(usage: UsageRecord) {
        val price = settings.current().prices.firstOrNull {
            it.provider == usage.provider && it.model.equals(usage.model, ignoreCase = true)
        }
        val cost = price?.let {
            usage.inputTokens / 1_000_000.0 * it.inputUsdPerMillion +
                usage.outputTokens / 1_000_000.0 * it.outputUsdPerMillion
        }
        dao.insert(usage.toEntity(cost))
    }

    override fun observeTotals(): Flow<UsageTotals> = dao.observeTotals().map { it.toDomain() }

    override fun observeTotalsForRecording(recordingId: Long): Flow<UsageTotals> =
        dao.observeTotalsForRecording(recordingId).map { it.toDomain() }

    override fun observeRecent(limit: Int): Flow<List<UsageRecord>> =
        dao.observeRecent(limit).map { list -> list.map { it.toDomain() } }

    override suspend fun clear() = dao.clear()
}
