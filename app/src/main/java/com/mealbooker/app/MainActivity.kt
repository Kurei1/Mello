package com.mealbooker.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.fragment.app.FragmentActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.ConfirmationNumber
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mealbooker.app.data.pref.SecurePreferences
import com.mealbooker.app.data.update.MelloUpdateManager
import com.mealbooker.app.data.update.UpdateDownloadState
import com.mealbooker.app.ui.MainViewModel
import com.mealbooker.app.ui.components.MelloNotificationsDialog
import com.mealbooker.app.ui.components.MelloUpdateDialog
import com.mealbooker.app.ui.components.TopNotificationBannerQueue
import com.mealbooker.app.ui.screens.AccountScreen
import com.mealbooker.app.ui.screens.AgendaScreen
import com.mealbooker.app.ui.screens.HistoryScreen
import com.mealbooker.app.ui.screens.SettingsPage
import com.mealbooker.app.ui.theme.*
import kotlinx.coroutines.launch

sealed class Screen(val route: String, val icon: ImageVector) {
    object Agenda : Screen("agenda", Icons.Default.CalendarMonth)
    object History : Screen("history", Icons.Default.ConfirmationNumber)
    object Settings : Screen("settings", Icons.Default.Settings)
    object Notifications : Screen("notifications", Icons.Default.Settings)
}

class MainActivity : FragmentActivity() {

