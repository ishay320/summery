package com.ishay.summery.diarize.di

import com.ishay.summery.diarize.DiarizerImpl
import com.ishay.summery.diarize.SpeakerProgressImpl
import com.ishay.summery.diarize.VoiceEnrollerImpl
import com.ishay.summery.domain.Diarizer
import com.ishay.summery.domain.SpeakerProgress
import com.ishay.summery.domain.VoiceEnroller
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

    @Binds
    @Singleton
    abstract fun bindSpeakerProgress(impl: SpeakerProgressImpl): SpeakerProgress

    @Binds
    @Singleton
    abstract fun bindVoiceEnroller(impl: VoiceEnrollerImpl): VoiceEnroller
}
