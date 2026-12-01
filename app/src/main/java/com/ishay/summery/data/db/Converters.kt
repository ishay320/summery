package com.ishay.summery.data.db

import androidx.room.TypeConverter
import com.ishay.summery.domain.ProviderType
import com.ishay.summery.domain.RecordingSource
import com.ishay.summery.domain.StageStatus
import com.ishay.summery.domain.TaskStatus
import com.ishay.summery.domain.TaskSyncState

class Converters {
    @TypeConverter fun sourceToString(v: RecordingSource): String = v.name
    @TypeConverter fun stringToSource(v: String): RecordingSource = RecordingSource.valueOf(v)

    @TypeConverter fun stageToString(v: StageStatus): String = v.name
    @TypeConverter fun stringToStage(v: String): StageStatus = StageStatus.valueOf(v)

    @TypeConverter fun providerToString(v: ProviderType): String = v.name
    @TypeConverter fun stringToProvider(v: String): ProviderType = ProviderType.valueOf(v)

    @TypeConverter fun taskStatusToString(v: TaskStatus): String = v.name
    @TypeConverter fun stringToTaskStatus(v: String): TaskStatus = TaskStatus.valueOf(v)

    @TypeConverter fun syncStateToInt(v: TaskSyncState): Int = when (v) {
        TaskSyncState.CLEAN -> 0
        TaskSyncState.DIRTY -> 1
        TaskSyncState.DELETED -> 2
    }
    @TypeConverter fun intToSyncState(v: Int): TaskSyncState = when (v) {
        0 -> TaskSyncState.CLEAN
        1 -> TaskSyncState.DIRTY
        2 -> TaskSyncState.DELETED
        else -> error("Unknown task sync state $v")
    }
}
