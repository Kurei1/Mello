package com.mealbooker.app.ui.components

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mealbooker.app.data.pref.SecurePreferences
import com.mealbooker.app.data.update.InlineApkDownloadState
import com.mealbooker.app.data.update.MelloUpdateManager
import com.mealbooker.app.data.update.RemoteNotificationItem
import com.mealbooker.app.data.update.UpdateDownloadState
import com.mealbooker.app.data.update.WhatsNewInfo
import com.mealbooker.app.ui.theme.*
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private fun resolveAppLang(context: android.content.Context): String {
    val pref = SecurePreferences(context).appLanguage.lowercase(java.util.Locale.ROOT)
    val raw = if (pref.isBlank() || pref == "system") {
        java.util.Locale.getDefault().language.lowercase(java.util.Locale.ROOT)
    } else pref
    return when {
        raw.startsWith("ar") -> "ar"
        raw.startsWith("fr") -> "fr"
        else -> "en"
    }
}

@Composable
fun TopNotificationBannerQueue(
    notifications: List<RemoteNotificationItem>,
    isMuted: Boolean = false,
    modifier: Modifier = Modifier,
    onActionClick: ((actionType: String, url: String) -> Unit)? = null,
    onNotificationDismissed: ((String) -> Unit)? = null
) {
    if (isMuted) return
    val dismissedIds = remember { mutableStateListOf<String>() }
    val activeQueue = remember(notifications, dismissedIds.toList()) {
        notifications.filter { it.id !in dismissedIds && !it.isRead }.sortedBy { it.timestamp }
    }
    val currentNotif = activeQueue.firstOrNull()

    AnimatedContent(
        targetState = currentNotif,
        transitionSpec = {
            (slideInVertically { -it } + fadeIn(tween(250))).togetherWith(
                slideOutVertically { -it } + fadeOut(tween(200))
            )
        },
        label = "TopNotificationBannerTransition",
        modifier = modifier.fillMaxWidth()
    ) { notif ->
        if (notif != null) {
            TopNotificationBanner(
                notification = notif,
                onDismiss = {
                    dismissedIds.add(notif.id)
                    onNotificationDismissed?.invoke(notif.id)
                },
                onActionClick = onActionClick
            )
        }
    }
}

