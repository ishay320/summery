package com.ishay.summery.pipeline.di

import android.content.Context
import androidx.work.WorkManager
import com.ishay.summery.domain.Exporter
import com.ishay.summery.domain.Pipeline
import com.ishay.summery.pipeline.ExporterImpl
import com.ishay.summery.pipeline.PipelineImpl
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class PipelineModule {
    @Binds @Singleton abstract fun pipeline(impl: PipelineImpl): Pipeline
    @Binds @Singleton abstract fun exporter(impl: ExporterImpl): Exporter

    companion object {
        @Provides @Singleton
        fun workManager(@ApplicationContext context: Context): WorkManager = WorkManager.getInstance(context)
    }
}
