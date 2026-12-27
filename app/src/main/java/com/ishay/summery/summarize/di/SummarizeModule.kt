package com.ishay.summery.summarize.di

import com.ishay.summery.domain.PricingFetcher
import com.ishay.summery.domain.TranscriptChat
import com.ishay.summery.domain.LlmCompletion
import com.ishay.summery.summarize.TranscriptChatImpl
import com.ishay.summery.summarize.LlmCompletionImpl
import com.ishay.summery.domain.ProviderModelLister
import com.ishay.summery.domain.SummaryProgress
import com.ishay.summery.summarize.GeminiPricingFetcher
import com.ishay.summery.summarize.SummaryProgressImpl
import com.ishay.summery.domain.SecretStore
import com.ishay.summery.domain.Summarizer
import com.ishay.summery.summarize.ProviderModelListerImpl
import com.ishay.summery.summarize.SecretStoreImpl
import com.ishay.summery.summarize.SummarizerImpl
import com.ishay.summery.domain.DigestScheduler
import com.ishay.summery.summarize.DigestSchedulerImpl
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit
import javax.inject.Named
import javax.inject.Singleton
import okhttp3.OkHttpClient

@Module
@InstallIn(SingletonComponent::class)
abstract class SummarizeModule {
    @Binds
    @Singleton
    abstract fun bindSummarizer(impl: SummarizerImpl): Summarizer

    @Binds
    @Singleton
    abstract fun bindSecretStore(impl: SecretStoreImpl): SecretStore

    @Binds
    @Singleton
    abstract fun bindProviderModelLister(impl: ProviderModelListerImpl): ProviderModelLister

    @Binds
    @Singleton
    abstract fun bindSummaryProgress(impl: SummaryProgressImpl): SummaryProgress

    @Binds
    @Singleton
    abstract fun bindTranscriptChat(impl: TranscriptChatImpl): TranscriptChat

    @Binds
    @Singleton
    abstract fun bindLlmCompletion(impl: LlmCompletionImpl): LlmCompletion

    @Binds
    @Singleton
    abstract fun bindPricingFetcher(impl: GeminiPricingFetcher): PricingFetcher

    @Binds
    @Singleton
    abstract fun bindDigestScheduler(impl: DigestSchedulerImpl): DigestScheduler

    companion object {
        /** Retries are handled by LlmHttp (429/5xx only), so OkHttp's own connection retry stays at its default. */
        @Provides
        @Singleton
        @Named("llm")
        fun provideLlmClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(180, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()
    }
}
