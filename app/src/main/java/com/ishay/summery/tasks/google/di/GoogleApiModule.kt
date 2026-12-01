package com.ishay.summery.tasks.google.di

import com.ishay.summery.tasks.google.GoogleAuth
import com.ishay.summery.tasks.google.GoogleAuthImpl
import com.ishay.summery.tasks.google.GoogleTasksRemote
import com.ishay.summery.tasks.google.GoogleTasksRemoteImpl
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
internal abstract class GoogleApiModule {

    @Binds
    @Singleton
    abstract fun bindGoogleTasksRemote(impl: GoogleTasksRemoteImpl): GoogleTasksRemote

    @Binds
    @Singleton
    abstract fun bindGoogleAuth(impl: GoogleAuthImpl): GoogleAuth

    companion object {
        @Provides
        @Singleton
        @Named("google")
        fun provideGoogleHttpClient(@Named("llm") base: OkHttpClient): OkHttpClient =
            base.newBuilder().callTimeout(60, TimeUnit.SECONDS).build()
    }
}
