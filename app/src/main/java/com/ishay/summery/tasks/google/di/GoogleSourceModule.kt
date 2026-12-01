package com.ishay.summery.tasks.google.di

import com.ishay.summery.domain.TaskSource
import com.ishay.summery.tasks.google.GoogleTaskSource
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet

@Module
@InstallIn(SingletonComponent::class)
internal abstract class GoogleSourceModule {
    @Binds
    @IntoSet
    abstract fun googleTaskSource(impl: GoogleTaskSource): TaskSource
}