@Composable
fun TopNotificationBanner(
    notification: RemoteNotificationItem,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onActionClick: ((actionType: String, url: String) -> Unit)? = null
) {
    val context = LocalContext.current
    val lang = remember(context) { resolveAppLang(context) }
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val progress = remember(notification.id) { Animatable(1f) }
    val offsetX = remember(notification.id) { Animatable(0f) }
    val durationMillis = notification.durationSeconds.coerceAtLeast(2) * 1000

    LaunchedEffect(notification.id) {
        progress.snapTo(1f)
        progress.animateTo(0f, tween(durationMillis = durationMillis, easing = LinearEasing))
        onDismiss()
    }

    val (accentColor, accentSecondary, iconVector) = remember(notification.actionType) {
        when (notification.actionType.lowercase(java.util.Locale.US)) {
            "welcome" -> Triple(Color(0xFF38BDF8), Color(0xFF818CF8), Icons.Outlined.Celebration)
            "update" -> Triple(Color(0xFF00E676), Color(0xFF38BDF8), Icons.Outlined.SystemUpdate)
            "tip" -> Triple(Color(0xFFFFAB00), Color(0xFFF59E0B), Icons.Outlined.TipsAndUpdates)
            "warning" -> Triple(Color(0xFFFFAB00), Color(0xFFF97316), Icons.Outlined.WarningAmber)
            "error", "alert" -> Triple(Color(0xFFFF3366), Color(0xFFF43F5E), Icons.Outlined.ErrorOutline)
            "success" -> Triple(Color(0xFF10B981), Color(0xFF34D399), Icons.Outlined.CheckCircle)
            "sup", "support" -> Triple(Color(0xFFFF5376), Color(0xFFA855F7), Icons.Outlined.FavoriteBorder)
            "link" -> Triple(EmeraldLight, Color(0xFF38BDF8), Icons.AutoMirrored.Outlined.OpenInNew)
            else -> Triple(Color(0xFF38BDF8), Color(0xFF6366F1), Icons.Outlined.Campaign)
        }
    }

    val swipeThresholdPx = with(density) { 90.dp.toPx() }
    val dismissOffscreenPx = with(density) { 420.dp.toPx() }

    val locTitle = notification.localizedTitle(lang)
    val locMsg = notification.localizedMessage(lang)
    val locActionLabel = notification.localizedActionLabel(lang)
    val isSupportType = notification.actionType.equals("sup", ignoreCase = true) ||
        notification.actionType.equals("support", ignoreCase = true)

    fun triggerAction() {
        val targetUrl = notification.actionUrl.trim()
        if (onActionClick != null && (notification.actionType.equals("update", ignoreCase = true) || isSupportType)) {
            onActionClick(notification.actionType, targetUrl)
        } else if (targetUrl.isNotBlank()) {
            val validUrl = if (!targetUrl.startsWith("http://", ignoreCase = true) && !targetUrl.startsWith("https://", ignoreCase = true)) {
                "https://$targetUrl"
            } else targetUrl
            runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(validUrl)).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                    }
                )
            }
        } else if (onActionClick != null) {
            onActionClick(notification.actionType, targetUrl)
        }
        onDismiss()
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .offset { IntOffset(offsetX.value.roundToInt(), 0) }
            .pointerInput(notification.id) {
                detectHorizontalDragGestures(
                    onDragEnd = {
                        scope.launch {
                            if (abs(offsetX.value) > swipeThresholdPx) {
                                val target = if (offsetX.value > 0) dismissOffscreenPx else -dismissOffscreenPx
                                offsetX.animateTo(target, tween(150))
                                onDismiss()
                            } else {
                                offsetX.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow))
                            }
                        }
                    },
                    onHorizontalDrag = { _, dragAmount ->
                        scope.launch { offsetX.snapTo(offsetX.value + dragAmount) }
                    }
                )
            },
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.42f)),
        shadowElevation = 14.dp
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { triggerAction() }
                    .padding(horizontal = 11.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Left 46dp Frosted Square Icon Box
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(accentColor.copy(alpha = 0.28f), accentSecondary.copy(alpha = 0.16f))
                            )
                        )
                        .border(1.dp, accentColor.copy(alpha = 0.30f), RoundedCornerShape(13.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = iconVector,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(22.dp)
                    )
                    if (notification.badgeText.isNotBlank()) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(2.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(MaterialTheme.colorScheme.background.copy(alpha = 0.88f))
                                .border(0.8.dp, accentColor.copy(alpha = 0.45f), RoundedCornerShape(5.dp))
                                .padding(horizontal = 4.dp, vertical = 1.dp)
                        ) {
                            Text(
                                text = notification.badgeText,
                                fontSize = 8.sp,
                                fontWeight = FontWeight.Black,
                                color = accentColor,
                                lineHeight = 9.sp
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(11.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = locTitle,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.5.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (locMsg.isNotBlank()) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = locMsg,
                            fontSize = 11.8.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            lineHeight = 15.5.sp
                        )
                    }
                    if (notification.actionUrl.isNotBlank() || notification.actionType.equals("update", ignoreCase = true) || isSupportType) {
                        val buttonText = locActionLabel.ifBlank {
                            when {
                                notification.actionType.equals("update", ignoreCase = true) -> when (lang) {
                                    "ar" -> "تحميل التحديث"
                                    "fr" -> "Télécharger la mise à jour"
                                    else -> "Download Update"
                                }
                                isSupportType -> when (lang) {
                                    "ar" -> "دعم"
                                    "fr" -> "Soutenir"
                                    else -> "Support"
                                }
                                else -> when (lang) {
                                    "ar" -> "عرض التفاصيل"
                                    "fr" -> "Voir les détails"
                                    else -> "View Details"
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(5.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(accentColor.copy(alpha = 0.16f))
                                .clickable { triggerAction() }
                                .padding(horizontal = 7.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = buttonText,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = accentColor
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                            Icon(
                                imageVector = if (isSupportType) Icons.Outlined.FavoriteBorder else Icons.AutoMirrored.Outlined.OpenInNew,
                                contentDescription = null,
                                tint = accentColor,
                                modifier = Modifier.size(11.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(6.dp))

                // Circular Dismiss '✕' button
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                        .clickable { onDismiss() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Dismiss",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }

            // Bottom Gradient Countdown Bar
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.5.dp)
                    .background(accentColor.copy(alpha = 0.12f))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress.value.coerceIn(0f, 1f))
                        .fillMaxHeight()
                        .background(Brush.horizontalGradient(listOf(accentColor, accentSecondary)))
                )
            }
        }
    }
}

@Composable
fun MelloUpdateDialog(
    state: UpdateDownloadState,
    onDismiss: () -> Unit
) {
    if (state is UpdateDownloadState.Idle) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lang = remember { com.mealbooker.app.data.pref.SecurePreferences(context).appLanguage }

    Dialog(
        onDismissRequest = {
            if (state !is UpdateDownloadState.Downloading) {
                MelloUpdateManager.resetState()
                onDismiss()
            }
        },
        properties = DialogProperties(
            dismissOnBackPress = state !is UpdateDownloadState.Downloading,
            dismissOnClickOutside = state !is UpdateDownloadState.Downloading,
            usePlatformDefaultWidth = false
        )
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.9f),
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, BlueAccent.copy(alpha = 0.35f)),
            shadowElevation = 16.dp
        ) {
            Column(
                modifier = Modifier.padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                when (state) {
                    is UpdateDownloadState.LoadingMetadata -> {
                        CircularProgressIndicator(color = BlueLight)
                        Text(
                            when (lang) {
                                "ar" -> "جاري التحقق من التحديثات..."
                                "fr" -> "Vérification des mises à jour..."
                                else -> "Checking for updates..."
                            },
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    is UpdateDownloadState.ReadyToDownload -> {
                        Icon(Icons.Outlined.SystemUpdate, contentDescription = null, tint = BlueLight, modifier = Modifier.size(40.dp))
                        Text(
                            when (lang) {
                                "ar" -> "تحديث متوفر • ${state.versionName}"
                                "fr" -> "Mise à jour disponible • ${state.versionName}"
                                else -> "Update Available • ${state.versionName}"
                            },
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(state.formattedSize, fontSize = 12.sp, color = BlueLight, fontWeight = FontWeight.SemiBold)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 240.dp)
                                .verticalScroll(rememberScrollState())
                        ) {
                            Text(
                                state.releaseNotes,
                                fontSize = 12.5.sp,
                                lineHeight = 18.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(
                                onClick = {
                                    MelloUpdateManager.resetState()
                                    onDismiss()
                                },
                                modifier = Modifier.weight(1f).height(44.dp)
                            ) {
                                Text(
                                    when (lang) {
                                        "ar" -> "لاحقاً"
                                        "fr" -> "Plus tard"
                                        else -> "Later"
                                    }
                                )
                            }
                            Button(
                                onClick = {
                                    scope.launch {
                                        MelloUpdateManager.downloadUpdate(
                                            context = context,
                                            assetUrl = state.assetUrl,
                                            versionName = state.versionName,
                                            releaseNotes = state.releaseNotes
                                        )
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = BluePrimary),
                                modifier = Modifier.weight(1f).height(44.dp)
                            ) {
                                Text(
                                    when (lang) {
                                        "ar" -> "تنزيل"
                                        "fr" -> "Télécharger"
                                        else -> "Download"
                                    }
                                )
                            }
                        }
                    }
                    is UpdateDownloadState.Downloading -> {
                        Icon(Icons.Outlined.CloudDownload, contentDescription = null, tint = BlueLight, modifier = Modifier.size(36.dp))
                        Text(
                            when (lang) {
                                "ar" -> "جاري تنزيل التحديث (${state.percentage}%)"
                                "fr" -> "Téléchargement de la mise à jour (${state.percentage}%)"
                                else -> "Downloading Update (${state.percentage}%)"
                            },
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp
                        )
                        LinearProgressIndicator(
                            progress = { state.progressFraction },
                            color = BlueLight,
                            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(999.dp))
                        )
                        Text("${state.formattedDownloaded} / ${state.formattedTotal}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedButton(onClick = { MelloUpdateManager.cancelDownload(); onDismiss() }) {
                            Text(
                                when (lang) {
                                    "ar" -> "إلغاء"
                                    "fr" -> "Annuler"
                                    else -> "Cancel"
                                }
                            )
                        }
                    }
                    is UpdateDownloadState.ReadyToInstall -> {
                        Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = EmeraldLight, modifier = Modifier.size(40.dp))
                        Text(
                            when (lang) {
                                "ar" -> "جاهز للتثبيت ${state.versionName}"
                                "fr" -> "Prêt à installer ${state.versionName}"
                                else -> "Ready to Install ${state.versionName}"
                            },
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )
                        Button(
                            onClick = { MelloUpdateManager.installApk(context, state.apkFile, pendingVersion = state.versionName) },
                            colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                when (lang) {
                                    "ar" -> "تثبيت الآن"
                                    "fr" -> "Installer maintenant"
                                    else -> "Install Now"
                                }
                            )
                        }
                    }
                    is UpdateDownloadState.Error -> {
                        Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = RedError, modifier = Modifier.size(36.dp))
                        Text(
                            when (lang) {
                                "ar" -> "خطأ في التحديث"
                                "fr" -> "Erreur de mise à jour"
                                else -> "Update Error"
                            },
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )
                        Text(state.message, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                        Button(onClick = { MelloUpdateManager.resetState(); onDismiss() }) {
                            Text(
                                when (lang) {
                                    "ar" -> "إغلاق"
                                    "fr" -> "Fermer"
                                    else -> "Close"
                                }
                            )
                        }
                    }
                    UpdateDownloadState.Idle -> Unit
                }
            }
        }
    }
}

