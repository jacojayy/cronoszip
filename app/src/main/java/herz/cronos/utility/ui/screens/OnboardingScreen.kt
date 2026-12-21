package herz.cronos.utility.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.QueryStats
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import herz.cronos.utility.R
import herz.cronos.utility.data.AppPrefs
import herz.cronos.utility.data.ShizukuHelper
import herz.cronos.utility.data.ThemeMode
import herz.cronos.utility.data.hasUsageStatsPermission
import herz.cronos.utility.ui.components.PrimaryButton
import herz.cronos.utility.ui.components.SecondaryButton
import herz.cronos.utility.ui.components.bounceClick
import herz.cronos.utility.ui.theme.CronosCyan
import herz.cronos.utility.ui.theme.GlassWhite
import herz.cronos.utility.ui.theme.Success
import herz.cronos.utility.ui.theme.TextPrimary
import herz.cronos.utility.ui.theme.TextSecondary
import herz.cronos.utility.ui.theme.Warning
import herz.cronos.utility.util.hasStorageAccess
import herz.cronos.utility.util.requestAllFilesAccess
import kotlinx.coroutines.launch
import kotlin.math.absoluteValue

@Composable
fun OnboardingScreen(
    onFinished: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(pageCount = { 3 })

    var refreshTick by remember { mutableIntStateOf(0) }
    var storageGranted by remember(refreshTick) { mutableStateOf(hasStorageAccess(context)) }
    var notifGranted by remember(refreshTick) {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED,
        )
    }
    var usageGranted by remember(refreshTick) { mutableStateOf(hasUsageStatsPermission(context)) }
    var shizukuRunning by remember(refreshTick) { mutableStateOf(ShizukuHelper.isRunning()) }
    var shizukuGranted by remember(refreshTick) { mutableStateOf(ShizukuHelper.hasPermission()) }

    val legacyStorageLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refreshTick++
    }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        refreshTick++
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshTick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun finishSetup() {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        AppPrefs.setOnboardingCompleted(context, true)
        onFinished()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 18.dp, vertical = 14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(CronosCyan.copy(alpha = 0.14f))
                    .border(0.8.dp, CronosCyan.copy(alpha = 0.34f), RoundedCornerShape(50))
                    .padding(horizontal = 11.dp, vertical = 5.dp),
            ) {
                Text(
                    text = "Step ${pagerState.currentPage + 1} of 3",
                    style = MaterialTheme.typography.labelSmall,
                    color = CronosCyan,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.weight(1f))
            if (pagerState.currentPage < 2) {
                Text(
                    text = "Skip",
                    style = MaterialTheme.typography.labelLarge,
                    color = TextSecondary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .bounceClick(pressedScale = 0.92f, onClick = ::finishSetup)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) { page ->
            val pageOffset = ((pagerState.currentPage - page) + pagerState.currentPageOffsetFraction).absoluteValue
            val scale = 1f - (pageOffset.coerceIn(0f, 1f) * 0.045f)
            val alpha = 1f - (pageOffset.coerceIn(0f, 1f) * 0.38f)

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        this.alpha = alpha
                    },
            ) {
                when (page) {
                    0 -> WelcomeStep()
                    1 -> PermissionsStep(
                        storageGranted = storageGranted,
                        notifGranted = notifGranted,
                        usageGranted = usageGranted,
                        shizukuRunning = shizukuRunning,
                        shizukuGranted = shizukuGranted,
                        onRequestStorage = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                requestAllFilesAccess(context)
                            } else {
                                legacyStorageLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.READ_EXTERNAL_STORAGE,
                                        Manifest.permission.WRITE_EXTERNAL_STORAGE,
                                    ),
                                )
                            }
                        },
                        onRequestNotif = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        },
                        onRequestUsage = {
                            runCatching {
                                context.startActivity(
                                    Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }
                        },
                        onRequestShizuku = {
                            if (ShizukuHelper.isRunning()) ShizukuHelper.requestPermission()
                            refreshTick++
                        },
                    )
                    else -> ReadyStep(
                        storageGranted = storageGranted,
                        amoled = AppPrefs.amoled,
                        lightMode = AppPrefs.lightMode,
                        themeMode = AppPrefs.themeMode,
                        customColor = AppPrefs.customThemeColor,
                        onSelectDarkGlass = {
                            AppPrefs.setLightMode(context, false)
                            AppPrefs.setAmoled(context, false)
                        },
                        onSelectAmoled = { AppPrefs.setAmoled(context, true) },
                        onSelectLight = { AppPrefs.setLightMode(context, true) },
                        onSelectThemeMode = { AppPrefs.setTheme(context, it) },
                        onSelectCustomColor = { AppPrefs.setCustomThemeColor(context, it) },
                    )
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            repeat(3) { index ->
                val active = pagerState.currentPage == index
                val width by animateDpAsState(
                    targetValue = if (active) 26.dp else 8.dp,
                    animationSpec = spring(dampingRatio = 0.72f, stiffness = 420f),
                    label = "dotWidth",
                )
                val color by animateColorAsState(
                    targetValue = if (active) CronosCyan else GlassWhite.copy(alpha = 0.22f),
                    animationSpec = tween(200),
                    label = "dotColor",
                )
                Box(
                    modifier = Modifier
                        .padding(horizontal = 4.dp)
                        .height(8.dp)
                        .width(width)
                        .clip(CircleShape)
                        .background(color)
                        .bounceClick(pressedScale = 0.88f) {
                            scope.launch { pagerState.animateScrollToPage(index) }
                        },
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (pagerState.currentPage > 0) {
                SecondaryButton(
                    text = "Back",
                    modifier = Modifier.weight(0.38f),
                ) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    scope.launch { pagerState.animateScrollToPage(pagerState.currentPage - 1) }
                }
            }
            val isLast = pagerState.currentPage == 2
            PrimaryButton(
                text = if (isLast) "Open Cronos" else "Continue",
                modifier = Modifier.weight(if (pagerState.currentPage > 0) 0.62f else 1f),
            ) {
                if (isLast) {
                    finishSetup()
                } else {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) }
                }
            }
        }
    }
}

