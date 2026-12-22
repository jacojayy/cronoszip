package herz.cronos.utility.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import herz.cronos.utility.ExternalArchiveBridge
import herz.cronos.utility.data.AppPrefs
import herz.cronos.utility.data.AppUpdateInfo
import herz.cronos.utility.data.AppUpdater
import herz.cronos.utility.data.BatchExtractor
import herz.cronos.utility.data.BrowserMode
import herz.cronos.utility.data.CheckData
import herz.cronos.utility.data.LiveTaskStore
import herz.cronos.utility.data.ThemeMode
import herz.cronos.utility.data.UiEffect
import herz.cronos.utility.service.ExtractionNotifications
import herz.cronos.utility.service.ExtractionService
import herz.cronos.utility.service.etaText
import herz.cronos.utility.ui.background.LiquidBackground
import herz.cronos.utility.ui.components.BottomNav
import herz.cronos.utility.ui.components.CheckingOverlay
import herz.cronos.utility.ui.components.CronosBottomSheet
import herz.cronos.utility.ui.components.GlassModalCard
import herz.cronos.utility.ui.components.MainTab
import herz.cronos.utility.ui.components.MotionPrefs
import herz.cronos.utility.ui.components.cronosOverlayEnter
import herz.cronos.utility.ui.components.cronosOverlayExit
import herz.cronos.utility.ui.components.cronosPopEnter
import herz.cronos.utility.ui.components.cronosPopExit
import herz.cronos.utility.ui.components.cronosPushEnter
import herz.cronos.utility.ui.components.cronosPushExit
import herz.cronos.utility.ui.components.PlanBar
import herz.cronos.utility.ui.components.PrimaryButton
import herz.cronos.utility.ui.components.SecondaryButton
import herz.cronos.utility.ui.screens.AppUpdateDialog
import herz.cronos.utility.ui.screens.ArchiveDetailsScreen
import herz.cronos.utility.ui.screens.ArchiveViewerScreen
import herz.cronos.utility.ui.screens.BatchExtractScreen
import herz.cronos.utility.ui.screens.BrowserScreen
import herz.cronos.utility.ui.screens.BrowseRequest
import herz.cronos.utility.ui.screens.BrowseRequests
import herz.cronos.utility.ui.screens.DashboardScreen
import herz.cronos.utility.ui.screens.DownloadManagerScreen
import herz.cronos.utility.ui.screens.FileBrowserScreen
import herz.cronos.utility.ui.screens.FileManagerScreen
import herz.cronos.utility.ui.screens.FpsHudScreen
import herz.cronos.utility.ui.screens.GamesScreen
import herz.cronos.utility.ui.screens.InstalledAppsScreen
import herz.cronos.utility.ui.screens.LanTransferScreen
import herz.cronos.utility.ui.screens.OnboardingScreen
import herz.cronos.utility.ui.screens.SettingsScreen
import herz.cronos.utility.ui.screens.SpeedTestScreen
import herz.cronos.utility.ui.screens.TasksScreen
import herz.cronos.utility.ui.screens.VpnScreen
import herz.cronos.utility.ui.screens.ThemeScreen
import herz.cronos.utility.ui.theme.CronosBlue
import herz.cronos.utility.ui.theme.CronosCyan
import herz.cronos.utility.ui.theme.Danger
import herz.cronos.utility.ui.theme.TextPrimary
import herz.cronos.utility.ui.theme.TextSecondary
import herz.cronos.utility.util.XapkInstaller
import herz.cronos.utility.util.formatBytes
import herz.cronos.utility.viewmodel.CronosViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import herz.cronos.utility.data.CacheCleaner
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.platform.LocalConfiguration
import herz.cronos.utility.ui.components.CronosNavRail

private object Routes {
    const val Onboarding = "onboarding"
    const val Home = "home"
    const val Details = "details"
    const val Settings = "settings"
    const val Files = "files"
    const val ThemePicker = "theme"
    const val Lan = "lan"
    const val Vpn = "vpn"
    const val FpsHud = "fps_hud"
    const val Apps = "apps"
    const val Tasks = "tasks"
    const val Browser = "web_browser"
    const val Downloads = "download_manager"
    const val SpeedTest = "speedtest"
    const val Games = "games"

    fun browser(mode: BrowserMode) = "browser/${mode.name}"
}

