package com.cwoc.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.navigation.compose.rememberNavController
import com.cwoc.app.data.local.dao.SyncMetadataDao
import com.cwoc.app.data.repository.AuthEvent
import com.cwoc.app.data.repository.AuthRepository
import com.cwoc.app.data.repository.ChitRepository
import com.cwoc.app.data.sync.NetworkFallbackState
import com.cwoc.app.data.sync.SyncEngine
import com.cwoc.app.data.sync.SyncForegroundService
import com.cwoc.app.data.sync.SyncPushEngine
import com.cwoc.app.data.sync.SyncWorker
import com.cwoc.app.data.repository.SettingsRepository
import com.cwoc.app.ui.components.FallbackBanner
import com.cwoc.app.ui.components.NewChitFab
import com.cwoc.app.ui.components.ProfileMenu
import com.cwoc.app.ui.components.ClockModal
import com.cwoc.app.ui.components.CalculatorSheet
import com.cwoc.app.ui.navigation.CCaptnTab
import com.cwoc.app.ui.navigation.FilterPanel

import com.cwoc.app.ui.navigation.CwocNavGraph
import com.cwoc.app.ui.navigation.RightEdgeSwipeDetector
import com.cwoc.app.ui.navigation.Screen
import com.cwoc.app.ui.navigation.SidebarContent
import com.cwoc.app.ui.navigation.ViewsPanel
import com.cwoc.app.ui.navigation.getOrderedVisibleTabs
import com.cwoc.app.ui.theme.CwocTheme
import com.cwoc.app.ui.theme.ParchmentBackground
import com.cwoc.app.ui.theme.CwocHeaderBg
import com.cwoc.app.ui.viewmodel.EmailBadgeViewModel
import com.cwoc.app.ui.viewmodel.FilterSortViewModel
import com.cwoc.app.ui.viewmodel.NotificationBadgeViewModel
import com.cwoc.app.ui.viewmodel.ProfileMenuViewModel
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import okhttp3.OkHttpClient

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    companion object {
        private const val REQUEST_CODE_NOTIFICATIONS = 1001
    }

    @Inject
    lateinit var authRepository: AuthRepository

    @Inject
    lateinit var chitRepository: ChitRepository

    @Inject
    lateinit var settingsRepository: SettingsRepository

    @Inject
    lateinit var syncEngine: SyncEngine

    @Inject
    lateinit var syncMetadataDao: SyncMetadataDao

    @Inject
    lateinit var contactRepository: com.cwoc.app.data.repository.ContactRepository

    @Inject
    lateinit var standaloneAlertRepository: com.cwoc.app.data.repository.StandaloneAlertRepository

    @Inject
    lateinit var syncPushEngine: SyncPushEngine

    @Inject
    lateinit var okHttpClient: OkHttpClient

    @Inject
    lateinit var networkFallbackState: NetworkFallbackState

    @Inject
    lateinit var weatherRepository: com.cwoc.app.data.repository.WeatherRepository

    private val filterSortViewModel: FilterSortViewModel by viewModels()
    private val notificationBadgeViewModel: NotificationBadgeViewModel by viewModels()
    private val emailBadgeViewModel: EmailBadgeViewModel by viewModels()
    private val profileMenuViewModel: ProfileMenuViewModel by viewModels()

    private val sidebarStateViewModel: com.cwoc.app.ui.viewmodel.SidebarStateViewModel by viewModels()

    // StateFlow to communicate new intents (from notification taps) to the Compose layer
    private val _navigateToFlow = MutableStateFlow<String?>(null)
    val navigateToFlow = _navigateToFlow.asStateFlow()

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // Tapping a ringing alarm/timer notification silences it (sound library)
        intent.getStringExtra("stop_sound_key")?.let {
            intent.removeExtra("stop_sound_key")
            com.cwoc.app.notification.AlarmSoundPlayer.stop(this, it)
        }
        val navigateTo = intent.getStringExtra("navigate_to")
        if (navigateTo != null) {
            intent.removeExtra("navigate_to")
            _navigateToFlow.value = navigateTo
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // Saved-state size: a bundle near the ~1 MB binder limit can fail to save,
        // which would lose the navigation back stack on rotation
        val sizeBytes = try {
            val parcel = android.os.Parcel.obtain()
            try {
                parcel.writeBundle(outState)
                parcel.dataSize()
            } finally {
                parcel.recycle()
            }
        } catch (e: Exception) {
            android.util.Log.e("CWOC_ROTATE", "Couldn't measure saved state: ${e.message}", e)
            -1
        }
        rotateDiag(syncEngine, "onSaveInstanceState: size=${sizeBytes}B keys=${outState.keySet()}")
    }

    override fun onDestroy() {
        rotateDiag(syncEngine, "onDestroy: isChangingConfigurations=$isChangingConfigurations isFinishing=$isFinishing")
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        rotateDiag(
            syncEngine,
            "onCreate: savedInstanceState=${if (savedInstanceState == null) "null (fresh launch)" else "present keys=${savedInstanceState.keySet()}"}, " +
                "orientation=${resources.configuration.orientation}, " +
                "intent navigate_to=${intent?.getStringExtra("navigate_to")}, " +
                "isAuthenticated=${authRepository.isAuthenticated()}"
        )

        // Request POST_NOTIFICATIONS permission on Android 13+ (API 33+)
        // Without this, notifications are denied by default and will never appear.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    this, Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    REQUEST_CODE_NOTIFICATIONS
                )
            }
        }

        setContent {
            CwocApp(
                authRepository = authRepository,
                filterSortViewModel = filterSortViewModel,
                notificationBadgeViewModel = notificationBadgeViewModel,
                emailBadgeViewModel = emailBadgeViewModel,
                profileMenuViewModel = profileMenuViewModel,
                chitRepository = chitRepository,
                settingsRepository = settingsRepository,
                sidebarStateViewModel = sidebarStateViewModel,
                syncEngine = syncEngine,
                syncMetadataDao = syncMetadataDao,
                contactRepository = contactRepository,
                standaloneAlertRepository = standaloneAlertRepository,
                syncPushEngine = syncPushEngine,
                okHttpClient = okHttpClient,
                networkFallbackState = networkFallbackState,
                weatherRepository = weatherRepository,
                navigateToFlow = navigateToFlow,
                onNavigateConsumed = { _navigateToFlow.value = null }
            )
        }

        // Emit initial navigate_to from the launching intent (cold start from notification/widget).
        // Only on a fresh launch: on rotation Android recreates the activity with the
        // original intent (removeExtra below isn't kept), which re-navigated the user.
        if (savedInstanceState == null) {
            intent?.getStringExtra("stop_sound_key")?.let {
                intent?.removeExtra("stop_sound_key")
                com.cwoc.app.notification.AlarmSoundPlayer.stop(this, it)
            }
        }
        val initialNavigateTo = if (savedInstanceState == null) intent?.getStringExtra("navigate_to") else null
        if (initialNavigateTo != null) {
            intent?.removeExtra("navigate_to")
            _navigateToFlow.value = initialNavigateTo
        }
    }
}

