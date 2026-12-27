package com.ishay.summery.data.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room.Room
import com.ishay.summery.data.db.AppDatabase
import com.ishay.summery.data.db.MIGRATION_1_2
import com.ishay.summery.data.db.MIGRATION_2_3
import com.ishay.summery.data.db.MIGRATION_3_4
import com.ishay.summery.data.db.MIGRATION_4_5
import com.ishay.summery.data.db.MIGRATION_5_6
import com.ishay.summery.data.db.MIGRATION_6_7
import com.ishay.summery.data.db.MIGRATION_7_8
import com.ishay.summery.data.db.MIGRATION_8_9
import com.ishay.summery.data.db.MIGRATION_9_10
import com.ishay.summery.data.db.MIGRATION_10_11
import com.ishay.summery.data.db.MIGRATION_11_12
import com.ishay.summery.data.db.MIGRATION_12_13
import com.ishay.summery.data.db.MIGRATION_13_14
import com.ishay.summery.data.db.MIGRATION_14_15
import com.ishay.summery.data.db.MIGRATION_15_16
import com.ishay.summery.data.db.MIGRATION_16_17
import com.ishay.summery.data.db.MIGRATION_17_18
import com.ishay.summery.data.db.MIGRATION_18_19
import com.ishay.summery.data.db.DigestDao
import com.ishay.summery.data.db.RecordingDao
import com.ishay.summery.data.db.SummaryDao
import com.ishay.summery.data.db.SummaryNoteDao
import com.ishay.summery.data.db.SummaryVersionDao
import com.ishay.summery.data.db.TranscriptDao
import com.ishay.summery.data.db.UsageDao
import com.ishay.summery.data.db.TaskDao
import com.ishay.summery.data.db.TagDao
import com.ishay.summery.data.feedback.FirestoreFeedbackRepository
import com.ishay.summery.data.presets.PromptPresetRepositoryImpl
import com.ishay.summery.data.repo.DigestRepositoryImpl
import com.ishay.summery.data.repo.RecordingRepositoryImpl
import com.ishay.summery.data.repo.GroupRepositoryImpl
import com.ishay.summery.data.repo.SpeakerRegistryImpl
import com.ishay.summery.data.repo.SummaryNoteRepositoryImpl
import com.ishay.summery.data.repo.SummaryRepositoryImpl
import com.ishay.summery.data.repo.TagRepositoryImpl
import com.ishay.summery.data.repo.TranscriptRepositoryImpl
import com.ishay.summery.data.repo.UsageRepositoryImpl
import com.ishay.summery.data.repo.TaskRepositoryImpl
import com.ishay.summery.data.repo.TaskSyncStoreImpl
import com.ishay.summery.data.settings.SettingsRepositoryImpl
import com.ishay.summery.data.update.GitHubUpdateChecker
import com.ishay.summery.domain.DigestRepository
import com.ishay.summery.domain.FeedbackRepository
import com.ishay.summery.domain.GroupRepository
import com.ishay.summery.domain.PromptPresetRepository
import com.ishay.summery.domain.RecordingRepository
import com.ishay.summery.domain.SettingsRepository
import com.ishay.summery.domain.SpeakerRegistry
import com.ishay.summery.domain.SummaryNoteRepository
import com.ishay.summery.domain.SummaryRepository
import com.ishay.summery.domain.TagRepository
import com.ishay.summery.domain.TranscriptRepository
import com.ishay.summery.domain.UsageRepository
import com.ishay.summery.domain.TaskRepository
import com.ishay.summery.domain.TaskSyncStore
import com.ishay.summery.domain.UpdateChecker
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Qualifier
import javax.inject.Singleton

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class SettingsStore

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class PresetsStore

@Module
@InstallIn(SingletonComponent::class)
abstract class DataModule {
    @Binds abstract fun recordings(impl: RecordingRepositoryImpl): RecordingRepository
    @Binds abstract fun groups(impl: GroupRepositoryImpl): GroupRepository
    @Binds abstract fun transcripts(impl: TranscriptRepositoryImpl): TranscriptRepository
    @Binds abstract fun speakerRegistry(impl: SpeakerRegistryImpl): SpeakerRegistry
    @Binds abstract fun summaries(impl: SummaryRepositoryImpl): SummaryRepository
    @Binds abstract fun summaryNotes(impl: SummaryNoteRepositoryImpl): SummaryNoteRepository
    @Binds abstract fun presets(impl: PromptPresetRepositoryImpl): PromptPresetRepository
    @Binds abstract fun settings(impl: SettingsRepositoryImpl): SettingsRepository
    @Binds abstract fun usage(impl: UsageRepositoryImpl): UsageRepository
    @Binds abstract fun tasks(impl: TaskRepositoryImpl): TaskRepository
    @Binds abstract fun tags(impl: TagRepositoryImpl): TagRepository
    @Binds abstract fun taskSync(impl: TaskSyncStoreImpl): TaskSyncStore
    @Binds abstract fun feedback(impl: FirestoreFeedbackRepository): FeedbackRepository
    @Binds abstract fun updateChecker(impl: GitHubUpdateChecker): UpdateChecker
    @Binds abstract fun digests(impl: DigestRepositoryImpl): DigestRepository

    companion object {
        @Provides @Singleton
        fun database(@ApplicationContext context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "summery.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18, MIGRATION_18_19)
                .build()

        @Provides fun recordingDao(db: AppDatabase): RecordingDao = db.recordingDao()
        @Provides fun transcriptDao(db: AppDatabase): TranscriptDao = db.transcriptDao()
        @Provides fun summaryDao(db: AppDatabase): SummaryDao = db.summaryDao()
        @Provides fun summaryNoteDao(db: AppDatabase): SummaryNoteDao = db.summaryNoteDao()
        @Provides fun summaryVersionDao(db: AppDatabase): SummaryVersionDao = db.summaryVersionDao()
        @Provides fun usageDao(db: AppDatabase): UsageDao = db.usageDao()
        @Provides fun taskDao(db: AppDatabase): TaskDao = db.taskDao()
        @Provides fun tagDao(db: AppDatabase): TagDao = db.tagDao()
        @Provides fun digestDao(db: AppDatabase): DigestDao = db.digestDao()

        @Provides @Singleton @SettingsStore
        fun settingsStore(@ApplicationContext context: Context): DataStore<Preferences> =
            PreferenceDataStoreFactory.create(produceFile = { context.preferencesDataStoreFile("settings") })

        @Provides @Singleton @PresetsStore
        fun presetsStore(@ApplicationContext context: Context): DataStore<Preferences> =
            PreferenceDataStoreFactory.create(produceFile = { context.preferencesDataStoreFile("presets") })
    }
}