@Composable
private fun WelcomeStep() {
    val pulse = rememberInfiniteTransition(label = "welcomePulse")
    val glowScale by pulse.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.07f,
        animationSpec = infiniteRepeatable(
            animation = tween(2200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "glowScale",
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Box(
                modifier = Modifier
                    .size(132.dp)
                    .graphicsLayer {
                        scaleX = glowScale
                        scaleY = glowScale
                    }
                    .clip(CircleShape)
                    .background(
                        Brush.radialGradient(
                            colors = listOf(CronosCyan.copy(alpha = 0.28f), Color.Transparent),
                        ),
                    ),
            )
            Box(
                modifier = Modifier
                    .size(92.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .background(
                        Brush.linearGradient(
                            listOf(CronosCyan.copy(alpha = 0.30f), CronosCyan.copy(alpha = 0.14f)),
                        ),
                    )
                    .border(1.3.dp, CronosCyan.copy(alpha = 0.55f), RoundedCornerShape(28.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    painter = painterResource(R.drawable.ic_cronos_logo),
                    contentDescription = "Cronos",
                    colorFilter = ColorFilter.tint(CronosCyan),
                    modifier = Modifier.requiredSize(120.dp),
                )
            }
        }

        Spacer(Modifier.height(24.dp))

        Text(
            text = "Cronos",
            style = MaterialTheme.typography.headlineLarge,
            color = TextPrimary,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "File manager and archive utility.",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 18.dp),
        )

        Spacer(Modifier.height(20.dp))

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WelcomeMiniPill(Icons.Rounded.Bolt, "Fast", CronosCyan)
            WelcomeMiniPill(Icons.Rounded.Storage, "Local", Success)
            WelcomeMiniPill(Icons.Rounded.Shield, "Private", CronosCyan)
        }

        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun WelcomeMiniPill(icon: ImageVector, label: String, accent: Color) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(accent.copy(alpha = 0.10f))
            .border(0.8.dp, accent.copy(alpha = 0.28f), RoundedCornerShape(50))
            .padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(14.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = TextPrimary,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun PermissionsStep(
    storageGranted: Boolean,
    notifGranted: Boolean,
    usageGranted: Boolean,
    shizukuRunning: Boolean,
    shizukuGranted: Boolean,
    onRequestStorage: () -> Unit,
    onRequestNotif: () -> Unit,
    onRequestUsage: () -> Unit,
    onRequestShizuku: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Permissions",
            style = MaterialTheme.typography.headlineSmall,
            color = TextPrimary,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "You can change these later in Settings.",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
        )
        Spacer(Modifier.height(14.dp))

        PermissionSetupRow(
            icon = Icons.Rounded.Storage,
            title = "All Files Access",
            badge = "Required",
            subtitle = "Browse and manage files.",
            granted = storageGranted,
            actionLabel = "Grant",
            onClick = onRequestStorage,
        )
        Spacer(Modifier.height(9.dp))

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            PermissionSetupRow(
                icon = Icons.Rounded.Notifications,
                title = "Notifications",
                badge = "Optional",
                subtitle = "Background task progress.",
                granted = notifGranted,
                actionLabel = "Allow",
                onClick = onRequestNotif,
            )
            Spacer(Modifier.height(9.dp))
        }

        PermissionSetupRow(
            icon = Icons.Rounded.QueryStats,
            title = "Usage Access",
            badge = "Optional",
            subtitle = "Per-app storage info.",
            granted = usageGranted,
            actionLabel = "Enable",
            onClick = onRequestUsage,
        )
        Spacer(Modifier.height(9.dp))

        PermissionSetupRow(
            icon = Icons.Rounded.Shield,
            title = "Shizuku Access",
            badge = "Optional",
            subtitle = "Access Android/data and app caches.",
            granted = shizukuGranted,
            actionLabel = if (shizukuRunning) "Authorize" else "Not running",
            enabled = shizukuRunning && !shizukuGranted,
            onClick = onRequestShizuku,
        )
        Spacer(Modifier.height(12.dp))
    }
}