@Composable
fun MelloNotificationsDialog(
    notifications: List<RemoteNotificationItem>,
    isMuted: Boolean,
    onToggleMute: () -> Unit,
    onDeleteNotification: (String) -> Unit,
    onClearAll: () -> Unit,
    onActionClick: (actionType: String, url: String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val lang = remember(context) { resolveAppLang(context) }
    val titleText = when (lang) {
        "ar" -> "الإشعارات"
        "fr" -> "Notifications"
        else -> "Notifications"
    }
    val subtitleText = when {
        isMuted && lang == "ar" -> "لافتات التنبيهات مكتومة"
        isMuted && lang == "fr" -> "Bannières désactivées"
        isMuted -> "Pop-up banners muted"
        lang == "ar" -> "التنبيهات والتحديثات المباشرة نشطة"
        lang == "fr" -> "Alertes et mises à jour actives"
        else -> "Live alerts & updates active"
    }
    val clearAllText = when (lang) {
        "ar" -> "مسح الكل"
        "fr" -> "Tout effacer"
        else -> "Clear all"
    }
    val emptyText = when (lang) {
        "ar" -> "لا توجد إشعارات بعد"
        "fr" -> "Aucune notification"
        else -> "No notifications yet"
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .fillMaxHeight(0.82f),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(20.dp)
            ) {
                // Header Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (isMuted) Icons.Outlined.NotificationsOff else Icons.Outlined.Notifications,
                            contentDescription = titleText,
                            tint = if (isMuted) MaterialTheme.colorScheme.onSurfaceVariant else BlueLight,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = titleText,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onToggleMute, modifier = Modifier.size(36.dp)) {
                            Icon(
                                imageVector = if (isMuted) Icons.Outlined.NotificationsOff else Icons.Outlined.Notifications,
                                contentDescription = if (isMuted) "Unmute" else "Mute",
                                tint = if (isMuted) RedError else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "Close",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                // Subtitle / Clear All Row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = subtitleText,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (notifications.isNotEmpty()) {
                        Text(
                            text = clearAllText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = RedError,
                            modifier = Modifier.clickable { onClearAll() }
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                Spacer(modifier = Modifier.height(12.dp))

                if (notifications.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = Icons.Outlined.Notifications,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                                modifier = Modifier.size(48.dp)
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = emptyText,
                                fontSize = 14.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    val scope = rememberCoroutineScope()
                    val inlineDownloads by MelloUpdateManager.inlineDownloads.collectAsState()
                    val installedVersion = remember(context) { MelloUpdateManager.getInstalledVersion(context) }
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(notifications, key = { it.id }) { item ->
                            NotificationSheetCard(
                                item = item,
                                lang = lang,
                                installedVersion = installedVersion,
                                inlineState = inlineDownloads[item.id] ?: InlineApkDownloadState.Idle,
                                onDelete = { onDeleteNotification(item.id) },
                                onStartDownload = {
                                    scope.launch {
                                        MelloUpdateManager.downloadNotificationApk(context, item)
                                    }
                                },
                                onCancelDownload = {
                                    MelloUpdateManager.cancelInlineDownload(item.id)
                                },
                                onInstallApk = { apkFile ->
                                    MelloUpdateManager.installApk(
                                        context = context,
                                        apkFile = apkFile,
                                        pendingVersion = item.version,
                                        pendingNotes = item.localizedMessage(lang)
                                    )
                                },
                                onOpenUrl = { url ->
                                    val raw = url.trim().ifBlank { "https://github.com/Kurei1/Mello/releases" }
                                    val target = if (!raw.startsWith("http://", ignoreCase = true) && !raw.startsWith("https://", ignoreCase = true)) {
                                        "https://$raw"
                                    } else raw
                                    runCatching {
                                        context.startActivity(
                                            Intent(Intent.ACTION_VIEW, Uri.parse(target)).apply {
                                                flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                            }
                                        )
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NotificationSheetCard(
    item: RemoteNotificationItem,
    lang: String,
    installedVersion: String,
    inlineState: InlineApkDownloadState,
    onDelete: () -> Unit,
    onStartDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onInstallApk: (java.io.File) -> Unit,
    onOpenUrl: (String) -> Unit
) {
    val context = LocalContext.current
    val locTitle = item.localizedTitle(lang)
    val locMessage = item.localizedMessage(lang)
    val locActionLabel = item.localizedActionLabel(lang)
    val viewReleaseText = when (lang) {
        "ar" -> "عرض صفحة الإصدار"
        "fr" -> "Voir la page de version"
        else -> "View Release Page"
    }
    val downloadText = when (lang) {
        "ar" -> "تحميل"
        "fr" -> "Télécharger"
        else -> "Download"
    }
    val updateText = when (lang) {
        "ar" -> "تحديث"
        "fr" -> "Mettre à jour"
        else -> "Update"
    }
    val cancelText = when (lang) {
        "ar" -> "إلغاء"
        "fr" -> "Annuler"
        else -> "Cancel"
    }
    val downloadingPrefix = when (lang) {
        "ar" -> "جاري التحميل"
        "fr" -> "Téléchargement"
        else -> "Downloading"
    }
    val openText = when (lang) {
        "ar" -> "فتح"
        "fr" -> "Ouvrir"
        else -> "Open"
    }
    val timeStr = remember(item.timestamp) {
        val now = java.util.Calendar.getInstance()
        val msgCal = java.util.Calendar.getInstance().apply { timeInMillis = item.timestamp }
        val sameDay = now.get(java.util.Calendar.YEAR) == msgCal.get(java.util.Calendar.YEAR) &&
            now.get(java.util.Calendar.DAY_OF_YEAR) == msgCal.get(java.util.Calendar.DAY_OF_YEAR)
        val pattern = if (sameDay) "HH:mm" else "d MMM HH:mm"
        java.text.SimpleDateFormat(pattern, java.util.Locale.ENGLISH).format(java.util.Date(item.timestamp))
    }

    val (accentColor, iconVec) = remember(item.actionType) {
        when (item.actionType.lowercase(java.util.Locale.US)) {
            "welcome" -> BlueLight to Icons.Outlined.Celebration
            "update" -> Color(0xFF10B981) to Icons.Outlined.SystemUpdate
            "tip" -> Color(0xFFF59E0B) to Icons.Outlined.Lightbulb
            "warning" -> Color(0xFFF97316) to Icons.Outlined.WarningAmber
            "error", "alert" -> Color(0xFFEF4444) to Icons.Outlined.ErrorOutline
            "success" -> Color(0xFF10B981) to Icons.Outlined.CheckCircle
            "sup", "support" -> Color(0xFFFF5376) to Icons.Outlined.FavoriteBorder
            else -> BlueLight to Icons.Outlined.Info
        }
    }

    val isUpdateType = item.actionType.equals("update", ignoreCase = true)
    val isUpToDate = isUpdateType &&
        item.version.isNotBlank() &&
        !MelloUpdateManager.isNewerVersion(item.version, installedVersion)
    val cachedApk = remember(item.version, inlineState) {
        if (isUpdateType && !isUpToDate) {
            (inlineState as? InlineApkDownloadState.Downloaded)?.apkFile
                ?: MelloUpdateManager.getCachedApkForVersion(context, item.version)
        } else null
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.78f),
        border = BorderStroke(1.2.dp, accentColor.copy(alpha = 0.45f))
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(accentColor.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = iconVec,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = locTitle,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.5.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = if (item.version.isNotBlank()) "$timeStr • v${item.version}" else timeStr,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = accentColor.copy(alpha = 0.9f)
                    )
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(28.dp)) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = "Delete",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            if (locMessage.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = locMessage,
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.92f),
                    lineHeight = 18.sp
                )
            }

            if (isUpdateType) {
                Spacer(modifier = Modifier.height(10.dp))
                when {
                    isUpToDate -> {
                        OutlinedButton(
                            onClick = { onOpenUrl(item.actionUrl) },
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, accentColor.copy(alpha = 0.6f)),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            modifier = Modifier.height(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                                contentDescription = null,
                                tint = accentColor,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = viewReleaseText,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = accentColor
                            )
                        }
                    }
                    inlineState is InlineApkDownloadState.Downloading -> {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "$downloadingPrefix ${inlineState.percentage}% (${inlineState.formattedDownloaded} / ${inlineState.formattedTotal})",
                                    fontSize = 11.5.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = cancelText,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = RedError,
                                    modifier = Modifier.clickable { onCancelDownload() }
                                )
                            }
                            LinearProgressIndicator(
                                progress = { inlineState.progressFraction },
                                color = accentColor,
                                trackColor = accentColor.copy(alpha = 0.18f),
                                modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(999.dp))
                            )
                        }
                    }
                    cachedApk != null -> {
                        Button(
                            onClick = { onInstallApk(cachedApk) },
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            modifier = Modifier.height(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.SystemUpdate,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = updateText,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        }
                    }
                    else -> {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (inlineState is InlineApkDownloadState.Error) {
                                Text(
                                    text = inlineState.message,
                                    fontSize = 11.sp,
                                    color = RedError
                                )
                            }
                            Button(
                                onClick = onStartDownload,
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = BluePrimary),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                modifier = Modifier.height(34.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Download,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = locActionLabel.ifBlank { downloadText },
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                            }
                        }
                    }
                }
            } else if (item.actionUrl.isNotBlank()) {
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = { onOpenUrl(item.actionUrl) },
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = accentColor),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    modifier = Modifier.height(34.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = locActionLabel.ifBlank { openText },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
            }
        }
    }
}

