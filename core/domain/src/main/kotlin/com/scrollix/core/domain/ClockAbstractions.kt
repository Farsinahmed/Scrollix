package com.scrollix.core.domain

import java.time.Instant
import java.time.ZoneId

interface WallClock {
    fun now(): Instant
    fun zone(): ZoneId
    fun nowMs(): Long = now().toEpochMilli()
}

interface ElapsedClock {
    fun nowMs(): Long
}

interface BootInfo {
    fun bootCount(): Int
}
