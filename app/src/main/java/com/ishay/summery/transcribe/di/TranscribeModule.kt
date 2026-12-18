package com.ishay.summery.transcribe.di

import com.ishay.summery.domain.Dictation
import com.ishay.summery.domain.LiveTranscriber
import com.ishay.summery.domain.Transcriber
import com.ishay.summery.domain.VoiceTranscriber
import com.ishay.summery.domain.WhisperAcceleration
import com.ishay.summery.transcribe.DictationImpl
import com.ishay.summery.transcribe.LiveTranscriberImpl
import com.ishay.summery.transcribe.TranscriberImpl
import com.ishay.summery.transcribe.VoiceTranscriberImpl
import com.ishay.summery.transcribe.WhisperAccelerationImpl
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

    @Binds
    abstract fun bindLiveTranscriber(impl: LiveTranscriberImpl): LiveTranscriber

    @Binds
    abstract fun bindWhisperAcceleration(impl: WhisperAccelerationImpl): WhisperAcceleration

    @Binds
    @Singleton
    abstract fun bindVoiceTranscriber(impl: VoiceTranscriberImpl): VoiceTranscriber

    @Binds
    @Singleton
    abstract fun bindDictation(impl: DictationImpl): Dictation
}
