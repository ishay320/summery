package com.ishay.summery.models.di

import com.ishay.summery.domain.ModelManager
import com.ishay.summery.models.ModelManagerImpl
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Named
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class ModelsModule {
    @Binds
    abstract fun bindModelManager(impl: ModelManagerImpl): ModelManager

    companion object {
        @Provides
        @Singleton
        @Named("download")
        fun downloadClient(): OkHttpClient = OkHttpClient.Builder()
            .readTimeout(60, TimeUnit.SECONDS)
            .connectTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }
}
