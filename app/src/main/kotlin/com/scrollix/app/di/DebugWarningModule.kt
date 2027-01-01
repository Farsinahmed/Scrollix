package com.scrollix.app.di

import com.scrollix.app.diagnostics.AccessibilityEventDebugLogger
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class DebugWarningModule {
    @Binds
    @Singleton
    abstract fun bindDebugWarningProvider(impl: DebugWarningProviderImpl): DebugWarningProvider

    @Binds
    @Singleton
    abstract fun bindAccessibilityEventDebugLogger(
        impl: AccessibilityEventDebugLoggerImpl,
    ): AccessibilityEventDebugLogger
}
