package com.scrollix.app.di

import javax.inject.Inject
import javax.inject.Singleton

/**
 * Release builds never inspect or warn about debug spike services.
 */
@Singleton
class DebugWarningProviderImpl @Inject constructor() : DebugWarningProvider {
    override fun getDualServiceWarning(): String? = null
}