    private val requestNotificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        handleDebugTestIntent(intent)
    }

    private fun handleDebugTestIntent(intent: android.content.Intent?) {
        if (!BuildConfig.DEBUG) return
        if (intent?.getBooleanExtra("extra_test_book_notif", false) == true) {
            val prefs = SecurePreferences(this)
            val eval = com.mealbooker.app.actions.BookingAlertEvaluator.evaluateBlocking(this)
            com.mealbooker.app.service.NotificationHelper.showBookNowReminder(
                context = this,
                lang = prefs.appLanguage,
                isNetworkBack = false,
                urgentSummary = eval.formatUrgentSummary(prefs.appLanguage),
                urgentDateIsos = eval.urgentDateIsos
            )
            moveTaskToBack(true)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleDebugTestIntent(intent)
        if (savedInstanceState == null && Build.VERSION.SDK_INT >= 31) {
            val startMs = android.os.SystemClock.uptimeMillis()
            val contentView = findViewById<android.view.View>(android.R.id.content)
            contentView.viewTreeObserver.addOnPreDrawListener(
                object : android.view.ViewTreeObserver.OnPreDrawListener {
                    override fun onPreDraw(): Boolean {
                        return if (android.os.SystemClock.uptimeMillis() - startMs >= 1450L) {
                            contentView.viewTreeObserver.removeOnPreDrawListener(this)
                            true
                        } else {
                            false
                        }
                    }
                }
            )
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                requestNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        setContent {
            val context = LocalContext.current
            val prefs = remember { SecurePreferences(context) }
            var appThemeCode by remember { mutableStateOf(prefs.appTheme) }
            var termsAccepted by remember {
                mutableStateOf(com.mealbooker.app.ui.screens.TermsStore.isAccepted(context))
            }

            MealBookerTheme(themePreference = appThemeCode) {
                if (!termsAccepted) {
                    com.mealbooker.app.ui.screens.TermsDisclaimerScreen(
                        initialLang = prefs.appLanguage,
                        onLanguageSelected = { chosenLang ->
                            prefs.appLanguage = chosenLang
                        },
                        onAgree = { chosenLang ->
                            prefs.appLanguage = chosenLang
                            com.mealbooker.app.ui.screens.TermsStore.setAccepted(context)
                            termsAccepted = true
                        },
                        onDisagreeAndClose = {
                            finishAndRemoveTask()
                        }
                    )
                } else {
                    MainAppScreen(
                        onThemeChanged = { newTheme ->
                            appThemeCode = newTheme
                        }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun MainAppScreen(
    onThemeChanged: (String) -> Unit,
    mainViewModel: MainViewModel = viewModel()
) {
    val context = LocalContext.current
    val prefs = remember { SecurePreferences(context) }
    var appLanguageCode by remember { mutableStateOf(prefs.appLanguage) }

    val strings = remember(appLanguageCode) {
        Localization.getStrings(appLanguageCode)
    }

    val layoutDirection = if (strings.isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { 3 })
    val scope = rememberCoroutineScope()
    var settingsPage by remember { mutableStateOf(SettingsPage.Menu) }
    var openedSubPageFromHome by remember { mutableStateOf(false) }
    var lastBackPressMs by remember { mutableLongStateOf(0L) }
    val colors = MaterialTheme.colorScheme
    val inSettingsSubPage = pagerState.currentPage == 2 && settingsPage != SettingsPage.Menu
    val remoteNotifs by MelloUpdateManager.remoteNotifications.collectAsState()
    val isNotifsMuted by MelloUpdateManager.isMuted.collectAsState()
    val updateState by MelloUpdateManager.downloadState.collectAsState()
    var showRemoteNotifDialog by remember { mutableStateOf(false) }
    var whatsNewInfo by remember(context) { mutableStateOf(MelloUpdateManager.getWhatsNewIfUnseen(context)) }
    var showBetaWelcome by remember(context) { mutableStateOf(MelloUpdateManager.shouldShowBetaWelcome(context)) }
    val installedVersion = remember(context) { MelloUpdateManager.normalizeVersion(MelloUpdateManager.getInstalledVersion(context)) }
    var pendingFeedbackTicketId by remember { mutableStateOf<String?>(null) }
    val adminReplyAlert by com.mealbooker.app.data.feedback.ServerChecker.pendingAdminReplyAlert.collectAsState()
    val isOnline = rememberIsOnline(context)
    var offlineToastTrigger by remember { mutableIntStateOf(0) }
    var showOfflineToast by remember { mutableStateOf(false) }

    LaunchedEffect(isOnline, offlineToastTrigger) {
        if (isOnline) {
            showOfflineToast = false
        } else {
            showOfflineToast = true
            kotlinx.coroutines.delay(10_000L)
            showOfflineToast = false
        }
    }

    remember(context) {
        MelloUpdateManager.loadCached(context)
        true
    }

    LaunchedEffect(isOnline) {
        if (isOnline) {
            com.mealbooker.app.data.feedback.ServerChecker.registerMemberIfNeeded(context)
            MelloUpdateManager.fetchRemoteNotifications(context)
        }
    }

    LaunchedEffect(Unit) {
        MelloUpdateManager.fetchScrolledPhrases(context)
        val foundNew = MelloUpdateManager.fetchRemoteNotifications(context)
        com.mealbooker.app.service.RemoteNotifSyncWorker.scheduleNext(
            context,
            delayMinutes = if (foundNew) 5L * 60L else 30L,
            replace = foundNew
        )
        MelloUpdateManager.checkForUpdates(context, userInitiated = false)
        com.mealbooker.app.data.feedback.ServerChecker.silentCheckForResponsesIfDue(context, isFreshLaunch = true)
    }

    fun exitSettingsSubPage() {
        if (openedSubPageFromHome) {
            openedSubPageFromHome = false
            settingsPage = SettingsPage.Menu
            scope.launch { pagerState.scrollToPage(0) }
        } else {
            settingsPage = SettingsPage.Menu
        }
    }

    // Back from Tickets or Settings Menu -> Agenda
    BackHandler(enabled = pagerState.currentPage != 0 && !inSettingsSubPage) {
        scope.launch { pagerState.animateScrollToPage(0) }
    }

    // Back from Home (Agenda) -> Toast then exit on second press
    BackHandler(enabled = pagerState.currentPage == 0) {
        val now = System.currentTimeMillis()
        if (now - lastBackPressMs < 2000L) {
            (context as? Activity)?.finish()
        } else {
            lastBackPressMs = now
            Toast.makeText(context, strings.pressBackToExit, Toast.LENGTH_SHORT).show()
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
        Scaffold(
            bottomBar = {
                if (!inSettingsSubPage) {
                    NavigationBar(
                        containerColor = colors.surface,
                        contentColor = colors.onSurface,
                        tonalElevation = 0.dp
                    ) {
                        val tabs = remember(strings) {
                            listOf(
                                Triple(0, strings.agenda, Icons.Default.CalendarMonth),
                                Triple(1, strings.history, Icons.Default.ConfirmationNumber),
                                Triple(2, strings.settings, Icons.Default.Settings)
                            )
                        }

                        tabs.forEach { (pageIdx, title, icon) ->
                            val isSelected = pagerState.currentPage == pageIdx
                            NavigationBarItem(
                                selected = isSelected,
                                onClick = {
                                    if (pageIdx == 2) {
                                        openedSubPageFromHome = false
                                        settingsPage = SettingsPage.Menu
                                    }
                                    scope.launch { pagerState.animateScrollToPage(pageIdx) }
                                },
                                icon = { Icon(icon, contentDescription = title) },
                                label = {
                                    Text(
                                        title,
                                        fontSize = 11.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                    )
                                },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = BlueLight,
                                    selectedTextColor = BlueLight,
                                    unselectedIconColor = colors.onSurfaceVariant,
                                    unselectedTextColor = colors.onSurfaceVariant,
                                    indicatorColor = BlueSubtle
                                )
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Surface(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.background)
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)
                    .imePadding(),
                color = colors.background
            ) {
                androidx.compose.foundation.layout.Box(modifier = Modifier.fillMaxSize()) {
                    HorizontalPager(
                        state = pagerState,
                        beyondViewportPageCount = 1,
                        userScrollEnabled = !inSettingsSubPage,
                        modifier = Modifier.fillMaxSize()
                    ) { page ->
                        when (page) {
                            0 -> AgendaScreen(
                                mainViewModel = mainViewModel,
                                unreadNotifCount = remoteNotifs.count { !it.isRead },
                                onOpenNotificationsBell = { showRemoteNotifDialog = true },
                                onNavigateAppAccess = {
                                    openedSubPageFromHome = true
                                    settingsPage = SettingsPage.AppAccess
                                    scope.launch { pagerState.scrollToPage(2) }
                                },
                                onNavigateScheduler = {
                                    openedSubPageFromHome = true
                                    settingsPage = SettingsPage.Scheduler
                                    scope.launch { pagerState.scrollToPage(2) }
                                },
                                onNavigateCredentials = {
                                    openedSubPageFromHome = true
                                    settingsPage = SettingsPage.Credentials
                                    scope.launch { pagerState.scrollToPage(2) }
                                },
                                onOfflineBookAttempt = {
                                    offlineToastTrigger++
                                }
                            )
                            1 -> HistoryScreen(mainViewModel = mainViewModel)
                            2 -> AccountScreen(
                                currentPage = settingsPage,
                                onPageChange = {
                                    if (it != SettingsPage.Menu) openedSubPageFromHome = false
                                    if (it != SettingsPage.Feedback) pendingFeedbackTicketId = null
                                    settingsPage = it
                                },
                                onBackFromSubPage = {
                                    pendingFeedbackTicketId = null
                                    exitSettingsSubPage()
                                },
                                onLanguageChanged = { newCode ->
                                    appLanguageCode = newCode
                                },
                                onThemeChanged = onThemeChanged,
                                initialFeedbackTicketId = pendingFeedbackTicketId
                            )
                        }
                    }

                    AnimatedVisibility(
                        visible = showOfflineToast,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut(),
                        modifier = Modifier.align(androidx.compose.ui.Alignment.TopCenter)
                    ) {
                        OfflineStatusBanner(
                            langCode = appLanguageCode,
                            onDismiss = { showOfflineToast = false }
                        )
                    }

                    adminReplyAlert?.let { alert ->
                        Surface(
                            modifier = Modifier
                                .align(androidx.compose.ui.Alignment.TopCenter)
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                                .fillMaxWidth(),
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                            color = com.mealbooker.app.ui.theme.EmeraldPrimary,
                            shadowElevation = 8.dp,
                            onClick = {
                                com.mealbooker.app.data.feedback.ServerChecker.dismissAdminReplyAlert()
                                pendingFeedbackTicketId = alert.ticketId
                                openedSubPageFromHome = pagerState.currentPage != 2
                                settingsPage = SettingsPage.Feedback
                                scope.launch { pagerState.scrollToPage(2) }
                            }
                        ) {
                            androidx.compose.foundation.layout.Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween
                            ) {
                                androidx.compose.foundation.layout.Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = when (appLanguageCode) {
                                            "ar" -> "ردّ المطور على تذكرتك"
                                            "fr" -> "Le développeur a répondu à votre ticket"
                                            else -> "The developer has responded to your feedback"
                                        },
                                        color = androidx.compose.ui.graphics.Color.White,
                                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                                        fontSize = 13.5.sp
                                    )
                                    if (alert.preview.isNotBlank()) {
                                        Text(
                                            text = alert.preview,
                                            color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.9f),
                                            fontSize = 12.sp,
                                            maxLines = 1
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { com.mealbooker.app.data.feedback.ServerChecker.dismissAdminReplyAlert() }
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Dismiss",
                                        tint = androidx.compose.ui.graphics.Color.White
                                    )
                                }
                            }
                        }
                    }

                    TopNotificationBannerQueue(
                        notifications = remoteNotifs,
                        isMuted = isNotifsMuted,
                        modifier = Modifier.align(androidx.compose.ui.Alignment.TopCenter),
                        onActionClick = { actionType, _ ->
                            when (actionType.lowercase(java.util.Locale.US)) {
                                "update" -> scope.launch {
                                    MelloUpdateManager.checkForUpdates(context, userInitiated = true)
                                }
                                "sup", "support" -> {
                                    openedSubPageFromHome = false
                                    settingsPage = SettingsPage.Support
                                    scope.launch { pagerState.scrollToPage(2) }
                                }
                            }
                        },
                        onNotificationDismissed = { id ->
                            MelloUpdateManager.markNotificationRead(context, id)
                        }
                    )
                }

                if (updateState !is UpdateDownloadState.Idle) {
                    MelloUpdateDialog(
                        state = updateState,
                        onDismiss = { MelloUpdateManager.resetState() }
                    )
                }

                whatsNewInfo?.let { info ->
                    com.mealbooker.app.ui.components.WhatsNewDialog(
                        info = info,
                        onDismiss = {
                            MelloUpdateManager.markWhatsNewSeen(context, info.version)
                            whatsNewInfo = null
                        }
                    )
                }

                if (whatsNewInfo == null && showBetaWelcome) {
                    com.mealbooker.app.ui.components.BetaWelcomeDialog(
                        version = installedVersion,
                        onOpenFeedback = {
                            MelloUpdateManager.markBetaWelcomeSeen(context)
                            showBetaWelcome = false
                            openedSubPageFromHome = false
                            settingsPage = SettingsPage.Feedback
                            scope.launch { pagerState.scrollToPage(2) }
                        },
                        onDismiss = {
                            MelloUpdateManager.markBetaWelcomeSeen(context)
                            showBetaWelcome = false
                        }
                    )
                }

                if (showRemoteNotifDialog) {
                    LaunchedEffect(Unit) {
                        MelloUpdateManager.markAllNotificationsRead(context)
                    }
                    MelloNotificationsDialog(
                        notifications = remoteNotifs,
                        isMuted = isNotifsMuted,
                        onToggleMute = { MelloUpdateManager.toggleMute(context) },
                        onDeleteNotification = { id -> MelloUpdateManager.deleteNotification(context, id) },
                        onClearAll = { MelloUpdateManager.clearAllNotifications(context) },
                        onActionClick = { actionType, _ ->
                            if (actionType.equals("update", ignoreCase = true)) {
                                scope.launch {
                                    MelloUpdateManager.checkForUpdates(context, userInitiated = true)
                                }
                            }
                        },
                        onDismiss = { showRemoteNotifDialog = false }
                    )
                }
            }
        }
    }
}

@Composable
private fun rememberIsOnline(context: Context): Boolean {
    fun checkNow(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    var isOnline by remember { mutableStateOf(checkNow()) }

    DisposableEffect(context) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (cm == null) {
            onDispose { }
        } else {
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    isOnline = checkNow()
                }
                override fun onLost(network: Network) {
                    isOnline = checkNow()
                }
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    isOnline = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                }
            }
            try {
                cm.registerDefaultNetworkCallback(callback)
            } catch (_: Exception) {
                isOnline = checkNow()
            }
            onDispose {
                try { cm.unregisterNetworkCallback(callback) } catch (_: Exception) {}
            }
        }
    }
    return isOnline
}

@Composable
private fun OfflineStatusBanner(
    langCode: String,
    onDismiss: () -> Unit = {}
) {
    val amberText = Color(0xFFFBBF24)
    val amberBorder = Color(0xFFF59E0B).copy(alpha = 0.65f)
    val amberBg = Color(0xFF451A03).copy(alpha = 0.96f)
    val title = when (langCode) {
        "ar" -> "غير متصل بالإنترنت"
        "fr" -> "Hors ligne"
        else -> "Offline"
    }
    val subtitle = when (langCode) {
        "ar" -> "يمكنك ضبط إعداداتك وجدولك، لكن الحجز يتطلب إنترنت (بروقرس يحتاج اتصالاً)."
        "fr" -> "Vous pouvez configurer votre planning, mais la réservation nécessite Internet (PROGRES)."
        else -> "You can set up your schedule, but booking requires internet (PROGRES needs a connection)."
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        shape = RoundedCornerShape(14.dp),
        color = amberBg,
        border = BorderStroke(1.dp, amberBorder),
        shadowElevation = 10.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 6.dp, top = 9.dp, bottom = 9.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Default.WifiOff,
                contentDescription = null,
                tint = amberText,
                modifier = Modifier.size(18.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = amberText,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                )
                Text(
                    text = subtitle,
                    color = Color(0xFFFEF3C7),
                    fontSize = 11.sp,
                    lineHeight = 14.sp
                )
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(28.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = null,
                    tint = amberText.copy(alpha = 0.85f),
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}
