package com.ishay.summery.tasks.sync.di

import com.ishay.summery.domain.TaskSource
import com.ishay.summery.domain.TaskSyncManager
import com.ishay.summery.tasks.sync.TaskSyncManagerImpl
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.Multibinds
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class TaskSyncModule {
    /** Task sources contribute with @IntoSet; empty is allowed. */
    @Multibinds
    abstract fun taskSources(): Set<TaskSource>

    @Binds
    @Singleton
    abstract fun bindTaskSyncManager(impl: TaskSyncManagerImpl): TaskSyncManager
}