// ── Rotation diagnostics ─────────────────────────────────────────────────
// Rotating resets navigation to the default view. These [ROTATE] lines go to
// logcat and the server client log (/api/client-log, fetched by fetch-logs.sh)
// so the reset can be traced: activity recreation, saved-state size, which of
// the three NavHost call sites is active, every route change, and the
// landing-view / navigate_to decisions. Keep until told to remove.
private val rotateDiagScope = kotlinx.coroutines.CoroutineScope(
    kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO
)

private fun rotateDiag(syncEngine: SyncEngine, message: String) {
    android.util.Log.d("CWOC_ROTATE", message)
    rotateDiagScope.launch { syncEngine.reportLog("[ROTATE] $message", "info") }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CwocApp(
    authRepository: AuthRepository,
    filterSortViewModel: FilterSortViewModel,
    notificationBadgeViewModel: NotificationBadgeViewModel,
    emailBadgeViewModel: EmailBadgeViewModel,
    profileMenuViewModel: ProfileMenuViewModel,
    chitRepository: ChitRepository,
    settingsRepository: SettingsRepository,
    sidebarStateViewModel: com.cwoc.app.ui.viewmodel.SidebarStateViewModel,
    syncEngine: SyncEngine,
    syncMetadataDao: SyncMetadataDao,
    contactRepository: com.cwoc.app.data.repository.ContactRepository,
    standaloneAlertRepository: com.cwoc.app.data.repository.StandaloneAlertRepository,
    syncPushEngine: SyncPushEngine,
    okHttpClient: OkHttpClient,
    networkFallbackState: NetworkFallbackState,
    weatherRepository: com.cwoc.app.data.repository.WeatherRepository,
    navigateToFlow: kotlinx.coroutines.flow.StateFlow<String?>,
    onNavigateConsumed: () -> Unit = {}
) {
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    // Notification badge unread count
    val unreadCount by notificationBadgeViewModel.unreadCount.collectAsState()

    // Email tab badge unread count
    val emailUnreadCount by emailBadgeViewModel.unreadCount.collectAsState()

    // Profile menu notifications (from server API, matching web behavior)
    val profileNotifications by profileMenuViewModel.notifications.collectAsState()
    val profileNotifCount by profileMenuViewModel.pendingCount.collectAsState()

    // User display name from AuthRepository
    val userDisplayName by authRepository.displayName.collectAsState()
    val currentUserId by authRepository.userId.collectAsState()
    val authUsername by authRepository.username.collectAsState()
    val userProfileImageUrl by authRepository.profileImageUrl.collectAsState()

    // Settings for profile menu (username) and view order
    val settingsFlow = remember { settingsRepository.settings }
    val currentSettings by settingsFlow.collectAsState(initial = null)
    val currentUsername = authUsername ?: currentSettings?.username
    val viewOrder = currentSettings?.viewOrder

    // Ordered visible tabs based on view_order setting (used for tab row, swipe, and views panel)
    val orderedTabs = remember(viewOrder) {
        getOrderedVisibleTabs(viewOrder)
    }

    // Track selected C CAPTN tab.
    // rememberSaveable (not remember): rotation recreates the activity, and a
    // plain remember reset this to Tasks and the flag below to false, so the
    // landing-view jump re-ran on every rotation and switched views on the user.
    var selectedTab by rememberSaveable { mutableStateOf(CCaptnTab.Tasks) }
    // Track whether we've already applied the landing view from settings
    var landingViewApplied by rememberSaveable { mutableStateOf(false) }

    // Apply landing view from settings on first load
    LaunchedEffect(Unit) {
        rotateDiag(
            syncEngine,
            "CwocApp composed: restored selectedTab=${selectedTab.name}, landingViewApplied=$landingViewApplied, " +
                "currentRoute=$currentRoute, isAuthenticated=${authRepository.isAuthenticated()}"
        )
    }

    LaunchedEffect(currentSettings?.landingView, currentSettings?.defaultView) {
        rotateDiag(
            syncEngine,
            "Landing-view effect: landingViewApplied=$landingViewApplied, settingsLoaded=${currentSettings != null}, " +
                "landingView=${currentSettings?.landingView}, defaultView=${currentSettings?.defaultView}, " +
                "selectedTab=${selectedTab.name}, currentRoute=$currentRoute"
        )
        if (!landingViewApplied && currentSettings != null) {
            val landingView = currentSettings?.landingView ?: currentSettings?.defaultView ?: "Calendar"
            val resolvedView = if (landingView == "Last Viewed") {
                // Read last viewed tab from SharedPreferences, fall back to Calendar
                context.getSharedPreferences("cwoc_prefs", android.content.Context.MODE_PRIVATE)
                    .getString("last_viewed_tab", null) ?: "Calendar"
            } else {
                landingView
            }
            val targetTab = when (resolvedView) {
                "Omni" -> CCaptnTab.Omni
                "Calendar" -> CCaptnTab.Calendar
                "Checklists" -> CCaptnTab.Checklists
                "Alarms" -> CCaptnTab.Alarms
                "Projects" -> CCaptnTab.Projects
                "Tasks" -> CCaptnTab.Tasks
                "Notes" -> CCaptnTab.Notes
                "Email" -> CCaptnTab.Email
                "Indicators" -> CCaptnTab.Indicators
                else -> CCaptnTab.Calendar
            }
            rotateDiag(
                syncEngine,
                "Landing-view: resolved=$resolvedView target=${targetTab.name} selectedTab=${selectedTab.name} " +
                    "→ ${if (targetTab != selectedTab) "NAVIGATING (popUpTo start inclusive)" else "no navigation"}"
            )
            if (targetTab != selectedTab) {
                selectedTab = targetTab
                try {
                    navController.navigate(targetTab.route) {
                        popUpTo(navController.graph.startDestinationId) {
                            inclusive = true
                        }
                    }
                } catch (e: IllegalStateException) {
                    // Nav graph not ready yet — will apply on next recomposition
                    rotateDiag(syncEngine, "Landing-view navigate failed (graph not ready): ${e.message}")
                }
            }
            landingViewApplied = true
        }
    }

    // Views panel state (right-swipe panel)
    var viewsPanelOpen by remember { mutableStateOf(false) }

    // Sidebar state
    val sidebarState by sidebarStateViewModel.state.collectAsState()

    // Dialog states
    var showClockDialog by remember { mutableStateOf(false) }
    var showWeatherDialog by remember { mutableStateOf(false) }
    var showCalculatorSheet by remember { mutableStateOf(false) }
    var showReferenceDialog by remember { mutableStateOf(false) }
    var showQuickAlertSheet by remember { mutableStateOf(false) }

    // Determine initial auth state
    val isAuthenticated = authRepository.isAuthenticated()

    // Listen for token revocation events and navigate to login
    LaunchedEffect(Unit) {
        authRepository.authEvents.collect { event ->
            when (event) {
                is AuthEvent.TokenRevoked -> {
                    snackbarHostState.showSnackbar("Session expired. Please log in again.")
                    navController.navigate(Screen.Login.route) {
                        popUpTo(0) { inclusive = true }
                    }
                }
            }
        }
    }

    // Fetch user profile (display name) on startup when authenticated
    LaunchedEffect(Unit) {
        if (authRepository.isAuthenticated()) {
            authRepository.fetchUserProfile()
            // Also refresh from prefs after a short delay — sync may have updated
            // the profile image URL in SharedPreferences from its own getMe() call
            kotlinx.coroutines.delay(3000)
            authRepository.refreshProfileFromPrefs()
        }
    }

    // Handle navigate_to intent extra from widgets and notifications
    // Observes the navigateToFlow from MainActivity — handles both cold start and
    // warm start (onNewIntent) scenarios
    val navigateToValue by navigateToFlow.collectAsState()
    LaunchedEffect(navigateToValue) {
        val navigateTo = navigateToValue
        if (navigateTo != null) {
            rotateDiag(syncEngine, "navigate_to received: $navigateTo (currentRoute=$currentRoute)")
        }
        if (navigateTo != null && authRepository.isAuthenticated()) {
            // Reset the flow so it doesn't re-trigger
            onNavigateConsumed()
            when {
                navigateTo.startsWith("editor/") -> {
                    navController.navigate(navigateTo)
                }
                navigateTo == "alerts" -> {
                    navController.navigate(Screen.Alarms.route)
                }
                navigateTo == "weather" -> {
                    navController.navigate(Screen.Weather.route)
                }
                navigateTo == "notifications" -> {
                    navController.navigate(Screen.Notifications.route)
                }
                navigateTo.startsWith("profile/") -> {
                    val uid = navigateTo.removePrefix("profile/")
                    navController.navigate(Screen.ContactEditor.createProfileRoute(uid))
                }
                navigateTo.startsWith("calendar/") -> {
                    navController.navigate(Screen.Calendar.route)
                }
                navigateTo.startsWith("project/") -> {
                    val projectId = navigateTo.removePrefix("project/")
                    navController.navigate(Screen.Editor.createRoute(projectId))
                }
            }
        }
    }

    // Enqueue SyncWorker periodic sync when navigating away from login
    LaunchedEffect(currentRoute) {
        if (currentRoute != null && currentRoute != Screen.Login.route) {
            SyncWorker.enqueue(context)
        }
    }

    // Every route change, with the entry below it on the back stack
    LaunchedEffect(currentRoute) {
        rotateDiag(
            syncEngine,
            "Route: $currentRoute (previous on stack=${navController.previousBackStackEntry?.destination?.route}, " +
                "args=${navBackStackEntry?.arguments?.keySet()?.joinToString { k -> "$k=${navBackStackEntry?.arguments?.get(k)}" }})"
        )
    }

    // Sync selectedTab with current navigation route
    LaunchedEffect(currentRoute) {
        val matchingTab = CCaptnTab.entries.find { it.route == currentRoute }
        if (matchingTab != null) {
            android.util.Log.d("PERF", "[MainActivity] Route changed to: ${currentRoute}, tab=${matchingTab.name}")
            selectedTab = matchingTab
            // Persist last viewed tab for "Last Viewed" default view setting
            context.getSharedPreferences("cwoc_prefs", android.content.Context.MODE_PRIVATE)
                .edit()
                .putString("last_viewed_tab", matchingTab.name)
                .apply()
        }
    }

    // Tell the shared sort state which view is showing so each view loads and
    // saves its own sort (matching web). The Alarms tab in Independent mode is
    // its own sort context with only Manual / Time.
    LaunchedEffect(currentRoute, sidebarState.alarmsViewMode) {
        val matchingTab = CCaptnTab.entries.find { it.route == currentRoute } ?: return@LaunchedEffect
        val sortContext = if (matchingTab == CCaptnTab.Alarms && sidebarState.alarmsViewMode == "independent") {
            FilterSortViewModel.ALARMS_INDEPENDENT_ROUTE
        } else {
            matchingTab.route
        }
        filterSortViewModel.onTabChanged(sortContext)
    }

    // ── Network fallback toast notifications (once per session) ──────────
    var fallbackToastShown by remember { mutableStateOf(false) }
    val currentIsFallback by networkFallbackState.isFallback.collectAsState()
    val currentFallbackLabel by networkFallbackState.activeLabel.collectAsState()

    LaunchedEffect(currentIsFallback) {
        if (currentIsFallback && !fallbackToastShown) {
            snackbarHostState.showSnackbar(
                message = "Primary server unreachable — switching to $currentFallbackLabel",
                duration = androidx.compose.material3.SnackbarDuration.Short
            )
            fallbackToastShown = true
        } else if (!currentIsFallback && fallbackToastShown) {
            snackbarHostState.showSnackbar(
                message = "Reconnected to primary server",
                duration = androidx.compose.material3.SnackbarDuration.Short
            )
        }
    }

    // Determine if we should show the main navigation chrome (drawer, top bar, tabs)
    // Only C CAPTN tab views get the full chrome. All other screens (Editor, Settings,
    // Contacts, Trash, Help, Weather, etc.) render full-screen without it.
    val cCaptnRoutes = setOf(
        Screen.Tasks.route,
        Screen.Notes.route,
        Screen.Calendar.route,
        Screen.Checklists.route,
        Screen.Alarms.route,
        Screen.Projects.route,
        Screen.Indicators.route,
        Screen.Email.route,
        Screen.OmniView.route,
        Screen.Notebook.route,
        Screen.Search.route,
        Screen.Contacts.route
    )
    val showNavChrome = currentRoute != null && currentRoute in cCaptnRoutes
    // Three separate NavHost call sites (splash / chrome / full-screen); log switches
    val navHostSite = when {
        currentRoute == null && isAuthenticated -> "splash"
        showNavChrome -> "chrome"
        else -> "full-screen"
    }
    LaunchedEffect(navHostSite) {
        rotateDiag(syncEngine, "NavHost call site: $navHostSite (currentRoute=$currentRoute)")
    }

    CwocTheme {
        if (currentRoute == null && isAuthenticated) {
            // Show CWOC logo on parchment while nav resolves.
            // IMPORTANT: We must ALSO render the NavHost (off-screen / behind the splash)
            // so that it composes and populates currentRoute. Without this, currentRoute
            // stays null forever and the app is stuck on the splash screen.
            Box(modifier = Modifier.fillMaxSize()) {
                // Render NavGraph invisibly so it resolves the start destination
                CwocNavGraph(
                    navController = navController,
                    isAuthenticated = isAuthenticated,
                    filterSortViewModel = filterSortViewModel,
                    chitRepository = chitRepository,
                    sidebarStateViewModel = sidebarStateViewModel,
                    settingsRepository = settingsRepository,
                    onQuickAlert = { showQuickAlertSheet = true }
                )
                // Splash overlay on top
                ParchmentBackground {
                    Image(
                        painter = painterResource(id = R.drawable.cwoc_logo),
                        contentDescription = "CWOC",
                        modifier = Modifier
                            .align(Alignment.Center)
                            .fillMaxSize(0.5f),
                        contentScale = ContentScale.Fit
                    )
                    Text(
                        text = BuildConfig.VERSION_NAME,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF6b4e31),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 32.dp)
                    )
                }
            }
        } else if (showNavChrome) {
            // Dismiss keyboard whenever the drawer opens (covers swipe gesture too)
            LaunchedEffect(drawerState.currentValue) {
                if (drawerState.currentValue == DrawerValue.Open) {
                    focusManager.clearFocus()
                }
            }
            ModalNavigationDrawer(
                drawerState = drawerState,
                gesturesEnabled = !viewsPanelOpen,
                drawerContent = {
                    ModalDrawerSheet(
                        drawerContainerColor = Color(0xFFFDF5E6) // Parchment light
                    ) {
                    val currentFilterState by filterSortViewModel.filterState.collectAsState()
                    val currentSortState by filterSortViewModel.sortState.collectAsState()
                    val isIndependentAlerts = selectedTab == CCaptnTab.Alarms && sidebarState.alarmsViewMode == "independent"
                    SidebarContent(
                        selectedTab = selectedTab,
                        sortContent = {
                            com.cwoc.app.ui.navigation.SortPanel(
                                sortState = currentSortState,
                                onSortStateChanged = { filterSortViewModel.updateSort(it) },
                                availableFields = if (isIndependentAlerts) {
                                    com.cwoc.app.ui.navigation.INDEPENDENT_ALERT_SORT_FIELDS
                                } else {
                                    com.cwoc.app.ui.navigation.DEFAULT_SORT_FIELDS
                                }
                            )
                        },
                        onNavigate = { screen ->
                            android.util.Log.d("PERF", "[NAV] *** Tab navigate START → ${screen.route} (from sidebar) ***")
                            navController.navigate(screen.route) {
                                popUpTo(navController.graph.startDestinationId) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                            android.util.Log.d("PERF", "[NAV] navController.navigate() returned for ${screen.route}")
                        },
                        onNewChit = {
                            navController.navigate(Screen.Editor.createRoute(Screen.Editor.NEW_CHIT_ID))
                        },
                        onClose = {
                            scope.launch { drawerState.close() }
                        },
                        sidebarState = sidebarState,
                        enabledPeriods = remember(currentSettings?.enabledPeriods) {
                            com.cwoc.app.domain.settings.PeriodFilterUtil.filterEnabledPeriods(
                                com.cwoc.app.domain.settings.PeriodFilterUtil.DISPLAY_ORDER,
                                currentSettings?.enabledPeriods
                            )
                        },
                        customDaysCount = currentSettings?.customDaysCount?.toIntOrNull() ?: 7,
                        emailFolder = sidebarState.emailFolder,
                        onEmailFolderChange = { sidebarStateViewModel.setEmailFolder(it) },
                        onTodayClick = { sidebarStateViewModel.goToToday() },
                        onPrevPeriod = { sidebarStateViewModel.previousPeriod() },
                        onNextPeriod = { sidebarStateViewModel.nextPeriod() },
                        onPeriodChange = { sidebarStateViewModel.setPeriod(it) },
                        onMonthModeChange = { sidebarStateViewModel.setMonthMode(it) },
                        onProjectsViewModeChange = { sidebarStateViewModel.setProjectsViewMode(it) },
                        onAlarmsViewModeChange = { sidebarStateViewModel.setAlarmsViewMode(it) },
                        onTasksViewModeChange = { sidebarStateViewModel.setTasksViewMode(it) },
                        onHabitsWindowChange = { sidebarStateViewModel.setHabitsSuccessWindow(it) },
                        onHabitsIncludeRulesChange = { sidebarStateViewModel.setHabitsIncludeRules(it) },
                        onIndicatorsRangeChange = { sidebarStateViewModel.setIndicatorsRange(it) },
                        onIndicatorsModeChange = { sidebarStateViewModel.setIndicatorsMode(it) },
                        onClockClick = { showClockDialog = true },
                        onWeatherLongPress = { showWeatherDialog = true },
                        onCalculatorClick = { showCalculatorSheet = true },
                        onReferenceClick = { showReferenceDialog = true },
                        filterActiveCount = currentFilterState.activeFilterCount,
                        onClearFilters = { filterSortViewModel.clearFilters() },
                        filterContent = {
                            val filterState by filterSortViewModel.filterState.collectAsState()

                            // Parse tags from settings
                            val availableTags = remember(currentSettings?.tags) {
                                parseTagItemsFromSettings(currentSettings?.tags)
                            }

                            // Load contacts from repository as people items
                            val contacts by contactRepository.allContacts.collectAsState(initial = emptyList())
                            val availablePeople = remember(contacts) {
                                contacts.mapNotNull { c ->
                                    val name = c.displayName ?: c.givenName.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                                    com.cwoc.app.ui.navigation.filter.PersonItem(
                                        name = name,
                                        color = c.color,
                                        imageUrl = c.imageUrl,
                                        favorite = c.favorite,
                                        prefix = c.prefix,
                                        isSystemUser = false
                                    )
                                }
                            }

                            // Load project masters from chit repository
                            val projectChits by chitRepository.getProjectMasterChits().collectAsState(initial = emptyList())
                            val availableProjects = remember(projectChits) {
                                projectChits.map { chit ->
                                    com.cwoc.app.ui.navigation.filter.ProjectItem(
                                        id = chit.id,
                                        title = chit.title?.takeIf { it.isNotBlank() } ?: "(Untitled Project)"
                                    )
                                }.sortedBy { it.title.lowercase() }
                            }

                            // Load saved searches from SharedPreferences
                            val savedSearches = remember {
                                try {
                                    val json = context.getSharedPreferences("cwoc_prefs", android.content.Context.MODE_PRIVATE)
                                        .getString("saved_searches", null)
                                    if (json != null) {
                                        val arr = org.json.JSONArray(json)
                                        (0 until arr.length()).map { arr.getString(it) }
                                    } else emptyList()
                                } catch (_: Exception) { emptyList<String>() }
                            }

                            FilterPanel(
                                filterState = filterState,
                                onFilterStateChanged = { filterSortViewModel.updateFilter(it) },
                                availableTags = availableTags,
                                availablePeople = availablePeople,
                                availableProjects = availableProjects,
                                savedSearches = savedSearches,
                                onSavedSearchDelete = { search ->
                                    val prefs = context.getSharedPreferences("cwoc_prefs", android.content.Context.MODE_PRIVATE)
                                    val current = try {
                                        val json = prefs.getString("saved_searches", null)
                                        if (json != null) {
                                            val arr = org.json.JSONArray(json)
                                            (0 until arr.length()).map { arr.getString(it) }.toMutableList()
                                        } else mutableListOf()
                                    } catch (_: Exception) { mutableListOf() }
                                    current.remove(search)
                                    prefs.edit().putString("saved_searches", org.json.JSONArray(current).toString()).apply()
                                },
                                currentTab = selectedTab.route,
                                hasCustomDefaults = false,
                                onClearAll = { filterSortViewModel.clearFilters() },
                                onApplyDefaults = { filterSortViewModel.clearFilters() }
                            )
                        }
                    )
                    }
                }
            ) {
                ParchmentBackground {
                Scaffold(
                    containerColor = Color.Transparent,
                    snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                    floatingActionButton = {
                        NewChitFab(
                            onTap = { navController.navigate(Screen.Editor.createRoute(Screen.Editor.NEW_CHIT_ID, sourceTab = selectedTab.label)) },
                            onLongPress = { showQuickAlertSheet = true }
                        )
                    },
                    topBar = {
                        Box {
                        TopAppBar(
                            modifier = Modifier
                                .pointerInput(selectedTab, orderedTabs) {
                                    detectHorizontalDragGestures { _, dragAmount ->
                                        val curIdx = orderedTabs.indexOf(selectedTab)
                                        if (dragAmount < -60f) {
                                            // Swipe left → next tab
                                            val nextIdx = if (curIdx >= orderedTabs.size - 1) 0 else curIdx + 1
                                            val nextTab = orderedTabs[nextIdx]
                                            android.util.Log.d("PERF", "[NAV] *** Tab navigate START → ${nextTab.route} (swipe left) ***")
                                            selectedTab = nextTab
                                            navController.navigate(nextTab.route) {
                                                popUpTo(navController.graph.startDestinationId) {
                                                    saveState = true
                                                }
                                                launchSingleTop = true
                                                restoreState = true
                                            }
                                        } else if (dragAmount > 60f) {
                                            // Swipe right → previous tab
                                            val prevIdx = if (curIdx <= 0) orderedTabs.size - 1 else curIdx - 1
                                            val prevTab = orderedTabs[prevIdx]
                                            android.util.Log.d("PERF", "[NAV] *** Tab navigate START → ${prevTab.route} (swipe right) ***")
                                            selectedTab = prevTab
                                            navController.navigate(prevTab.route) {
                                                popUpTo(navController.graph.startDestinationId) {
                                                    saveState = true
                                                }
                                                launchSingleTop = true
                                                restoreState = true
                                            }
                                        }
                                    }
                                },
                            title = { },
                            navigationIcon = {
                                // Hamburger + logo matching mobile web: [☰] [Logo]
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.padding(start = 4.dp)
                                ) {
                                    // Hamburger button (brown bg, cream text, extreme left)
                                    Box(
                                        modifier = Modifier
                                            .size(32.dp)
                                            .background(Color(0xFF8B5A2B), RoundedCornerShape(4.dp))
                                            .border(1.dp, Color(0xFF5A3F2A), RoundedCornerShape(4.dp))
                                            .clickable {
                                                scope.launch {
                                                    viewsPanelOpen = false
                                                    drawerState.open()
                                                }
                                                focusManager.clearFocus()
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "☰",
                                            color = Color(0xFFFFF8E1),
                                            fontSize = 16.sp,
                                            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                                        )
                                    }
                                    // Omni logo (circular)
                                    Image(
                                        painter = painterResource(id = R.drawable.cwoc_logo),
                                        contentDescription = "C.W.'s Omni Chits Logo",
                                        modifier = Modifier
                                            .size(32.dp)
                                            .clip(CircleShape)
                                            .border(1.dp, Color(0xFF5A3F2A), CircleShape)
                                            .clickable {
                                                scope.launch {
                                                    viewsPanelOpen = false
                                                    drawerState.open()
                                                }
                                                focusManager.clearFocus()
                                            },
                                        contentScale = ContentScale.Crop
                                    )
                                }
                            },
                            actions = {
                                // Right side: [view icon circle] [☰ square] — no text
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.padding(end = 4.dp)
                                ) {
                                    // View icon (circular, matching logo style)
                                    if (selectedTab.drawableResId != null) {
                                        Image(
                                            painter = painterResource(id = selectedTab.drawableResId!!),
                                            contentDescription = selectedTab.label,
                                            modifier = Modifier
                                                .size(32.dp)
                                                .clip(CircleShape)
                                                .border(1.dp, Color(0xFF5A3F2A), CircleShape)
                                                .clickable {
                                                    scope.launch { drawerState.close() }
                                                    viewsPanelOpen = true
                                                    focusManager.clearFocus()
                                                }
                                        )
                                    }
                                    // Hamburger button (exact match of left hamburger)
                                    Box(
                                        modifier = Modifier
                                            .size(32.dp)
                                            .background(Color(0xFF8B5A2B), RoundedCornerShape(4.dp))
                                            .border(1.dp, Color(0xFF5A3F2A), RoundedCornerShape(4.dp))
                                            .clickable {
                                                scope.launch { drawerState.close() }
                                                viewsPanelOpen = true
                                                focusManager.clearFocus()
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "☰",
                                            color = Color(0xFFFFF8E1),
                                            fontSize = 16.sp,
                                            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.size(8.dp))
                            },
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = CwocHeaderBg
                            )
                        )
                        // Profile avatar overlay — centered horizontally, aligned with content row
                        Box(
                            modifier = Modifier
                                .matchParentSize(),
                            contentAlignment = Alignment.BottomCenter
                        ) {
                            Box(
                                modifier = Modifier
                                    .height(64.dp),  // Standard TopAppBar content height
                                contentAlignment = Alignment.Center
                            ) {
                                val appContext = context.applicationContext
                                ProfileMenu(
                                username = currentUsername,
                                displayName = userDisplayName,
                                profileImageUrl = userProfileImageUrl,
                                serverUrl = authRepository.getLastServerUrl()?.trimEnd('/') ?: "",
                                authToken = authRepository.getToken() ?: "",
                                onLogout = {
                                    authRepository.clearToken()
                                    SyncForegroundService.stop(appContext)
                                    navController.navigate(Screen.Login.route) {
                                        popUpTo(0) { inclusive = true }
                                    }
                                },
                                onSwitchUser = {
                                    authRepository.clearToken()
                                    SyncForegroundService.stop(appContext)
                                    navController.navigate(Screen.Login.route) {
                                        popUpTo(0) { inclusive = true }
                                    }
                                },
                                onViewProfile = {
                                    val uid = currentUserId
                                    if (uid != null) {
                                        navController.navigate(Screen.ContactEditor.createProfileRoute(uid))
                                    }
                                },
                                onViewNotifications = {
                                    navController.navigate(Screen.Notifications.route)
                                },
                                notificationCount = profileNotifCount,
                                notifications = profileNotifications,
                                onAcceptNotification = { id -> profileMenuViewModel.acceptNotification(id) },
                                onDeclineNotification = { id -> profileMenuViewModel.declineNotification(id) },
                                onDismissNotification = { id -> profileMenuViewModel.dismissNotification(id) },
                                onSnoozeNotification = { id -> profileMenuViewModel.snoozeNotification(id) },
                                onNavigateToChit = { chitId ->
                                    navController.navigate(Screen.Editor.createRoute(chitId))
                                }
                            )
                            }
                        }
                        }
                    }
                ) { innerPadding ->
                    // Pull-to-refresh wrapping the entire content area (tab row + views)
                    val pullToRefreshState = rememberPullToRefreshState()
                    if (pullToRefreshState.isRefreshing) {
                        LaunchedEffect(true) {
                            try {
                                // Push dirty records first (best-effort, don't block pull)
                                try {
                                    syncPushEngine.pushAll()
                                } catch (e: Exception) {
                                    android.util.Log.e("CWOC_PTR", "pushAll failed: ${e.message}", e)
                                }
                                val metadata = syncMetadataDao.getMetadata()
                                val since = metadata?.highWaterMark ?: 0
                                syncEngine.performSync(since)
                            } finally {
                                pullToRefreshState.endRefresh()
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .padding(innerPadding)
                            .nestedScroll(pullToRefreshState.nestedScrollConnection)
                    ) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        // Fallback banner (shown when operating on fallback URL)
                        FallbackBanner(fallbackState = networkFallbackState)

                        // Main content area with right-edge swipe detector
                        Box(
                            modifier = Modifier
                                .weight(1f)
                        ) {
                            RightEdgeSwipeDetector(
                                onOpenPanel = {
                                    if (drawerState.currentValue == DrawerValue.Closed) {
                                        viewsPanelOpen = true
                                        focusManager.clearFocus()
                                    }
                                }
                            ) {
                                CwocNavGraph(
                                    navController = navController,
                                    isAuthenticated = isAuthenticated,
                                    modifier = Modifier.fillMaxSize(),
                                    filterSortViewModel = filterSortViewModel,
                                    chitRepository = chitRepository,
                                    sidebarStateViewModel = sidebarStateViewModel,
                                    settingsRepository = settingsRepository,
                                    onQuickAlert = { showQuickAlertSheet = true }
                                )
                            }

                            // Views panel overlay (slides in from right)
                            ViewsPanel(
                                isOpen = viewsPanelOpen,
                                currentRoute = currentRoute,
                                onNavigate = { route ->
                                    android.util.Log.d("PERF", "[NAV] *** Tab navigate START → $route (from ViewsPanel) ***")
                                    navController.navigate(route) {
                                        popUpTo(navController.graph.startDestinationId) {
                                            saveState = true
                                        }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                    android.util.Log.d("PERF", "[NAV] navController.navigate() returned for $route")
                                },
                                onDismiss = { viewsPanelOpen = false },
                                orderedMainTabs = orderedTabs
                            )
                        }
                    }

                    PullToRefreshContainer(
                        state = pullToRefreshState,
                        modifier = Modifier.align(Alignment.TopCenter)
                    )
                    } // Box (pull-to-refresh)
                }
                } // ParchmentBackground
            }
        } else {
            // Full-screen pages: Login, Editor, Settings, Contacts, Trash, Help, Weather, etc.
            // No drawer, no top bar, no C CAPTN tabs
            ParchmentBackground {
                CwocNavGraph(
                    navController = navController,
                    isAuthenticated = isAuthenticated,
                    filterSortViewModel = filterSortViewModel,
                    chitRepository = chitRepository,
                    sidebarStateViewModel = sidebarStateViewModel,
                    settingsRepository = settingsRepository,
                    onQuickAlert = { showQuickAlertSheet = true }
                )
            }
        }

        // ── Dialogs triggered from sidebar ───────────────────────────────
        if (showClockDialog) {
            val clockTimezones = try {
                val json = currentSettings?.activeClocks
                if (json != null) {
                    val arr = org.json.JSONArray(json)
                    (0 until arr.length()).map { arr.getString(it) }
                } else emptyList()
            } catch (_: Exception) { emptyList() }
            ClockModal(
                timezones = clockTimezones,
                onDismiss = { showClockDialog = false }
            )
        }

        if (showWeatherDialog) {
            val weatherContext = androidx.compose.ui.platform.LocalContext.current
            val weatherPrefs = weatherContext.getSharedPreferences("cwoc_prefs", android.content.Context.MODE_PRIVATE)
            val serverUrl = weatherPrefs.getString("server_url", "") ?: ""
            val authToken = weatherPrefs.getString("auth_token", "") ?: ""
            // Load cached forecasts from Room for offline modal display
            var cachedForecastMap by remember { mutableStateOf<Map<String, String?>>(emptyMap()) }
            LaunchedEffect(Unit) {
                val cached = weatherRepository.getCachedForecasts()
                cachedForecastMap = cached.associate { it.locationLabel to it.dailyJson }
            }
            com.cwoc.app.ui.components.WeatherModal(
                savedLocations = currentSettings?.savedLocations,
                cachedForecasts = cachedForecastMap,
                serverUrl = serverUrl.trimEnd('/'),
                authToken = authToken,
                okHttpClient = okHttpClient,
                onDismiss = { showWeatherDialog = false },
                onFullForecast = {
                    showWeatherDialog = false
                    navController.navigate(com.cwoc.app.ui.navigation.Screen.Weather.route)
                }
            )
        }

        if (showCalculatorSheet) {
            CalculatorSheet(
                onDismiss = { showCalculatorSheet = false },
                onInsert = { /* no-op from sidebar context */ }
            )
        }

        if (showReferenceDialog) {
            com.cwoc.app.ui.components.ReferenceDialog(
                onDismiss = { showReferenceDialog = false }
            )
        }

        // ── Quick Alert Sheet (FAB long-press) ───────────────────────────
        if (showQuickAlertSheet) {
            com.cwoc.app.ui.components.QuickAlertSheet(
                onDismiss = { showQuickAlertSheet = false },
                is24Hour = (currentSettings?.timeFormat == "24hour"),
                calendarSnap = currentSettings?.calendarSnap?.toIntOrNull() ?: 5,
                onSaveReminder = { reminderData ->
                    scope.launch {
                        val chitId = java.util.UUID.randomUUID().toString()
                        val pointInTime = "${reminderData.date}T${reminderData.time}:00"
                        val alertJson = com.google.gson.Gson().toJson(listOf(
                            mapOf(
                                "_type" to "notification",
                                "value" to 0,
                                "unit" to "minutes",
                                "atTarget" to true,
                                "afterTarget" to false,
                                "targetType" to "point",
                                // Same standard "At point in time" alert as the editor and web Quick Reminder
                                "only_if_undone" to true,
                                "message" to ""
                            ).let { base ->
                                // Sound library choice for this reminder (omitted = default)
                                if (reminderData.sound.isNullOrBlank()) base else base + ("sound" to reminderData.sound)
                            }
                        ))
                        val now = java.time.Instant.now().toString()
                        val entity = com.cwoc.app.data.local.entity.ChitEntity(
                            id = chitId,
                            title = reminderData.title,
                            note = null,
                            tags = null,
                            startDatetime = null,
                            endDatetime = null,
                            dueDatetime = null,
                            pointInTime = pointInTime,
                            completedDatetime = null,
                            status = null,
                            priority = null,
                            severity = null,
                            checklist = null,
                            alarm = null,
                            notification = true,
                            recurrence = null,
                            recurrenceId = null,
                            recurrenceRule = null,
                            recurrenceExceptions = null,
                            location = null,
                            color = null,
                            people = null,
                            pinned = false,
                            archived = false,
                            deleted = false,
                            createdDatetime = now,
                            modifiedDatetime = now,
                            isProjectMaster = false,
                            childChits = null,
                            allDay = false,
                            timezone = null,
                            alerts = alertJson,
                            progressPercent = null,
                            timeEstimate = null,
                            weatherData = null,
                            healthData = null,
                            habit = false,
                            habitGoal = null,
                            habitSuccess = null,
                            showOnCalendar = null,
                            habitResetPeriod = null,
                            habitLastActionDate = null,
                            habitHideOverall = null,
                            perpetual = false,
                            shares = null,
                            stealth = null,
                            assignedTo = null,
                            ownerId = null,
                            hasUnviewedConflict = false,
                            availability = null,
                            snoozedUntil = null,
                            prerequisites = null,
                            syncVersion = 0,
                            lastSyncedAt = null,
                            locations = null
                        )
                        chitRepository.upsertAndSync(entity, setOf(
                            "title", "point_in_time", "notification", "alerts",
                            "created_datetime", "modified_datetime"
                        ))
                    }
                    showQuickAlertSheet = false
                },
                onSaveAlarm = { alarmData ->
                    scope.launch {
                        val data = mapOf<String, Any?>(
                            "time" to alarmData.time,
                            "days" to alarmData.days,
                            "enabled" to true
                        ).let { base ->
                            if (alarmData.sound.isNullOrBlank()) base else base + ("sound" to alarmData.sound)
                        }
                        val result = standaloneAlertRepository.create(
                            type = "alarm",
                            name = alarmData.name.ifBlank { null },
                            data = data
                        )
                        result.onFailure { e ->
                            android.util.Log.e("CWOC_QUICK", "Quick alarm create FAILED: ${e.message}")
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                android.widget.Toast.makeText(context, "Alarm failed: ${e.message}", android.widget.Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                    showQuickAlertSheet = false
                },
                onSaveTimer = { timerData ->
                    scope.launch {
                        val totalSeconds = timerData.hours * 3600 + timerData.minutes * 60 + timerData.seconds
                        val data = mapOf<String, Any?>(
                            "totalSeconds" to totalSeconds,
                            "loop" to timerData.loop
                        ).let { base ->
                            if (timerData.sound.isNullOrBlank()) base else base + ("sound" to timerData.sound)
                        }
                        val result = standaloneAlertRepository.create(
                            type = "timer",
                            name = timerData.name.ifBlank { null },
                            data = data
                        )
                        result.onFailure { e ->
                            android.util.Log.e("CWOC_QUICK", "Quick timer create FAILED: ${e.message}")
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                android.widget.Toast.makeText(context, "Timer failed: ${e.message}", android.widget.Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                    showQuickAlertSheet = false
                },
                onSaveStopwatch = { stopwatchData ->
                    scope.launch {
                        standaloneAlertRepository.create(
                            type = "stopwatch",
                            name = stopwatchData.name.ifBlank { null },
                            data = emptyMap()
                        )
                    }
                    showQuickAlertSheet = false
                },
                onCreateAndView = {
                    showQuickAlertSheet = false
                    navController.navigate(Screen.Alarms.route) {
                        popUpTo(navController.graph.startDestinationId) {
                            saveState = true
                        }
                        launchSingleTop = true
                        restoreState = true
                    }
                }
            )
        }
    }
}

/**
 * Parse tag items from the settings sharedTags JSON string.
 * Format: JSON array of objects with "id", "name", "color", "favorite" fields.
 */
private fun parseTagItemsFromSettings(sharedTagsJson: String?): List<com.cwoc.app.ui.navigation.filter.TagItem> {
    if (sharedTagsJson.isNullOrBlank()) return emptyList()
    return try {
        val systemTags = setOf("Calendar", "Checklists", "Alarms", "Projects", "Tasks", "Notes")
        val arr = org.json.JSONArray(sharedTagsJson)
        (0 until arr.length()).mapNotNull { i ->
            val obj = arr.optJSONObject(i) ?: return@mapNotNull null
            val name = obj.optString("name", "").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            // Filter out system tags
            if (name in systemTags || name.startsWith("CWOC_System/", ignoreCase = true)) return@mapNotNull null
            val id = obj.optString("id", "").takeIf { it.isNotBlank() }
            com.cwoc.app.ui.navigation.filter.TagItem(
                id = id,
                name = name,
                color = obj.optString("color", "").takeIf { it.isNotBlank() },
                favorite = obj.optBoolean("favorite", false)
            )
        }
    } catch (_: Exception) {
        emptyList()
    }
}
