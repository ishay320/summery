package com.ishay.summery.tasks.di

import com.ishay.summery.domain.SummaryTaskExtractor
import com.ishay.summery.domain.TaskCommandRunner
import com.ishay.summery.domain.VoiceCommandController
import com.ishay.summery.tasks.SummaryTaskExtractorImpl
import com.ishay.summery.tasks.TaskCommandRunnerImpl
import com.ishay.summery.tasks.VoiceCommandControllerImpl
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class TasksModule {
    @Binds
    @Singleton
    abstract fun bindTaskCommandRunner(impl: TaskCommandRunnerImpl): TaskCommandRunner

    @Binds
    @Singleton
    abstract fun bindVoiceCommandController(impl: VoiceCommandControllerImpl): VoiceCommandController

    @Binds
    @Singleton
    abstract fun bindSummaryTaskExtractor(impl: SummaryTaskExtractorImpl): SummaryTaskExtractor
}
