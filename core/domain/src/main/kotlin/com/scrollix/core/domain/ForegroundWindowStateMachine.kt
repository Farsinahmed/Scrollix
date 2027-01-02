package com.scrollix.core.domain

import com.scrollix.core.model.AppCatalog
import com.scrollix.core.model.BootstrapHint
import com.scrollix.core.model.NeutralWindowConfig
import com.scrollix.core.model.WebBrowserCatalog

/**
 * Pure foreground state machine handling UNKNOWN bootstrap, neutral windows, browser web targets, and 600ms exit confirmation.
 */
class ForegroundWindowStateMachine {

    sealed interface State {
        data object Unknown : State
        data class Known(val packageName: String) : State
    }

    data class TransitionResult(
        val state: State,
        val scrollEventsEnabled: Boolean,
        val activeSupportedPackage: String?,
        val endedSupportedPackage: String? = null,
        val resolvedFromUnknown: Boolean = false,
        val countThisScroll: Boolean = false,
        val browserContentEventsEnabled: Boolean = false,
    )

    @Volatile
    private var trackedPackages: Set<String> = AppCatalog.supportedPackages

    var state: State = State.Unknown
        private set

    fun updateTrackedPackages(packages: Set<String>) {
        trackedPackages = packages
    }

    private fun isTracked(packageName: String?): Boolean =
        packageName != null && packageName in trackedPackages

    var activeBrowserPackage: String? = null
        private set

    private var activeWebSourceBrowser: String? = null
    private var pendingExitPackage: String? = null
    private var pendingExitDeadlineElapsed: Long = Long.MAX_VALUE

    fun enterUnknown(): TransitionResult {
        val previousSupported = currentSupportedPackage()
        state = State.Unknown
        activeBrowserPackage = null
        activeWebSourceBrowser = null
        clearPendingExit()
        return TransitionResult(
            state = state,
            scrollEventsEnabled = true,
            activeSupportedPackage = null,
            endedSupportedPackage = previousSupported,
            browserContentEventsEnabled = false,
        )
    }

    fun applyBootstrapHint(hint: BootstrapHint): TransitionResult {
        if (state != State.Unknown) {
            return currentSnapshot()
        }
        return when (hint) {
            is BootstrapHint.Supported -> {
                state = State.Known(hint.packageName)
                activeBrowserPackage = null
                activeWebSourceBrowser = null
                clearPendingExit()
                TransitionResult(
                    state = state,
                    scrollEventsEnabled = true,
                    activeSupportedPackage = hint.packageName,
                    resolvedFromUnknown = true,
                    browserContentEventsEnabled = false,
                )
            }
            BootstrapHint.OtherApp -> {
                state = State.Known(OTHER_APP_SENTINEL)
                activeBrowserPackage = null
                activeWebSourceBrowser = null
                clearPendingExit()
                TransitionResult(
                    state = state,
                    scrollEventsEnabled = false,
                    activeSupportedPackage = null,
                    resolvedFromUnknown = true,
                    browserContentEventsEnabled = false,
                )
            }
            BootstrapHint.None -> currentSnapshot()
        }
    }

    fun onWindowStateChanged(
        packageName: String,
        activeImePackage: String?,
        nowElapsed: Long,
        resolvedWebTargetPackage: String? = null,
    ): TransitionResult {
        if (NeutralWindowConfig.isNeutralPackage(packageName, activeImePackage)) {
            if (state == State.Unknown) {
                return currentSnapshot()
            }
            // Cancel any pending exit confirmation if a neutral event arrives within 600ms.
            clearPendingExit()
            return currentSnapshot()
        }

        val current = state
        val isBrowser = WebBrowserCatalog.isBrowser(packageName)
        if (isBrowser) {
            activeBrowserPackage = packageName
        }

        val effectiveSupported = when {
            isTracked(packageName) -> {
                activeBrowserPackage = null
                activeWebSourceBrowser = null
                packageName
            }
            isBrowser && resolvedWebTargetPackage != null && isTracked(resolvedWebTargetPackage) -> {
                activeWebSourceBrowser = packageName
                resolvedWebTargetPackage
            }
            else -> null
        }

        if (effectiveSupported != null) {
            val prevSupported = (current as? State.Known)?.packageName?.takeIf { isTracked(it) }
            val ended = if (prevSupported != null && prevSupported != effectiveSupported) prevSupported else null
            state = State.Known(effectiveSupported)
            clearPendingExit()
            return TransitionResult(
                state = state,
                scrollEventsEnabled = true,
                activeSupportedPackage = effectiveSupported,
                endedSupportedPackage = ended,
                resolvedFromUnknown = current == State.Unknown,
                browserContentEventsEnabled = activeBrowserPackage != null,
            )
        }

        // Non-neutral unsupported package (including browser on a non-tracked website):
        if (!isBrowser) {
            activeBrowserPackage = null
        }
        return when (current) {
            State.Unknown -> {
                state = State.Known(packageName)
                activeWebSourceBrowser = null
                clearPendingExit()
                TransitionResult(
                    state = state,
                    scrollEventsEnabled = false,
                    activeSupportedPackage = null,
                    resolvedFromUnknown = true,
                    browserContentEventsEnabled = activeBrowserPackage != null,
                )
            }
            is State.Known -> {
                if (isTracked(current.packageName)) {
                    // Delay ending session by 600 ms so short-lived popups do not break tracking.
                    pendingExitPackage = packageName
                    pendingExitDeadlineElapsed = nowElapsed + EXIT_CONFIRMATION_DELAY_MS
                    TransitionResult(
                        state = state,
                        scrollEventsEnabled = true,
                        activeSupportedPackage = current.packageName,
                        browserContentEventsEnabled = activeBrowserPackage != null,
                    )
                } else {
                    state = State.Known(packageName)
                    activeWebSourceBrowser = null
                    clearPendingExit()
                    TransitionResult(
                        state = state,
                        scrollEventsEnabled = false,
                        activeSupportedPackage = null,
                        browserContentEventsEnabled = activeBrowserPackage != null,
                    )
                }
            }
        }
    }

