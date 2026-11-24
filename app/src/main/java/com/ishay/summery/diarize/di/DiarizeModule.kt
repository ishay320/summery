package com.ishay.summery.diarize.di

import com.ishay.summery.diarize.DiarizerImpl
import com.ishay.summery.domain.Diarizer
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class DiarizeModule {
    @Binds
    @Singleton
    abstract fun bindDiarizer(impl: DiarizerImpl): Diarizer
}