@Composable
fun WhatsNewDialog(
    info: WhatsNewInfo,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val lang = remember(context) { resolveAppLang(context) }
    val whatsNewTitle = when (lang) {
        "ar" -> "الجديد في ميلو v${info.version}"
        "fr" -> "Nouveautés Mello v${info.version}"
        else -> "What's New in Mello v${info.version}"
    }
    val whatsNewSubtitle = when (lang) {
        "ar" -> "أحدث التحسينات والإصلاحات"
        "fr" -> "Dernières améliorations et correctifs"
        else -> "Latest improvements & fixes"
    }
    val gotItText = when (lang) {
        "ar" -> "حسناً"
        "fr" -> "Compris"
        else -> "Got it"
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(dismissOnBackPress = true, dismissOnClickOutside = true)
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, BlueAccent.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(BluePrimary.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AutoAwesome,
                            contentDescription = null,
                            tint = BlueLight,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Column {
                        Text(
                            text = whatsNewTitle,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.5.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = whatsNewSubtitle,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = info.notes,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f)
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))

                Button(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = BluePrimary),
                    modifier = Modifier.fillMaxWidth().height(42.dp)
                ) {
                    Text(gotItText, fontWeight = FontWeight.Bold, color = Color.White)
                }
            }
        }
    }
}