private fun Context.findAppActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}

@Composable
fun CronosApp(viewModel: CronosViewModel = viewModel()) {
    val appContext = LocalContext.current
    remember { AppPrefs.load(appContext) }
    val extraction by viewModel.extraction.collectAsState()
    val batchState by BatchExtractor.state.collectAsState()
    val activeTransfer by LiveTaskStore.transfer.collectAsState()
    val activeCompression by LiveTaskStore.compression.collectAsState()
    val cacheProgress by CacheCleaner.progress.collectAsState()
    val pendingExternalArchive by ExternalArchiveBridge.pendingArchive.collectAsState()
    val xapkState by XapkInstaller.state.collectAsState()
    val animateNav = viewModel.settings.animations
    LaunchedEffect(animateNav) { MotionPrefs.enabled = animateNav }

    var wasRunning by remember { mutableStateOf(false) }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val percentNow = (extraction.fraction.coerceIn(0f, 1f) * 100f).toInt()
    val nav = rememberNavController()
    var archiveSheetPath by remember { mutableStateOf<String?>(null) }
    var batchSheetOpen by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var passwordDialog by remember { mutableStateOf(false) }
    var wrongPassword by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var noSpaceCheck by remember { mutableStateOf<CheckData?>(null) }
    var homeExitArmed by remember { mutableStateOf(false) }
    var availableUpdate by remember { mutableStateOf<AppUpdateInfo?>(null) }

    LaunchedEffect(Unit) {
        AppUpdater.cleanupInstalledApks(appContext)
        AppUpdater.checkForUpdate().onSuccess { update ->
            if (update != null) availableUpdate = update
        }
    }

    val backStack by nav.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route
    val currentTab: MainTab? = when (currentRoute) {
        Routes.Home -> MainTab.Home
        Routes.Files -> MainTab.Browse
        Routes.Games -> MainTab.Games
        Routes.Tasks -> MainTab.Tasks
        Routes.Settings -> MainTab.Settings
        else -> null
    }
    val hasActiveTasks = extraction.running || extraction.paused || batchState.running || activeTransfer != null || activeCompression != null || cacheProgress?.running == true
    KeepScreenOn(active = extraction.running || batchState.running || activeTransfer != null || activeCompression != null)

    LaunchedEffect(homeExitArmed) {
        if (homeExitArmed) {
            delay(2_000)
            homeExitArmed = false
        }
    }

    BackHandler(enabled = currentRoute == Routes.Home) {
        if (homeExitArmed) {
            appContext.findAppActivity()?.finish()
        } else {
            homeExitArmed = true
            scope.launch {
                snackbar.currentSnackbarData?.dismiss()
                snackbar.showSnackbar("Press back again to exit.", duration = SnackbarDuration.Short)
            }
        }
    }

    LaunchedEffect(pendingExternalArchive) {
        val archivePath = pendingExternalArchive ?: return@LaunchedEffect
        ExternalArchiveBridge.consume()
        archiveSheetPath = archivePath
    }

    val pendingBrowse = BrowseRequests.pending
    LaunchedEffect(pendingBrowse) {
        if (pendingBrowse != null) {
            archiveSheetPath = null
            batchSheetOpen = false
            openFilesTab(nav)
        }
    }

    val anyExtractionRunning = extraction.running || batchState.running
    val batchDoneCount = batchState.items.count {
        it.status != herz.cronos.utility.data.BatchStatus.Waiting &&
            it.status != herz.cronos.utility.data.BatchStatus.Working
    }
    val batchPercent = if (batchState.items.isNotEmpty()) {
        (batchDoneCount * 100) / batchState.items.size
    } else {
        0
    }

    LaunchedEffect(anyExtractionRunning) {
        if (anyExtractionRunning) {
            wasRunning = true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            runCatching { ExtractionService.start(appContext) }
        } else if (wasRunning) {
            wasRunning = false
            runCatching { ExtractionService.stop(appContext) }
            when {
                extraction.success -> ExtractionNotifications.finished(appContext, "Extraction complete", extraction.output)
                extraction.paused -> ExtractionNotifications.finished(appContext, "Extraction paused", "Open the app to resume.")
                extraction.errorMessage != null -> ExtractionNotifications.finished(appContext, "Extraction stopped", extraction.errorMessage.orEmpty())
                batchState.finished && batchState.items.isNotEmpty() -> ExtractionNotifications.finished(
                    appContext,
                    "Batch extraction finished",
                    "$batchDoneCount of ${batchState.items.size} archives processed.",
                )
            }
        }
    }

    LaunchedEffect(percentNow, extraction.running, batchDoneCount, batchState.running) {
        when {
            extraction.running -> ExtractionNotifications.update(
                appContext,
                percentNow,
                "$percentNow% · ${etaText(extraction.done, extraction.total, extraction.speed)}",
            )
            batchState.running -> ExtractionNotifications.update(
                appContext,
                batchPercent,
                "Batch: $batchDoneCount of ${batchState.items.size} archives done",
            )
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is UiEffect.OpenSetup -> {
                    // Always open in the unified Extract Archive popup (never the legacy full-screen setup)
                    if (archiveSheetPath != effect.check.archive) {
                        archiveSheetPath = effect.check.archive
                    }
                }
                is UiEffect.NoSpace -> noSpaceCheck = effect.check
                is UiEffect.PasswordNeeded -> {
                    wrongPassword = effect.wrong
                    password = ""
                    passwordDialog = true
                }
                is UiEffect.Message -> scope.launch { snackbar.showSnackbar(effect.text) }
                is UiEffect.ExtractionStarted -> {
                    if (archiveSheetPath == null) {
                        archiveSheetPath = viewModel.extraction.value.archive.ifBlank { viewModel.currentCheck?.archive }
                    }
                }
                is UiEffect.RestoreCompleted -> {
                    viewModel.resetExtraction()
                    scope.launch { snackbar.showSnackbar(effect.message) }
                    openFilesTab(nav)
                }
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        when {
            AppPrefs.themeMode == ThemeMode.PureMaterial -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
            AppPrefs.amoled && !AppPrefs.lightMode -> Box(Modifier.fillMaxSize().background(Color.Black))
            else -> LiquidBackground(animate = animateNav)
        }

        val configuration = LocalConfiguration.current
        val useNavRail = configuration.screenWidthDp >= 600
        var lastTab by remember { mutableStateOf(MainTab.Home) }
        if (currentTab != null) lastTab = currentTab

        val navHostContent: @Composable (Modifier) -> Unit = { hostMod ->
            NavHost(
                navController = nav,
                startDestination = remember { if (AppPrefs.onboardingCompleted) Routes.Home else Routes.Onboarding },
                modifier = hostMod,
                enterTransition = {
                    if (!animateNav) EnterTransition.None
                    else if (isMainTabRoute(initialState.destination.route) && isMainTabRoute(targetState.destination.route)) {
                        val dir = if (mainTabIndex(targetState.destination.route) >= mainTabIndex(initialState.destination.route)) 1 else -1
                        slideInHorizontally(tween(240, easing = FastOutSlowInEasing)) { dir * it / 4 } +
                            scaleIn(tween(240, easing = FastOutSlowInEasing), initialScale = 0.965f) +
                            fadeIn(tween(190))
                    } else cronosPushEnter()
                },
                exitTransition = {
                    if (!animateNav) ExitTransition.None
                    else if (isMainTabRoute(initialState.destination.route) && isMainTabRoute(targetState.destination.route)) {
                        val dir = if (mainTabIndex(targetState.destination.route) >= mainTabIndex(initialState.destination.route)) 1 else -1
                        slideOutHorizontally(tween(200, easing = FastOutSlowInEasing)) { -dir * it / 5 } +
                            scaleOut(tween(200, easing = FastOutSlowInEasing), targetScale = 0.98f) +
                            fadeOut(tween(150))
                    } else cronosPushExit()
                },
                popEnterTransition = {
                    if (!animateNav) EnterTransition.None
                    else if (isMainTabRoute(initialState.destination.route) && isMainTabRoute(targetState.destination.route)) {
                        val dir = if (mainTabIndex(targetState.destination.route) >= mainTabIndex(initialState.destination.route)) 1 else -1
                        slideInHorizontally(tween(240, easing = FastOutSlowInEasing)) { dir * it / 4 } +
                            scaleIn(tween(240, easing = FastOutSlowInEasing), initialScale = 0.965f) +
                            fadeIn(tween(190))
                    } else cronosPopEnter()
                },
                popExitTransition = {
                    if (!animateNav) ExitTransition.None
                    else if (isMainTabRoute(initialState.destination.route) && isMainTabRoute(targetState.destination.route)) {
                        val dir = if (mainTabIndex(targetState.destination.route) >= mainTabIndex(initialState.destination.route)) 1 else -1
                        slideOutHorizontally(tween(200, easing = FastOutSlowInEasing)) { -dir * it / 5 } +
                            scaleOut(tween(200, easing = FastOutSlowInEasing), targetScale = 0.98f) +
                            fadeOut(tween(150))
                    } else cronosPopExit()
                },
            ) {
                composable(Routes.Onboarding) {
                    OnboardingScreen(
                        onFinished = {
                            nav.navigate(Routes.Home) {
                                popUpTo(Routes.Onboarding) { inclusive = true }
                                launchSingleTop = true
                            }
                        },
                    )
                }
                composable(Routes.Home) {
                    DashboardScreen(
                        onOpenBrowse = { category, folder ->
                            BrowseRequests.pending = BrowseRequest(category, folder)
                            openFilesTab(nav)
                        },
                        onOpenSearch = {
                            BrowseRequests.pending = BrowseRequest(category = null, folder = null, focusSearch = true)
                            openFilesTab(nav)
                        },
                        onOpenExtract = { nav.navigate(Routes.browser(BrowserMode.Archive)) },
                        onOpenBackupApps = { nav.navigate(Routes.Apps) { launchSingleTop = true } },
                        onOpenLan = { nav.navigate(Routes.Lan) { launchSingleTop = true } },
                        onOpenVpn = { nav.navigate(Routes.Vpn) { launchSingleTop = true } },
                        onOpenFpsHud = { nav.navigate(Routes.FpsHud) { launchSingleTop = true } },
                        onOpenBrowser = { nav.navigate(Routes.Browser) { launchSingleTop = true } },
                        onOpenDownloads = { nav.navigate(Routes.Downloads) { launchSingleTop = true } },
                        onOpenSpeedTest = { nav.navigate(Routes.SpeedTest) { launchSingleTop = true } },
                        onOpenGames = { navigateTab(nav, MainTab.Games) },
                        onOpenArchive = { archiveSheetPath = it },
                    )
                }
                composable(Routes.Files) {
                    FileManagerScreen(
                        viewModel = viewModel,
                        onOpenArchive = { archiveSheetPath = it },
                        onOpenBatchExtract = { batchSheetOpen = true },
                        onBackToHome = { nav.popBackStack(Routes.Home, inclusive = false) },
                    )
                }
                composable(Routes.Games) {
                    GamesScreen(onOpenFpsHud = { nav.navigate(Routes.FpsHud) { launchSingleTop = true } })
                }
                composable(Routes.Tasks) {
                    TasksScreen(
                        viewModel = viewModel,
                        onOpenExtractScreen = {
                            val activePath = extraction.archive.ifBlank { viewModel.currentCheck?.archive }
                            if (!activePath.isNullOrBlank()) {
                                archiveSheetPath = activePath
                            }
                        },
                        onOpenBatchScreen = { batchSheetOpen = true },
                    )
                }
                composable(Routes.Settings) {
                    SettingsScreen(
                        viewModel = viewModel,
                        onOpenTheme = { nav.navigate(Routes.ThemePicker) },
                        onOpenVpn = { nav.navigate(Routes.Vpn) { launchSingleTop = true } },
                        onOpenFpsHud = { nav.navigate(Routes.FpsHud) { launchSingleTop = true } },
                    )
                }
                composable(Routes.browser(BrowserMode.Archive)) {
                    FileBrowserScreen(viewModel, BrowserMode.Archive, { nav.popBackStack() }) { }
                }
                composable(Routes.browser(BrowserMode.Folder)) {
                    FileBrowserScreen(viewModel, BrowserMode.Folder, { nav.popBackStack() }) { path ->
                        viewModel.applyOutputFolder(path)
                        nav.popBackStack()
                    }
                }
                composable(Routes.Details) { ArchiveDetailsScreen(viewModel) { nav.popBackStack() } }
                composable(Routes.ThemePicker) { ThemeScreen(viewModel = viewModel) { nav.popBackStack() } }
                composable(Routes.Lan) { LanTransferScreen { nav.popBackStack() } }
                composable(Routes.Vpn) { VpnScreen { nav.popBackStack() } }
                composable(Routes.FpsHud) { FpsHudScreen { nav.popBackStack() } }
                composable(Routes.Apps) { InstalledAppsScreen { nav.popBackStack() } }
                composable(Routes.Browser) {
                    BrowserScreen(
                        onBack = { nav.popBackStack() },
                        onOpenDownloads = { nav.navigate(Routes.Downloads) { launchSingleTop = true } },
                    )
                }
                composable(Routes.Downloads) { DownloadManagerScreen { nav.popBackStack() } }
                composable(Routes.SpeedTest) { SpeedTestScreen { nav.popBackStack() } }
            }
        }

        if (useNavRail) {
            Row(Modifier.fillMaxSize()) {
                AnimatedVisibility(visible = currentTab != null) {
                    CronosNavRail(
                        selected = currentTab ?: lastTab,
                        onSelect = { navigateTab(nav, it) },
                        hasActiveTasks = hasActiveTasks,
                    )
                }
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    navHostContent(Modifier.fillMaxSize())
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                navHostContent(Modifier.weight(1f))
                AnimatedVisibility(
                    visible = currentTab != null,
                    enter = if (animateNav) fadeIn(tween(180)) + slideInVertically(tween(220)) { it / 2 } + expandVertically(tween(200)) else EnterTransition.None,
                    exit = if (animateNav) fadeOut(tween(140)) + slideOutVertically(tween(180)) { it / 2 } + shrinkVertically(tween(180)) else ExitTransition.None,
                ) {
                    BottomNav(
                        selected = currentTab ?: lastTab,
                        onSelect = { navigateTab(nav, it) },
                        hasActiveTasks = hasActiveTasks,
                    )
                }
            }
        }
            val activeSheetArchive = archiveSheetPath
            if (activeSheetArchive != null && currentRoute != Routes.browser(BrowserMode.Folder)) {
                CronosBottomSheet(
                    onDismissRequest = { archiveSheetPath = null },
                    glow = CronosCyan,
                ) {
                    ArchiveViewerScreen(
                        viewModel = viewModel,
                        path = activeSheetArchive,
                        onBack = { archiveSheetPath = null },
                        onChooseFolder = { nav.navigate(Routes.browser(BrowserMode.Folder)) },
                        onDone = {
                            val outDir = viewModel.extraction.value.output.takeIf { it.isNotBlank() }
                            if (outDir != null) {
                                BrowseRequests.pending = BrowseRequest(folder = outDir)
                            }
                            archiveSheetPath = null
                            openFilesTab(nav)
                        },
                        asPopup = true,
                    )
                }
            }
            if (batchSheetOpen) {
                CronosBottomSheet(
                    onDismissRequest = { batchSheetOpen = false },
                    glow = CronosCyan,
                ) {
                    BatchExtractScreen(
                        viewModel = viewModel,
                        onBack = { batchSheetOpen = false },
                        onDone = {
                            batchSheetOpen = false
                            openFilesTab(nav)
                        },
                        asPopup = true,
                    )
                }
            }

        val snackbarBottom = if (currentTab != null) 104.dp else 16.dp
        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .safeDrawingPadding()
                .padding(start = 16.dp, end = 16.dp, bottom = snackbarBottom),
        )
        AnimatedVisibility(
            visible = viewModel.isChecking,
            enter = cronosOverlayEnter(),
            exit = cronosOverlayExit(),
        ) {
            CheckingOverlay()
        }
    }

    if (xapkState.active || xapkState.done || xapkState.error != null) {
        Dialog(onDismissRequest = { if (!xapkState.active) XapkInstaller.dismiss() }) {
            GlassModalCard(glow = if (xapkState.error != null) Danger else CronosCyan) {
                Text(
                    text = xapkState.title.ifBlank { "Installing app bundle" },
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = xapkState.error ?: xapkState.stage,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (xapkState.error != null) Danger else TextSecondary,
                )
                if (xapkState.active) {
                    Spacer(Modifier.height(12.dp))
                    LinearProgressIndicator(
                        progress = { xapkState.progress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                        color = CronosCyan,
                        trackColor = Color.White.copy(alpha = 0.08f),
                    )
                } else {
                    Spacer(Modifier.height(16.dp))
                    PrimaryButton(
                        text = if (xapkState.done) "Done" else "Close",
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { XapkInstaller.dismiss() },
                    )
                }
            }
        }
    }

    if (passwordDialog) {
        CronosBottomSheet(onDismissRequest = { passwordDialog = false; viewModel.cancelPassword() }, glow = CronosBlue) {
                Text("Archive password", style = MaterialTheme.typography.headlineSmall, color = TextPrimary)
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (wrongPassword) "That password did not unlock the archive. Try again." else "This archive is encrypted. The password stays on this device.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (wrongPassword) Danger else TextSecondary,
                )
                Spacer(Modifier.height(14.dp))
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Password", color = TextSecondary) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
                Spacer(Modifier.height(18.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton("Cancel", Modifier.weight(1f)) {
                        passwordDialog = false
                        viewModel.cancelPassword()
                    }
                    PrimaryButton("Unlock", Modifier.weight(1f), enabled = password.isNotEmpty()) {
                        val attempt = password
                        passwordDialog = false
                        password = ""
                        viewModel.retryPassword(attempt)
                    }
                }
        }
    }

    noSpaceCheck?.let { check ->
        CronosBottomSheet(onDismissRequest = { noSpaceCheck = null }, glow = Danger) {
                Text("Not enough room", style = MaterialTheme.typography.headlineSmall, color = TextPrimary)
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "The engine proved the plan before changing anything. Cronos will not start this extraction yet.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                )
                Spacer(Modifier.height(14.dp))
                PlanBar(check.plan.free, check.plan.needed, check.plan.keepFree, false)
                Spacer(Modifier.height(14.dp))
                SpaceRow("Free now", formatBytes(check.plan.free))
                SpaceRow("Archive peak needed", formatBytes(check.plan.needed))
                SpaceRow("Kept free (reserve)", formatBytes(check.plan.keepFree))
                SpaceRow("Total free required", formatBytes(check.plan.required))
                SpaceRow("Still needed", formatBytes((check.plan.required - check.plan.free).coerceAtLeast(0L)), true)
                if (check.plan.inPlaceNeeds > check.plan.normalNeeds) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Keeping the archive uses more room. Shrinking in place needs less.",
                        style = MaterialTheme.typography.bodySmall,
                        color = CronosCyan,
                    )
                }
                Spacer(Modifier.height(18.dp))
                PrimaryButton("Check again", Modifier.fillMaxWidth()) {
                    noSpaceCheck = null
                    viewModel.recheckCurrent()
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton("Open plan", Modifier.weight(1f)) {
                        noSpaceCheck = null
                        archiveSheetPath = check.archive
                    }
                    SecondaryButton("Pick another", Modifier.weight(1f)) {
                        noSpaceCheck = null
                        nav.navigate(Routes.browser(BrowserMode.Archive))
                    }
                }
        }
    }

    availableUpdate?.let { updateInfo ->
        AppUpdateDialog(
            info = updateInfo,
            onDismiss = { availableUpdate = null },
        )
    }
}

