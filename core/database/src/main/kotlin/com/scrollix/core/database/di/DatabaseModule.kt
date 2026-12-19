package com.scrollix.core.database.di

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import com.scrollix.core.database.ScrollixDatabase
import com.scrollix.core.database.dao.BaselineDao
import com.scrollix.core.database.dao.DailyUsageDao
import com.scrollix.core.database.dao.FlushCheckpointDao
import com.scrollix.core.database.dao.LockStateDao
import com.scrollix.core.database.dao.LockedIntervalDao
import com.scrollix.core.database.dao.ScrollSessionDao
import com.scrollix.core.database.dao.TrackedAppDao
import com.scrollix.core.database.dao.UnlockReasonDao
import com.scrollix.core.database.dao.WeeklyReportDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): ScrollixDatabase =
        Room.databaseBuilder(
            context,
            ScrollixDatabase::class.java,
            ScrollixDatabase.DATABASE_NAME,
        )
            .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            .build()

    @Provides
    fun provideTrackedAppDao(db: ScrollixDatabase): TrackedAppDao = db.trackedAppDao()

    @Provides
    fun provideDailyUsageDao(db: ScrollixDatabase): DailyUsageDao = db.dailyUsageDao()

    @Provides
    fun provideScrollSessionDao(db: ScrollixDatabase): ScrollSessionDao = db.scrollSessionDao()

    @Provides
    fun provideLockStateDao(db: ScrollixDatabase): LockStateDao = db.lockStateDao()

    @Provides
    fun provideLockedIntervalDao(db: ScrollixDatabase): LockedIntervalDao = db.lockedIntervalDao()

    @Provides
    fun provideUnlockReasonDao(db: ScrollixDatabase): UnlockReasonDao = db.unlockReasonDao()

    @Provides
    fun provideBaselineDao(db: ScrollixDatabase): BaselineDao = db.baselineDao()

    @Provides
    fun provideWeeklyReportDao(db: ScrollixDatabase): WeeklyReportDao = db.weeklyReportDao()

    @Provides
    fun provideFlushCheckpointDao(db: ScrollixDatabase): FlushCheckpointDao = db.flushCheckpointDao()
}
