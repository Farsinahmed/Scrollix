package com.scrollix.app

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.lifecycleScope
import com.scrollix.app.overlay.MainActivityForegroundTracker
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.scrollix.app.overlay.FocusOverlayController
import com.scrollix.app.tracking.TrackingEngine
import com.scrollix.app.ui.components.ScrollixSplashView
import com.scrollix.app.ui.dashboard.DashboardScreen
import com.scrollix.app.ui.limits.AppLimitsScreen
import com.scrollix.app.ui.notifications.NotificationsScreen
import com.scrollix.app.ui.onboarding.OnboardingScreen
import com.scrollix.app.ui.report.WeeklyReportScreen
import com.scrollix.app.ui.settings.SettingsScreen
import com.scrollix.app.ui.theme.ScrollixTheme
import com.scrollix.app.ui.unlock.UnlockScreen
import com.scrollix.app.ui.unlock.UnlockViewModel
import com.scrollix.app.worker.WorkScheduler
import com.scrollix.core.data.datastore.SettingsDataStore
import com.scrollix.core.data.export.DataExportManager
import com.scrollix.core.data.repository.MaintenanceRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.inject.Inject

private object Routes {
    const val ONBOARDING = "onboarding"
    const val DASHBOARD = "dashboard"
    const val NOTIFICATIONS = "notifications"
    const val LIMITS = "limits"
    const val REPORT = "report"
    const val SETTINGS = "settings"
    const val UNLOCK = "unlock"
}

@AndroidEntryPoint
class MainActivity : FragmentActivity() {

    @Inject
    lateinit var settingsDataStore: SettingsDataStore

    @Inject
    lateinit var maintenanceRepository: MaintenanceRepository

    @Inject
    lateinit var dataExportManager: DataExportManager

    @Inject
    lateinit var workScheduler: WorkScheduler

    @Inject
    lateinit var trackingEngine: TrackingEngine

    private var pendingUnlockNonce by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dataExportManager.cleanupTempExports()
        workScheduler.scheduleAll(this)
        lifecycleScope.launch {
            runCatching { trackingEngine.sanitizeStoredUsageTotalsIfNeeded() }
            runCatching { maintenanceRepository.runMaintenance() }
        }
        pendingUnlockNonce = intent?.getStringExtra(FocusOverlayController.EXTRA_UNLOCK_NONCE)

        setContent {
            ScrollixTheme {
                val syncOnboardingDone = remember { settingsDataStore.isOnboardingCompleteSync() }
                var showSplash by remember { mutableStateOf(pendingUnlockNonce.isNullOrBlank()) }
                LaunchedEffect(Unit) {
                    if (showSplash) {
                        delay(550L)
                        showSplash = false
                    }
                }
                val settings by settingsDataStore.settings.collectAsState(initial = null)
                val resolvedOnboardingDone = if (syncOnboardingDone) {
                    true
                } else {
                    settings?.onboardingCompleted
                }
                if (showSplash || resolvedOnboardingDone == null) {
                    ScrollixSplashView()
                } else {
                    ScrollixAppRoot(
                        onboardingCompleted = resolvedOnboardingDone,
                        unlockNonce = pendingUnlockNonce,
                        onConsumeUnlockNonce = { pendingUnlockNonce = null },
                        onLaunchUnlockedApp = { pkg ->
                            val launch = packageManager.getLaunchIntentForPackage(pkg)
                                ?.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                            finish()
                            if (launch != null) startActivity(launch)
                        },
                        onGoHome = {
                            finish()
                            val home = Intent(Intent.ACTION_MAIN).apply {
                                addCategory(Intent.CATEGORY_HOME)
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            startActivity(home)
                        },
                    )
                }
            }
        }
        findViewById<View>(android.R.id.content)?.filterTouchesWhenObscured = true
    }

    override fun onStart() {
        super.onStart()
        MainActivityForegroundTracker.setForeground(true)
        trackingEngine.onMainActivityForeground()
    }

    override fun onStop() {
        MainActivityForegroundTracker.setForeground(false)
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val nonce = intent.getStringExtra(FocusOverlayController.EXTRA_UNLOCK_NONCE)
        if (!nonce.isNullOrBlank()) {
            pendingUnlockNonce = nonce
        }
    }
}

@Composable
private fun ScrollixAppRoot(
    onboardingCompleted: Boolean,
    unlockNonce: String?,
    onConsumeUnlockNonce: () -> Unit,
    onLaunchUnlockedApp: (String) -> Unit,
    onGoHome: () -> Unit,
) {
    val navController = rememberNavController()
    val unlockViewModel: UnlockViewModel = hiltViewModel()

    val startDest = remember { if (onboardingCompleted) Routes.DASHBOARD else Routes.ONBOARDING }

    val currentRoute = navController.currentBackStackEntryAsState().value?.destination?.route
    val showBottomBar = currentRoute in setOf(Routes.DASHBOARD, Routes.LIMITS, Routes.REPORT, Routes.SETTINGS)

    LaunchedEffect(unlockNonce) {
        if (!unlockNonce.isNullOrBlank()) {
            val valid = unlockViewModel.beginSession(unlockNonce)
            onConsumeUnlockNonce()
            if (valid && currentRoute != Routes.UNLOCK) {
                navController.navigate(Routes.UNLOCK) {
                    launchSingleTop = true
                }
            }
        }
    }

    Scaffold(
        bottomBar = {
            if (showBottomBar) {
                NavigationBar {
                    val items = listOf(
                        Triple(Routes.DASHBOARD, "Dashboard", Icons.Default.Dashboard),
                        Triple(Routes.LIMITS, "Limits", Icons.Default.Timer),
                        Triple(Routes.REPORT, "Report", Icons.Default.BarChart),
                        Triple(Routes.SETTINGS, "Settings", Icons.Default.Settings),
                    )
                    items.forEach { (route, label, icon) ->
                        NavigationBarItem(
                            selected = currentRoute == route,
                            onClick = {
                                navController.navigate(route) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(icon, contentDescription = label) },
                            label = { Text(label) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = startDest,
            modifier = Modifier.padding(padding),
        ) {
            composable(Routes.ONBOARDING) {
                OnboardingScreen(
                    onFinished = {
                        navController.navigate(Routes.DASHBOARD) {
                            popUpTo(Routes.ONBOARDING) { inclusive = true }
                            launchSingleTop = true
                        }
                    },
                )
            }
            composable(Routes.DASHBOARD) {
                DashboardScreen(
                    onOpenUnlockWithNonce = { nonce ->
                        if (unlockViewModel.beginSession(nonce)) {
                            navController.navigate(Routes.UNLOCK) { launchSingleTop = true }
                        }
                    },
                    onOpenSettings = {
                        navController.navigate(Routes.SETTINGS) { launchSingleTop = true }
                    },
                    onOpenNotifications = {
                        navController.navigate(Routes.NOTIFICATIONS) { launchSingleTop = true }
                    },
                )
            }
            composable(Routes.NOTIFICATIONS) {
                NotificationsScreen(
                    onBack = { navController.popBackStack() },
                )
            }
            composable(Routes.LIMITS) { AppLimitsScreen() }
            composable(Routes.REPORT) { WeeklyReportScreen() }
            composable(Routes.SETTINGS) { SettingsScreen() }
            composable(Routes.UNLOCK) {
                UnlockScreen(
                    viewModel = unlockViewModel,
                    onCancelToHome = {
                        navController.popBackStack()
                        onGoHome()
                    },
                    onUnlockedLaunchApp = { pkg ->
                        navController.popBackStack()
                        onLaunchUnlockedApp(pkg)
                    },
                )
            }
        }
    }
}