@Composable
private fun SpaceRow(label: String, value: String, danger: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = TextSecondary, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(10.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = if (danger) Danger else TextPrimary)
    }
}

private fun openFilesTab(nav: NavHostController) {
    if (nav.currentBackStackEntry?.destination?.route == Routes.Files) return
    nav.navigate(Routes.Files) {
        popUpTo(Routes.Home) { inclusive = false }
        launchSingleTop = true
    }
}

private fun navigateTab(nav: NavHostController, tab: MainTab) {
    val route = when (tab) {
        MainTab.Home -> Routes.Home
        MainTab.Browse -> Routes.Files
        MainTab.Games -> Routes.Games
        MainTab.Tasks -> Routes.Tasks
        MainTab.Settings -> Routes.Settings
    }
    nav.navigate(route) {
        popUpTo(Routes.Home) { inclusive = false }
        launchSingleTop = true
    }
}

private fun isMainTabRoute(route: String?): Boolean =
    route == Routes.Home || route == Routes.Files || route == Routes.Games ||
        route == Routes.Tasks || route == Routes.Settings

private fun mainTabIndex(route: String?): Int = when (route) {
    Routes.Home -> 0
    Routes.Files -> 1
    Routes.Games -> 2
    Routes.Tasks -> 3
    Routes.Settings -> 4
    else -> 0
}