private val onboardingSwatches = listOf(
    0xFF2F7CFF.toInt(),
    0xFF00C2FF.toInt(),
    0xFF7C4DFF.toInt(),
    0xFFFF4D8D.toInt(),
    0xFFFF6B6B.toInt(),
    0xFFFF9F43.toInt(),
    0xFF4ADE80.toInt(),
    0xFF14B8A6.toInt(),
)

@Composable
private fun ReadyStep(
    storageGranted: Boolean,
    amoled: Boolean,
    lightMode: Boolean,
    themeMode: ThemeMode,
    customColor: Int,
    onSelectDarkGlass: () -> Unit,
    onSelectAmoled: () -> Unit,
    onSelectLight: () -> Unit,
    onSelectThemeMode: (ThemeMode) -> Unit,
    onSelectCustomColor: (Int) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(14.dp))
        Box(
            modifier = Modifier
                .size(74.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Success.copy(alpha = 0.16f))
                .border(1.2.dp, Success.copy(alpha = 0.48f), RoundedCornerShape(24.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.CheckCircle,
                contentDescription = null,
                tint = Success,
                modifier = Modifier.size(36.dp),
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = "Ready",
            style = MaterialTheme.typography.headlineMedium,
            color = TextPrimary,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = if (storageGranted) "Choose how Cronos looks." else "Storage access can be granted later in Files.",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        Spacer(Modifier.height(16.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .onboardingGlass(18.dp)
                .border(0.8.dp, GlassWhite.copy(alpha = 0.09f), RoundedCornerShape(18.dp))
                .padding(14.dp),
        ) {
            Text(
                text = "Background",
                style = MaterialTheme.typography.titleSmall,
                color = TextPrimary,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OnboardingChoiceChip(
                    label = "Dark Glass",
                    selected = !amoled && !lightMode,
                    modifier = Modifier.weight(1f),
                    onClick = onSelectDarkGlass,
                )
                OnboardingChoiceChip(
                    label = "Pure Black",
                    selected = amoled && !lightMode,
                    modifier = Modifier.weight(1f),
                    onClick = onSelectAmoled,
                )
                OnboardingChoiceChip(
                    label = "Light",
                    selected = lightMode,
                    modifier = Modifier.weight(1f),
                    onClick = onSelectLight,
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .onboardingGlass(18.dp)
                .border(0.8.dp, GlassWhite.copy(alpha = 0.09f), RoundedCornerShape(18.dp))
                .padding(14.dp),
        ) {
            Text(
                text = "Accent",
                style = MaterialTheme.typography.titleSmall,
                color = TextPrimary,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OnboardingChoiceChip(
                    label = "Cronos",
                    selected = themeMode == ThemeMode.Cronos,
                    modifier = Modifier.weight(1f),
                    onClick = { onSelectThemeMode(ThemeMode.Cronos) },
                )
                OnboardingChoiceChip(
                    label = "Material You",
                    selected = themeMode == ThemeMode.Material,
                    modifier = Modifier.weight(1f),
                    onClick = { onSelectThemeMode(ThemeMode.Material) },
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OnboardingChoiceChip(
                    label = "Pure Material",
                    selected = themeMode == ThemeMode.PureMaterial,
                    modifier = Modifier.weight(1f),
                    onClick = { onSelectThemeMode(ThemeMode.PureMaterial) },
                )
                OnboardingChoiceChip(
                    label = "Custom",
                    selected = themeMode == ThemeMode.Custom,
                    modifier = Modifier.weight(1f),
                    onClick = { onSelectThemeMode(ThemeMode.Custom) },
                )
            }

            if (themeMode == ThemeMode.Custom) {
                Spacer(Modifier.height(12.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    items(onboardingSwatches, key = { it }) { argb ->
                        val picked = argb == customColor
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(Color(argb))
                                .border(
                                    width = if (picked) 2.5.dp else 1.dp,
                                    color = if (picked) TextPrimary else GlassWhite.copy(alpha = 0.25f),
                                    shape = CircleShape,
                                )
                                .bounceClick(pressedScale = 0.9f) { onSelectCustomColor(argb) },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (picked) {
                                Icon(Icons.Rounded.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun OnboardingChoiceChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(if (selected) CronosCyan.copy(alpha = 0.20f) else GlassWhite.copy(alpha = 0.05f))
            .border(
                width = if (selected) 1.2.dp else 0.8.dp,
                color = if (selected) CronosCyan else GlassWhite.copy(alpha = 0.14f),
                shape = shape,
            )
            .bounceClick(pressedScale = 0.96f, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) TextPrimary else TextSecondary,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun PermissionSetupRow(
    icon: ImageVector,
    title: String,
    badge: String,
    subtitle: String,
    granted: Boolean,
    actionLabel: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val accent by animateColorAsState(
        targetValue = if (granted) Success else CronosCyan,
        animationSpec = tween(220),
        label = "permAccent",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .onboardingGlass(16.dp)
            .border(
                0.9.dp,
                if (granted) Success.copy(alpha = 0.36f) else Color.White.copy(alpha = 0.08f),
                RoundedCornerShape(16.dp),
            )
            .bounceClick(enabled = !granted && enabled, pressedScale = 0.98f, onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(accent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (granted) Icons.Rounded.CheckCircle else icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.width(11.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.width(6.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(
                            if (badge == "Required") Warning.copy(alpha = 0.16f) else GlassWhite.copy(alpha = 0.08f),
                        )
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                ) {
                    Text(
                        text = badge,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (badge == "Required") Warning else TextSecondary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
            )
        }
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(
                    when {
                        granted -> Success.copy(alpha = 0.16f)
                        enabled -> CronosCyan.copy(alpha = 0.16f)
                        else -> GlassWhite.copy(alpha = 0.06f)
                    },
                )
                .padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            Text(
                text = if (granted) "Granted" else actionLabel,
                style = MaterialTheme.typography.labelSmall,
                color = when {
                    granted -> Success
                    enabled -> CronosCyan
                    else -> TextSecondary
                },
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

private fun Modifier.onboardingGlass(radius: Dp): Modifier =
    this
        .clip(RoundedCornerShape(radius))
        .background(GlassWhite.copy(alpha = 0.06f))
