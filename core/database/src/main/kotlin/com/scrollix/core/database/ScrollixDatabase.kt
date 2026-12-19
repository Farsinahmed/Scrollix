package com.scrollix.core.database

import androidx.room.Database
import androidx.room.RoomDatabase
import com.scrollix.core.database.dao.BaselineDao
import com.scrollix.core.database.dao.DailyUsageDao
import com.scrollix.core.database.dao.FlushCheckpointDao
import com.scrollix.core.database.dao.LockStateDao
import com.scrollix.core.database.dao.LockedIntervalDao
import com.scrollix.core.database.dao.ScrollSessionDao
import com.scrollix.core.database.dao.TrackedAppDao
import com.scrollix.core.database.dao.UnlockReasonDao
import com.scrollix.core.database.dao.WeeklyReportDao
import com.scrollix.core.database.entity.BaselineEntity
import com.scrollix.core.database.entity.DailyUsageEntity
import com.scrollix.core.database.entity.FlushCheckpointEntity
import com.scrollix.core.database.entity.LockStateEntity
import com.scrollix.core.database.entity.LockedIntervalEntity
import com.scrollix.core.database.entity.ScrollSessionEntity
import com.scrollix.core.database.entity.TrackedAppEntity
import com.scrollix.core.database.entity.UnlockReasonEntity
import com.scrollix.core.database.entity.WeeklyReportEntity

@Database(
    entities = [
        TrackedAppEntity::class,
        DailyUsageEntity::class,
        ScrollSessionEntity::class,
        LockStateEntity::class,
        LockedIntervalEntity::class,
        UnlockReasonEntity::class,
        BaselineEntity::class,
        WeeklyReportEntity::class,
        FlushCheckpointEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class ScrollixDatabase : RoomDatabase() {
    abstract fun trackedAppDao(): TrackedAppDao
    abstract fun dailyUsageDao(): DailyUsageDao
    abstract fun scrollSessionDao(): ScrollSessionDao
    abstract fun lockStateDao(): LockStateDao
    abstract fun lockedIntervalDao(): LockedIntervalDao
    abstract fun unlockReasonDao(): UnlockReasonDao
    abstract fun baselineDao(): BaselineDao
    abstract fun weeklyReportDao(): WeeklyReportDao
    abstract fun flushCheckpointDao(): FlushCheckpointDao

    companion object {
        const val DATABASE_NAME = "scrollix.db"
    }
}
