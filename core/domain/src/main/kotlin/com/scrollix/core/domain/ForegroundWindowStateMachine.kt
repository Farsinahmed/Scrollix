package com.scrollix.core.domain

import com.scrollix.core.model.AppCatalog
import com.scrollix.core.model.BootstrapHint
import com.scrollix.core.model.NeutralWindowConfig

/**
 * Pure foreground state machine handling UNKNOWN bootstrap, neutral windows, and 600ms exit confirmation.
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
    )

    var state: State = State.Unknown
        private set

    private var pendingExitPackage: String? = null
    private var pendingExitDeadlineElapsed: Long = Long.MAX_VALUE

    fun enterUnknown(): TransitionResult {
        val previousSupported = currentSupportedPackage()
        state = State.Unknown
        clearPendingExit()
        return TransitionResult(
            state = state,
            scrollEventsEnabled = true,
            activeSupportedPackage = null,
            endedSupportedPackage = previousSupported,
        )
    }

    fun applyBootstrapHint(hint: BootstrapHint): TransitionResult {
        if (state != State.Unknown) {
            return currentSnapshot()
        }
        return when (hint) {
            is BootstrapHint.Supported -> {
                state = State.Known(hint.packageName)
                clearPendingExit()
                TransitionResult(
                    state = state,
                    scrollEventsEnabled = true,
                    activeSupportedPackage = hint.packageName,
                    resolvedFromUnknown = true,
                )
            }
            BootstrapHint.OtherApp -> {
                state = State.Known(OTHER_APP_SENTINEL)
                clearPendingExit()
                TransitionResult(
                    state = state,
                    scrollEventsEnabled = false,
                    activeSupportedPackage = null,
                    resolvedFromUnknown = true,
                )
            }
            BootstrapHint.None -> currentSnapshot()
        }
    }

    fun onWindowStateChanged(
        packageName: String,
        activeImePackage: String?,
        nowElapsed: Long,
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
        if (AppCatalog.isSupported(packageName)) {
            val prevSupported = (current as? State.Known)?.packageName?.takeIf { AppCatalog.isSupported(it) }
            val ended = if (prevSupported != null && prevSupported != packageName) prevSupported else null
            state = State.Known(packageName)
            clearPendingExit()
            return TransitionResult(
                state = state,
                scrollEventsEnabled = true,
                activeSupportedPackage = packageName,
                endedSupportedPackage = ended,
                resolvedFromUnknown = current == State.Unknown,
            )
        }

        // Non-neutral unsupported package:
        return when (current) {
            State.Unknown -> {
                state = State.Known(packageName)
                clearPendingExit()
                TransitionResult(
                    state = state,
                    scrollEventsEnabled = false,
                    activeSupportedPackage = null,
                    resolvedFromUnknown = true,
                )
            }
            is State.Known -> {
                if (AppCatalog.isSupported(current.packageName)) {
                    // Delay ending session by 600 ms so short-lived popups do not break tracking.
                    pendingExitPackage = packageName
                    pendingExitDeadlineElapsed = nowElapsed + EXIT_CONFIRMATION_DELAY_MS
                    TransitionResult(
                        state = state,
                        scrollEventsEnabled = true,
                        activeSupportedPackage = current.packageName,
                    )
                } else {
                    state = State.Known(packageName)
                    clearPendingExit()
                    TransitionResult(
                        state = state,
                        scrollEventsEnabled = false,
                        activeSupportedPackage = null,
                    )
                }
            }
        }
    }

    fun onTick(nowElapsed: Long): TransitionResult {
        val pendingPkg = pendingExitPackage ?: return currentSnapshot()
        if (nowElapsed < pendingExitDeadlineElapsed) {
            return currentSnapshot()
        }
        val ended = currentSupportedPackage()
        state = State.Known(pendingPkg)
        clearPendingExit()
        return TransitionResult(
            state = state,
            scrollEventsEnabled = false,
            activeSupportedPackage = null,
            endedSupportedPackage = ended,
        )
    }

    fun onScrollEventPackage(packageName: String): TransitionResult {
        val current = state
        return if (current == State.Unknown) {
            state = State.Known(packageName)
            clearPendingExit()
            val supported = AppCatalog.isSupported(packageName)
            TransitionResult(
                state = state,
                scrollEventsEnabled = supported,
                activeSupportedPackage = if (supported) packageName else null,
                resolvedFromUnknown = true,
                countThisScroll = supported,
            )
        } else {
            val active = (current as State.Known).packageName
            val match = AppCatalog.isSupported(packageName) && active == packageName
            if (match) {
                clearPendingExit()
            }
            TransitionResult(
                state = state,
                scrollEventsEnabled = AppCatalog.isSupported(active),
                activeSupportedPackage = active.takeIf { AppCatalog.isSupported(it) },
                countThisScroll = match,
            )
        }
    }

    fun onScreenOff(): TransitionResult {
        val ended = currentSupportedPackage()
        state = State.Unknown
        clearPendingExit()
        return TransitionResult(
            state = state,
            scrollEventsEnabled = false,
            activeSupportedPackage = null,
            endedSupportedPackage = ended,
        )
    }

    fun hasPendingExit(): Boolean = pendingExitPackage != null

    fun currentSupportedPackage(): String? =
        (state as? State.Known)?.packageName?.takeIf { AppCatalog.isSupported(it) }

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
        )
    }

    companion object {
        const val EXIT_CONFIRMATION_DELAY_MS = 600L
        const val OTHER_APP_SENTINEL = "__scrollix_other_app__"
    }
}
