package com.ishay.summery.transcribe.di

import com.ishay.summery.domain.Transcriber
import com.ishay.summery.transcribe.TranscriberImpl
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class TranscribeModule {
    @Binds
    @Singleton
    abstract fun bindTranscriber(impl: TranscriberImpl): Transcriber
}
