package com.ishay.summery.data.db

import androidx.room.Entity

/** One row per digest: [kind] is `DigestKind.name`, [groupKey] the day or person key. JSON columns are null when absent or unreadable. */
@Entity(tableName = "digests", primaryKeys = ["kind", "groupKey"])
data class DigestEntity(
    val kind: String,
    val groupKey: String,
    val resultJson: String?,
    val pendingJson: String?,
    val error: String?,
    val callsDone: Int,
    val callsTotal: Int,
)
