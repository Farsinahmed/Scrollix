package com.scrollix.app.di

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import com.scrollix.core.domain.BootInfo
import com.scrollix.core.domain.ElapsedClock
import com.scrollix.core.domain.WallClock
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.time.Instant
import java.time.ZoneId
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AndroidClockModule {

    @Provides
    @Singleton
    fun provideWallClock(): WallClock = object : WallClock {
        override fun now(): Instant = Instant.now()
        override fun zone(): ZoneId = ZoneId.systemDefault()
    }

    @Provides
    @Singleton
    fun provideElapsedClock(): ElapsedClock = object : ElapsedClock {
        override fun nowMs(): Long = SystemClock.elapsedRealtime()
    }

    @Provides
    @Singleton
    fun provideBootInfo(@ApplicationContext context: Context): BootInfo = object : BootInfo {
        override fun bootCount(): Int =
            Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)
    }
}
