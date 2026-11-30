package com.ishay.summery.data.db

import androidx.room.TypeConverter
import com.ishay.summery.domain.ProviderType
import com.ishay.summery.domain.RecordingSource
import com.ishay.summery.domain.StageStatus
import com.ishay.summery.domain.TaskStatus

class Converters {
    @TypeConverter fun sourceToString(v: RecordingSource): String = v.name
    @TypeConverter fun stringToSource(v: String): RecordingSource = RecordingSource.valueOf(v)

    @TypeConverter fun stageToString(v: StageStatus): String = v.name
    @TypeConverter fun stringToStage(v: String): StageStatus = StageStatus.valueOf(v)

    @TypeConverter fun providerToString(v: ProviderType): String = v.name
    @TypeConverter fun stringToProvider(v: String): ProviderType = ProviderType.valueOf(v)

    @TypeConverter fun taskStatusToString(v: TaskStatus): String = v.name
    @TypeConverter fun stringToTaskStatus(v: String): TaskStatus = TaskStatus.valueOf(v)
}