    fun onBrowserUrlTargetChanged(
        browserPackage: String,
        targetSupportedPackage: String?,
    ): TransitionResult {
        if (!WebBrowserCatalog.isBrowser(browserPackage)) return currentSnapshot()
        activeBrowserPackage = browserPackage

        val validTarget = targetSupportedPackage?.takeIf { isTracked(it) }
        val prevSupported = currentSupportedPackage()
        if (validTarget == null) {
            if (activeWebSourceBrowser != browserPackage || prevSupported == null) {
                if (state == State.Unknown) {
                    state = State.Known(browserPackage)
                }
                return currentSnapshot()
            }
            state = State.Known(browserPackage)
            activeWebSourceBrowser = null
            clearPendingExit()
            return TransitionResult(
                state = state,
                scrollEventsEnabled = false,
                activeSupportedPackage = null,
                endedSupportedPackage = prevSupported,
                browserContentEventsEnabled = true,
            )
        }

        if (prevSupported == validTarget && activeWebSourceBrowser == browserPackage) {
            clearPendingExit()
            return currentSnapshot()
        }

        val ended = if (prevSupported != null && prevSupported != validTarget) prevSupported else null
        state = State.Known(validTarget)
        activeWebSourceBrowser = browserPackage
        clearPendingExit()
        return TransitionResult(
            state = state,
            scrollEventsEnabled = true,
            activeSupportedPackage = validTarget,
            endedSupportedPackage = ended,
            resolvedFromUnknown = false,
            browserContentEventsEnabled = true,
        )
    }

    fun resolveAttributedPackage(rawPackage: String): String =
        if (activeWebSourceBrowser != null && rawPackage == activeWebSourceBrowser) {
            currentSupportedPackage() ?: rawPackage
        } else {
            rawPackage
        }

    fun onTick(nowElapsed: Long): TransitionResult {
        val pendingPkg = pendingExitPackage ?: return currentSnapshot()
        if (nowElapsed < pendingExitDeadlineElapsed) {
            return currentSnapshot()
        }
        val ended = currentSupportedPackage()
        state = State.Known(pendingPkg)
        if (!WebBrowserCatalog.isBrowser(pendingPkg)) {
            activeBrowserPackage = null
        }
        activeWebSourceBrowser = null
        clearPendingExit()
        return TransitionResult(
            state = state,
            scrollEventsEnabled = false,
            activeSupportedPackage = null,
            endedSupportedPackage = ended,
            browserContentEventsEnabled = activeBrowserPackage != null,
        )
    }

    fun onScrollEventPackage(packageName: String): TransitionResult {
        val attributed = resolveAttributedPackage(packageName)
        val current = state
        return if (current == State.Unknown) {
            state = State.Known(attributed)
            clearPendingExit()
            val supported = isTracked(attributed)
            TransitionResult(
                state = state,
                scrollEventsEnabled = supported,
                activeSupportedPackage = if (supported) attributed else null,
                resolvedFromUnknown = true,
                countThisScroll = supported,
                browserContentEventsEnabled = activeBrowserPackage != null,
            )
        } else {
            val active = (current as State.Known).packageName
            val match = isTracked(attributed) && active == attributed
            if (match) {
                clearPendingExit()
            }
            TransitionResult(
                state = state,
                scrollEventsEnabled = isTracked(active),
                activeSupportedPackage = active.takeIf { isTracked(it) },
                countThisScroll = match,
                browserContentEventsEnabled = activeBrowserPackage != null,
            )
        }
    }

    fun onScreenOff(): TransitionResult {
        val ended = currentSupportedPackage()
        state = State.Unknown
        activeBrowserPackage = null
        activeWebSourceBrowser = null
        clearPendingExit()
        return TransitionResult(
            state = state,
            scrollEventsEnabled = false,
            activeSupportedPackage = null,
            endedSupportedPackage = ended,
            browserContentEventsEnabled = false,
        )
    }

    fun hasPendingExit(): Boolean = pendingExitPackage != null

    fun cancelPendingExitForActiveWindow(expectedSupportedPackage: String) {
        if (currentSupportedPackage() == expectedSupportedPackage) {
            clearPendingExit()
        }
    }

    fun currentSupportedPackage(): String? =
        (state as? State.Known)?.packageName?.takeIf { isTracked(it) }

    private fun clearPendingExit() {
        pendingExitPackage = null
        pendingExitDeadlineElapsed = Long.MAX_VALUE
    }

    private fun currentSnapshot(): TransitionResult {
        val activeSupported = currentSupportedPackage()
        return TransitionResult(
            state = state,
            scrollEventsEnabled = state == State.Unknown || activeSupported != null,
            activeSupportedPackage = activeSupported,
            browserContentEventsEnabled = activeBrowserPackage != null,
        )
    }

    companion object {
        const val EXIT_CONFIRMATION_DELAY_MS = 600L
        const val OTHER_APP_SENTINEL = "__scrollix_other_app__"
    }
}