@Composable
fun BetaWelcomeDialog(
    version: String,
    onOpenFeedback: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val lang = remember(context) { resolveAppLang(context) }
    val amberAccent = Color(0xFFF59E0B)

    val title = when (lang) {
        "ar" -> "ميلو في وضع التجربة (Beta)"
        "fr" -> "Mello est en version Bêta"
        else -> "Mello is in Beta Mode"
    }
    val badgeText = "BETA v$version"
    val body = when (lang) {
        "ar" -> "شكراً لتجربتك النسخة التجريبية من ميلو! التطبيق حالياً في مرحلة الاختبار.\n\nإذا واجهت أي خطأ أو مشكلة، أو كانت لديك أفكار وميزات تود إضافتها، يرجى إرسالها مباشرة من قسم الملاحظات (Feedback) داخل التطبيق."
        "fr" -> "Merci d'essayer cette version bêta de Mello ! L'application est actuellement en phase de test.\n\nSi vous rencontrez un bug ou avez des idées de fonctionnalités, envoyez-les directement depuis la section Feedback dans l'application."
        else -> "Thanks for testing this Beta build of Mello! The app is currently in Beta mode.\n\nIf you find any bugs, glitches, or have feature ideas you'd like to see added, please send them through the in-app Feedback section."
    }
    val openFeedbackText = when (lang) {
        "ar" -> "فتح الملاحظات"
        "fr" -> "Ouvrir Feedback"
        else -> "Open Feedback"
    }
    val gotItText = when (lang) {
        "ar" -> "حسناً"
        "fr" -> "Compris"
        else -> "Got it"
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(dismissOnBackPress = true, dismissOnClickOutside = true)
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, amberAccent.copy(alpha = 0.50f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(amberAccent.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Science,
                            contentDescription = null,
                            tint = amberAccent,
                            modifier = Modifier.size(23.dp)
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Surface(
                            shape = RoundedCornerShape(99.dp),
                            color = amberAccent.copy(alpha = 0.16f),
                            border = BorderStroke(1.dp, amberAccent.copy(alpha = 0.40f))
                        ) {
                            Text(
                                text = badgeText,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = amberAccent,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                        Text(
                            text = title,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))

                Text(
                    text = body,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.90f)
                )

                Spacer(modifier = Modifier.height(4.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onOpenFeedback,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, amberAccent.copy(alpha = 0.55f)),
                        modifier = Modifier.weight(1f).height(42.dp)
                    ) {
                        Text(
                            text = openFeedbackText,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.5.sp,
                            color = amberAccent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Button(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = BluePrimary),
                        modifier = Modifier.weight(1f).height(42.dp)
                    ) {
                        Text(gotItText, fontWeight = FontWeight.Bold, color = Color.White)
                    }
                }
            }
        }
    }
}
