package com.scrollix.core.data.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.scrollix.core.model.AppNotificationEntry
import com.scrollix.core.model.AppSettings
import com.scrollix.core.model.CountingMode
import com.scrollix.core.model.DateKeyUtils
import com.scrollix.core.model.LockExtensionGrant
import com.scrollix.core.model.ScrollReliability
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "scrollix_settings")

@Singleton
class SettingsDataStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val onboardingPrefs = context.getSharedPreferences("scrollix_onboarding_prefs", Context.MODE_PRIVATE)

    fun isOnboardingCompleteSync(): Boolean =
        onboardingPrefs.getBoolean(KEY_IS_ONBOARDING_COMPLETE, false)

    val settings: Flow<AppSettings> = context.settingsDataStore.data.map { prefs ->
        val datastoreDone = prefs[KEY_ONBOARDING_DONE] ?: false
        val syncDone = isOnboardingCompleteSync()
        if (datastoreDone && !syncDone) {
            onboardingPrefs.edit().putBoolean(KEY_IS_ONBOARDING_COMPLETE, true).apply()
        }
        AppSettings(
            unlockDurationMin = prefs[KEY_UNLOCK_DURATION_MIN] ?: AppSettings.DEFAULT_UNLOCK_DURATION_MIN,
            breakReminderMin = prefs[KEY_BREAK_REMINDER_MIN] ?: AppSettings.DEFAULT_BREAK_REMINDER_MIN,
            breakGapSeconds = prefs[KEY_BREAK_GAP_SECONDS] ?: AppSettings.DEFAULT_BREAK_GAP_SECONDS,
            breakSnoozeMin = prefs[KEY_BREAK_SNOOZE_MIN] ?: AppSettings.DEFAULT_BREAK_SNOOZE_MIN,
            warningThresholds = parseThresholds(prefs[KEY_WARNING_THRESHOLDS]),
            perAppScrollDebounceMs = decodeMap(prefs[KEY_DEBOUNCE_MAP]),
            perAppMinVerticalDeltaPx = decodeMap(prefs[KEY_MIN_DY_MAP]),
            perAppAllowUnknownDirection = decodeMap(prefs[KEY_ALLOW_UNKNOWN_MAP]),
            perAppCountingMode = decodeMap<String>(prefs[KEY_COUNTING_MODE_MAP])
                .mapValues { runCatching { CountingMode.valueOf(it.value) }.getOrDefault(CountingMode.AUTO) },
            perAppReliability = decodeMap<String>(prefs[KEY_RELIABILITY_MAP])
                .mapValues { runCatching { ScrollReliability.valueOf(it.value) }.getOrDefault(ScrollReliability.GOOD) },
            perAppLockExtensions = decodeMap<LockExtensionGrant>(prefs[KEY_LOCK_EXTENSIONS_MAP]),
            skipObserveBaseline = prefs[KEY_SKIP_OBSERVE] ?: true,
            installTimestampMs = prefs[KEY_INSTALL_TS_MS] ?: 0L,
            installDateKey = prefs[KEY_INSTALL_DATE_KEY] ?: "",
            onboardingCompleted = datastoreDone || syncDone,
            floatingShortcutEnabled = prefs[KEY_FLOATING_SHORTCUT_ENABLED] ?: false,
        )
    }

    val sentWarningKeys: Flow<Set<String>> = context.settingsDataStore.data.map { prefs ->
        prefs[KEY_SENT_WARNINGS] ?: emptySet()
    }

    val notificationFeed: Flow<List<AppNotificationEntry>> = context.settingsDataStore.data.map { prefs ->
        decodeNotificationList(prefs[KEY_NOTIFICATION_FEED])
    }

    suspend fun current(): AppSettings = settings.first()

    suspend fun ensureInstallInitialized(nowWallMs: Long, zoneId: ZoneId) {
        context.settingsDataStore.edit { prefs ->
            if ((prefs[KEY_INSTALL_TS_MS] ?: 0L) <= 0L) {
                prefs[KEY_INSTALL_TS_MS] = nowWallMs
                prefs[KEY_INSTALL_DATE_KEY] = DateKeyUtils.dateKeyFromEpochMillis(nowWallMs, zoneId)
            }
        }
    }

    suspend fun setOnboardingCompleted(completed: Boolean) {
        onboardingPrefs.edit().putBoolean(KEY_IS_ONBOARDING_COMPLETE, completed).commit()
        context.settingsDataStore.edit { it[KEY_ONBOARDING_DONE] = completed }
    }

    suspend fun setFloatingShortcutEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[KEY_FLOATING_SHORTCUT_ENABLED] = enabled }
    }

    suspend fun setUnlockDurationMin(minutes: Int) {
        context.settingsDataStore.edit { it[KEY_UNLOCK_DURATION_MIN] = minutes.coerceIn(1, 60) }
    }

    suspend fun setBreakReminderMin(minutes: Int) {
        context.settingsDataStore.edit { it[KEY_BREAK_REMINDER_MIN] = minutes.coerceIn(1, 120) }
    }

    suspend fun setBreakGapSeconds(seconds: Int) {
        context.settingsDataStore.edit { it[KEY_BREAK_GAP_SECONDS] = seconds.coerceIn(5, 300) }
    }

    suspend fun setWarningThresholds(thresholds: List<Int>) {
        val cleaned = thresholds.filter { it in 10..100 }.distinct().sorted()
        context.settingsDataStore.edit { it[KEY_WARNING_THRESHOLDS] = cleaned.joinToString(",") }
    }

    suspend fun setPerAppScrollDebounce(packageName: String, debounceMs: Long) {
        context.settingsDataStore.edit { prefs ->
            val map = decodeMap<Long>(prefs[KEY_DEBOUNCE_MAP]).toMutableMap()
            map[packageName] = debounceMs
            prefs[KEY_DEBOUNCE_MAP] = json.encodeToString(map)
        }
    }

    suspend fun setPerAppMinVerticalDelta(packageName: String, minDy: Int) {
        context.settingsDataStore.edit { prefs ->
            val map = decodeMap<Int>(prefs[KEY_MIN_DY_MAP]).toMutableMap()
            map[packageName] = minDy
            prefs[KEY_MIN_DY_MAP] = json.encodeToString(map)
        }
    }

    suspend fun setPerAppAllowUnknownDirection(packageName: String, allow: Boolean) {
        context.settingsDataStore.edit { prefs ->
            val map = decodeMap<Boolean>(prefs[KEY_ALLOW_UNKNOWN_MAP]).toMutableMap()
            map[packageName] = allow
            prefs[KEY_ALLOW_UNKNOWN_MAP] = json.encodeToString(map)
        }
    }

    suspend fun resetPerAppScrollThresholds(packageName: String) {
        context.settingsDataStore.edit { prefs ->
            val deb = decodeMap<Long>(prefs[KEY_DEBOUNCE_MAP]).toMutableMap().apply { remove(packageName) }
            val dy = decodeMap<Int>(prefs[KEY_MIN_DY_MAP]).toMutableMap().apply { remove(packageName) }
            val unk = decodeMap<Boolean>(prefs[KEY_ALLOW_UNKNOWN_MAP]).toMutableMap().apply { remove(packageName) }
            prefs[KEY_DEBOUNCE_MAP] = json.encodeToString(deb)
            prefs[KEY_MIN_DY_MAP] = json.encodeToString(dy)
            prefs[KEY_ALLOW_UNKNOWN_MAP] = json.encodeToString(unk)
        }
    }

    suspend fun setPerAppCountingMode(packageName: String, mode: CountingMode) {
        context.settingsDataStore.edit { prefs ->
            val map = decodeMap<String>(prefs[KEY_COUNTING_MODE_MAP]).toMutableMap()
            map[packageName] = mode.name
            prefs[KEY_COUNTING_MODE_MAP] = json.encodeToString(map)
        }
    }

    suspend fun setPerAppReliability(packageName: String, reliability: ScrollReliability) {
        context.settingsDataStore.edit { prefs ->
            val map = decodeMap<String>(prefs[KEY_RELIABILITY_MAP]).toMutableMap()
            map[packageName] = reliability.name
            prefs[KEY_RELIABILITY_MAP] = json.encodeToString(map)
        }
    }

    suspend fun setLockExtensionGrant(packageName: String, grant: LockExtensionGrant?) {
        context.settingsDataStore.edit { prefs ->
            val map = decodeMap<LockExtensionGrant>(prefs[KEY_LOCK_EXTENSIONS_MAP]).toMutableMap()
            if (grant == null) {
                map.remove(packageName)
            } else {
                map[packageName] = grant
            }
            prefs[KEY_LOCK_EXTENSIONS_MAP] = json.encodeToString(map)
        }
    }

    suspend fun clearAllLockExtensions() {
        context.settingsDataStore.edit { prefs ->
            prefs.remove(KEY_LOCK_EXTENSIONS_MAP)
        }
    }

    suspend fun setSkipObserveBaseline(skip: Boolean) {
        context.settingsDataStore.edit { it[KEY_SKIP_OBSERVE] = skip }
    }

    suspend fun addSentWarningKeys(newKeys: Collection<String>, activeDate: String) {
        if (newKeys.isEmpty()) return
        context.settingsDataStore.edit { prefs ->
            val existing = (prefs[KEY_SENT_WARNINGS] ?: emptySet())
                .filter { it.startsWith("$activeDate|") }
                .toMutableSet()
            existing.addAll(newKeys)
            prefs[KEY_SENT_WARNINGS] = existing
        }
    }

    suspend fun consumeOneTimeUsageSanitizationV1(): Boolean {
        var shouldRun = false
        context.settingsDataStore.edit { prefs ->
            val alreadyDone = prefs[KEY_USAGE_TOTALS_SANITIZED_V2] ?: false
            if (!alreadyDone) {
                shouldRun = true
                prefs[KEY_USAGE_TOTALS_SANITIZED_V2] = true
                prefs[KEY_USAGE_TOTALS_SANITIZED_V1] = true
                prefs.remove(KEY_SENT_WARNINGS)
                prefs.remove(KEY_LOCK_EXTENSIONS_MAP)
            }
        }
        return shouldRun
    }

    @androidx.annotation.VisibleForTesting
    suspend fun resetUsageSanitizationFlagForTest() {
        context.settingsDataStore.edit { prefs ->
            prefs.remove(KEY_USAGE_TOTALS_SANITIZED_V1)
            prefs.remove(KEY_USAGE_TOTALS_SANITIZED_V2)
        }
    }

    @androidx.annotation.VisibleForTesting
    suspend fun resetDefaultAppsSeedFlagForTest() {
        context.settingsDataStore.edit { prefs ->
            prefs.remove(KEY_DEFAULT_APPS_SEEDED)
        }
    }

    suspend fun consumeDefaultAppsSeedNeeded(): Boolean {
        var shouldSeed = false
        context.settingsDataStore.edit { prefs ->
            if (prefs[KEY_DEFAULT_APPS_SEEDED] != true) {
                shouldSeed = true
                prefs[KEY_DEFAULT_APPS_SEEDED] = true
            }
        }
        return shouldSeed
    }

    suspend fun recordNotification(entry: AppNotificationEntry) {
        context.settingsDataStore.edit { prefs ->
            val current = decodeNotificationList(prefs[KEY_NOTIFICATION_FEED])
                .filterNot { it.id == entry.id }
            val updated = (listOf(entry) + current)
                .sortedByDescending { it.timestampMs }
                .take(MAX_NOTIFICATION_FEED_SIZE)
            prefs[KEY_NOTIFICATION_FEED] = json.encodeToString(updated)
        }
    }

    suspend fun dismissNotification(idPrefix: String) {
        context.settingsDataStore.edit { prefs ->
            val updated = decodeNotificationList(prefs[KEY_NOTIFICATION_FEED])
                .filterNot { it.id.startsWith(idPrefix) }
            prefs[KEY_NOTIFICATION_FEED] = json.encodeToString(updated)
        }
    }

    suspend fun clearNotifications() {
        context.settingsDataStore.edit { prefs ->
            prefs.remove(KEY_NOTIFICATION_FEED)
        }
    }

    suspend fun clearAllUserStatsPreferences() {
        context.settingsDataStore.edit { prefs ->
            prefs.remove(KEY_SENT_WARNINGS)
            prefs.remove(KEY_SKIP_OBSERVE)
            prefs.remove(KEY_RELIABILITY_MAP)
            prefs.remove(KEY_LOCK_EXTENSIONS_MAP)
            prefs.remove(KEY_DEFAULT_APPS_SEEDED)
            prefs.remove(KEY_NOTIFICATION_FEED)
        }
    }

    private fun parseThresholds(raw: String?): List<Int> {
        if (raw.isNullOrBlank()) return AppSettings.DEFAULT_WARNING_THRESHOLDS
        return raw.split(',').mapNotNull { it.trim().toIntOrNull() }.ifEmpty { AppSettings.DEFAULT_WARNING_THRESHOLDS }
    }

    private inline fun <reified V> decodeMap(raw: String?): Map<String, V> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching { json.decodeFromString<Map<String, V>>(raw) }.getOrDefault(emptyMap())
    }

    private fun decodeNotificationList(raw: String?): List<AppNotificationEntry> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<AppNotificationEntry>>(raw) }.getOrDefault(emptyList())
    }

    companion object {
        private val KEY_UNLOCK_DURATION_MIN = intPreferencesKey("unlock_duration_min")
        private val KEY_BREAK_REMINDER_MIN = intPreferencesKey("break_reminder_min")
        private val KEY_BREAK_GAP_SECONDS = intPreferencesKey("break_gap_seconds")
        private val KEY_BREAK_SNOOZE_MIN = intPreferencesKey("break_snooze_min")
        private val KEY_WARNING_THRESHOLDS = stringPreferencesKey("warning_thresholds")
        private val KEY_DEBOUNCE_MAP = stringPreferencesKey("debounce_map")
        private val KEY_MIN_DY_MAP = stringPreferencesKey("min_dy_map")
        private val KEY_ALLOW_UNKNOWN_MAP = stringPreferencesKey("allow_unknown_map")
        private val KEY_COUNTING_MODE_MAP = stringPreferencesKey("counting_mode_map")
        private val KEY_RELIABILITY_MAP = stringPreferencesKey("reliability_map")
        private val KEY_LOCK_EXTENSIONS_MAP = stringPreferencesKey("lock_extensions_map")
        private val KEY_SKIP_OBSERVE = booleanPreferencesKey("skip_observe_baseline")
        private val KEY_INSTALL_TS_MS = longPreferencesKey("install_ts_ms")
        private val KEY_INSTALL_DATE_KEY = stringPreferencesKey("install_date_key")
        private val KEY_ONBOARDING_DONE = booleanPreferencesKey("onboarding_done")
        private val KEY_FLOATING_SHORTCUT_ENABLED = booleanPreferencesKey("floating_shortcut_enabled")
        private val KEY_SENT_WARNINGS = stringSetPreferencesKey("sent_warnings")
        private val KEY_USAGE_TOTALS_SANITIZED_V1 = booleanPreferencesKey("usage_totals_sanitized_v1")
        private val KEY_USAGE_TOTALS_SANITIZED_V2 = booleanPreferencesKey("usage_totals_sanitized_v2")
        private val KEY_DEFAULT_APPS_SEEDED = booleanPreferencesKey("default_apps_seeded")
        private val KEY_NOTIFICATION_FEED = stringPreferencesKey("notification_feed")
        private const val KEY_IS_ONBOARDING_COMPLETE = "isOnboardingComplete"
        private const val MAX_NOTIFICATION_FEED_SIZE = 20
    }
}
