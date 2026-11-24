package com.ishay.summery.recording.di

import com.ishay.summery.domain.RecorderController
import com.ishay.summery.domain.RecordingImporter
import com.ishay.summery.recording.RecorderControllerImpl
import com.ishay.summery.recording.RecordingImporterImpl
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class RecordingModule {
    @Binds
    @Singleton
    abstract fun bindRecorderController(impl: RecorderControllerImpl): RecorderController

    @Binds
    @Singleton
    abstract fun bindRecordingImporter(impl: RecordingImporterImpl): RecordingImporter
}
