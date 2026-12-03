package com.mealbooker.app.ui.screens

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.MediaController
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.StarHalf
import androidx.compose.material.icons.filled.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mealbooker.app.data.feedback.*
import com.mealbooker.app.data.pref.SecurePreferences
import com.mealbooker.app.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class FeedbackView {
    List, NewTicket, Chat
}

@Composable
fun FeedbackScreen(
    onBack: () -> Unit,
    initialTicketId: String? = null,
    initialCategory: TicketCategory? = null
) {
    val context = LocalContext.current
    val prefs = remember { SecurePreferences(context) }
    val lang = prefs.appLanguage
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current

    val cachedInitial = remember { ServerChecker.getCachedTickets(context) }
    val initialMatch = remember(initialTicketId) {
        initialTicketId?.let { tid -> cachedInitial.firstOrNull { it.id == tid } }
    }
    var view by remember {
        mutableStateOf(
            when {
                initialMatch != null -> FeedbackView.Chat
                initialCategory != null -> FeedbackView.NewTicket
                cachedInitial.isEmpty() -> FeedbackView.NewTicket
                else -> FeedbackView.List
            }
        )
    }
    var tickets by remember { mutableStateOf(cachedInitial) }
    var isLoading by remember { mutableStateOf(cachedInitial.isEmpty()) }
    var selectedTicket by remember { mutableStateOf<FeedbackTicket?>(initialMatch) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var isDeleting by remember { mutableStateOf(false) }
    val inSelectionMode = selectedIds.isNotEmpty()

    LaunchedEffect(initialTicketId) {
        if (!initialTicketId.isNullOrBlank()) {
            val match = tickets.firstOrNull { it.id == initialTicketId }
                ?: ServerChecker.getCachedTickets(context).firstOrNull { it.id == initialTicketId }
            if (match != null) {
                selectedTicket = match
                view = FeedbackView.Chat
            }
        }
    }

    // Force-refresh statuses & replies whenever entering Feedback so user sees latest admin updates immediately
    LaunchedEffect(Unit) {
        val loaded = ServerChecker.silentCheckForResponsesIfDue(context, force = true)
        tickets = loaded
        selectedTicket?.let { cur ->
            loaded.firstOrNull { it.id == cur.id }?.let { selectedTicket = it }
        }
        isLoading = false
        if (loaded.isEmpty() && view == FeedbackView.List) {
            view = FeedbackView.NewTicket
        }
    }

    BackHandler {
        when (view) {
            FeedbackView.Chat -> {
                selectedTicket = null
                view = FeedbackView.List
            }
            FeedbackView.NewTicket -> {
                if (tickets.isEmpty()) onBack() else view = FeedbackView.List
            }
            FeedbackView.List -> {
                if (inSelectionMode) selectedIds = emptySet() else onBack()
            }
        }
    }

    val titleFeedback = when (lang) {
        "ar" -> "الدعم والملاحظات"
        "fr" -> "Support & Avis"
        else -> "Feedback & Tickets"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .padding(16.dp)
    ) {
        when (view) {
            FeedbackView.List -> {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (inSelectionMode) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { selectedIds = emptySet() }, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Default.Close, contentDescription = "Cancel selection", tint = colors.onBackground)
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                when (lang) {
                                    "ar" -> "${selectedIds.size} محدد"
                                    "fr" -> "${selectedIds.size} sélectionné(s)"
                                    else -> "${selectedIds.size} selected"
                                },
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp,
                                color = colors.onBackground
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            TextButton(
                                onClick = {
                                    selectedIds = if (selectedIds.size == tickets.size) {
                                        emptySet()
                                    } else {
                                        tickets.map { it.id }.toSet()
                                    }
                                }
                            ) {
                                Text(
                                    if (selectedIds.size == tickets.size) {
                                        when (lang) { "ar" -> "إلغاء الكل"; "fr" -> "Aucun"; else -> "None" }
                                    } else {
                                        when (lang) { "ar" -> "تحديد الكل"; "fr" -> "Tout"; else -> "All" }
                                    },
                                    fontSize = 12.sp,
                                    color = BlueLight
                                )
                            }
                            Button(
                                onClick = { if (selectedIds.isNotEmpty()) showDeleteConfirm = true },
                                enabled = selectedIds.isNotEmpty() && !isDeleting,
                                colors = ButtonDefaults.buttonColors(containerColor = RedError),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete", modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    when (lang) { "ar" -> "حذف"; "fr" -> "Supprimer"; else -> "Delete" },
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = colors.onBackground)
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(titleFeedback, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = colors.onBackground)
                        }
                        Button(
                            onClick = { view = FeedbackView.NewTicket },
                            colors = ButtonDefaults.buttonColors(containerColor = BluePrimary),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                when (lang) { "ar" -> "تذكرة جديدة"; "fr" -> "Nouveau"; else -> "New Ticket" },
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                if (isLoading) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = BlueLight)
                    }
                } else if (tickets.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            when (lang) { "ar" -> "لا توجد تذاكر بعد"; "fr" -> "Aucun ticket"; else -> "No tickets yet" },
                            color = colors.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(tickets, key = { it.id }) { ticket ->
                            val isSelected = ticket.id in selectedIds
                            TicketSummaryCard(
                                ticket = ticket,
                                lang = lang,
                                colors = colors,
                                inSelectionMode = inSelectionMode,
                                isSelected = isSelected,
                                onClick = {
                                    if (inSelectionMode) {
                                        selectedIds = if (isSelected) selectedIds - ticket.id else selectedIds + ticket.id
                                    } else {
                                        selectedTicket = ticket
                                        view = FeedbackView.Chat
                                    }
                                },
                                onLongClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    selectedIds = if (isSelected) selectedIds - ticket.id else selectedIds + ticket.id
                                }
                            )
                        }
                    }
                }
            }

            FeedbackView.NewTicket -> {
                NewTicketView(
                    lang = lang,
                    colors = colors,
                    initialCategory = initialCategory,
                    onBack = {
                        if (tickets.isEmpty()) onBack() else view = FeedbackView.List
                    },
                    onCreated = { created ->
                        tickets = listOf(created) + tickets.filter { it.id != created.id }
                        selectedTicket = created
                        view = FeedbackView.Chat
                    }
                )
            }

            FeedbackView.Chat -> {
                val activeTicket = selectedTicket
                if (activeTicket != null) {
                    TicketChatView(
                        ticket = activeTicket,
                        lang = lang,
                        colors = colors,
                        onTicketUpdated = { updated ->
                            selectedTicket = updated
                            tickets = listOf(updated) + tickets.filter { it.id != updated.id }
                        },
                        onBack = {
                            selectedTicket = null
                            view = FeedbackView.List
                            tickets = ServerChecker.getCachedTickets(context)
                        },
                        onDeleted = {
                            tickets = tickets.filterNot { it.id == activeTicket.id }
                            selectedTicket = null
                            view = FeedbackView.List
                        }
                    )
                }
            }
        }
    }

    if (showDeleteConfirm) {
        val toDeleteIds = selectedIds
        val count = toDeleteIds.size
        AlertDialog(
            onDismissRequest = { if (!isDeleting) showDeleteConfirm = false },
            title = {
                Text(
                    when (lang) {
                        "ar" -> "حذف التذاكر؟"
                        "fr" -> "Supprimer les tickets ?"
                        else -> if (count == 1) "Delete ticket?" else "Delete $count tickets?"
                    }
                )
            },
            text = {
                Text(
                    when (lang) {
                        "ar" -> "سيتم حذف $count تذكرة نهائياً."
                        "fr" -> "Supprimer définitivement $count ticket(s) ?"
                        else -> "This will permanently delete $count selected ticket${if (count == 1) "" else "s"}."
                    }
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !isDeleting,
                    onClick = {
                        isDeleting = true
                        val targets = tickets.filter { it.id in toDeleteIds }
                        scope.launch {
                            for (t in targets) {
                                ServerChecker.deleteTicket(context, t)
                            }
                            tickets = tickets.filterNot { it.id in toDeleteIds }
                            selectedIds = emptySet()
                            isDeleting = false
                            showDeleteConfirm = false
                        }
                    }
                ) {
                    Text(
                        when (lang) { "ar" -> "حذف"; "fr" -> "Supprimer"; else -> "Delete" },
                        color = RedError,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(enabled = !isDeleting, onClick = { showDeleteConfirm = false }) {
                    Text(when (lang) { "ar" -> "إلغاء"; "fr" -> "Annuler"; else -> "Cancel" })
                }
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TicketSummaryCard(
    ticket: FeedbackTicket,
    lang: String,
    colors: ColorScheme,
    inSelectionMode: Boolean = false,
    isSelected: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {}
) {
    val statusColor = when (ticket.status) {
        TicketStatus.OPEN -> BlueLight
        TicketStatus.REPLIED -> EmeraldLight
        TicketStatus.CLOSED -> colors.onSurfaceVariant
    }
    val statusBg = when (ticket.status) {
        TicketStatus.OPEN -> BlueSubtle
        TicketStatus.REPLIED -> EmeraldSubtle
        TicketStatus.CLOSED -> colors.surfaceVariant
    }
    val dateStr = remember(ticket.updatedAt, lang) {
        val loc = when (lang) {
            "ar" -> Locale("ar")
            "fr" -> Locale.FRENCH
            else -> Locale.ENGLISH
        }
        SimpleDateFormat("dd MMM, HH:mm", loc).format(Date(ticket.updatedAt))
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (isSelected) BlueSubtle.copy(alpha = 0.75f) else colors.surface)
            .border(
                BorderStroke(if (isSelected) 1.5.dp else 1.dp, if (isSelected) BlueAccent else colors.outline),
                RoundedCornerShape(14.dp)
            )
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f).padding(end = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (inSelectionMode) {
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .clip(CircleShape)
                            .background(if (isSelected) BlueLight else Color.Transparent)
                            .border(
                                BorderStroke(2.dp, if (isSelected) BlueLight else colors.onSurfaceVariant.copy(alpha = 0.6f)),
                                CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isSelected) {
                            Icon(
                                Icons.Default.Check,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }
                }
                Text(
                    ticket.subject.ifBlank { ticket.id },
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = if (ticket.subject.isNotBlank()) colors.onSurface else BlueLight,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(colors.surfaceVariant)
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(ticket.category.label(lang), fontSize = 10.5.sp, color = colors.onSurface)
                }
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(statusBg)
                    .padding(horizontal = 8.dp, vertical = 2.dp)
            ) {
                Text(ticket.status.label(lang), fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = statusColor)
            }
        }
        if (ticket.lastMessage.isNotBlank()) {
            Text(
                ticket.lastMessage,
                fontSize = 12.5.sp,
                color = colors.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                if (ticket.subject.isNotBlank()) "${ticket.id} • $dateStr" else dateStr,
                fontSize = 10.5.sp,
                color = colors.onSurfaceVariant
            )
            if (ticket.status == TicketStatus.OPEN && ticket.backend == FeedbackBackend.FIREBASE_FIRESTORE) {
                Text(
                    when (lang) {
                        "ar" -> "الرد خلال 3 أيام عمل"
                        "fr" -> "Réponse sous 3 jours ouvrés"
                        else -> "Response within 3 business days"
                    },
                    fontSize = 10.5.sp,
                    color = BlueLight.copy(alpha = 0.85f)
                )
            }
        }
    }
}

@Composable
private fun NewTicketView(
    lang: String,
    colors: ColorScheme,
    initialCategory: TicketCategory? = null,
    onBack: () -> Unit,
    onCreated: (FeedbackTicket) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val deviceSummary = remember { DeviceInfoHelper.currentDeviceSummary() }

    var category by remember(initialCategory) { mutableStateOf(initialCategory ?: TicketCategory.BUG) }
    var subject by remember { mutableStateOf("") }
    var reviewRating by remember { mutableFloatStateOf(0f) }
    var message by remember { mutableStateOf("") }
    var attachmentUri by remember { mutableStateOf<Uri?>(null) }
    var attachmentLabel by remember { mutableStateOf("") }
    var isSubmitting by remember { mutableStateOf(false) }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val mime = context.contentResolver.getType(uri).orEmpty().lowercase(Locale.US)
        if (!mime.startsWith("image/") && !mime.startsWith("video/")) {
            Toast.makeText(
                context,
                when (lang) {
                    "ar" -> "يُسمح بالصور والفيديوهات فقط"
                    "fr" -> "Images et vidéos uniquement"
                    else -> "Only images and videos are allowed"
                },
                Toast.LENGTH_LONG
            ).show()
            return@rememberLauncherForActivityResult
        }
        var name = "media"
        var size = -1L
        context.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val si = c.getColumnIndex(OpenableColumns.SIZE)
            if (c.moveToFirst()) {
                if (ni >= 0) name = c.getString(ni) ?: "media"
                if (si >= 0) size = c.getLong(si)
            }
        }
        if (size > ServerChecker.MAX_ATTACHMENT_BYTES) {
            Toast.makeText(
                context,
                when (lang) {
                    "ar" -> "الحد الأقصى للملف هو 5 ميغابايت"
                    "fr" -> "Taille max : 5 Mo"
                    else -> "File must be 5 MB or smaller"
                },
                Toast.LENGTH_LONG
            ).show()
            return@rememberLauncherForActivityResult
        }
        attachmentUri = uri
        val mbText = if (size > 0) String.format(Locale.US, " (%.2f MB)", size / (1024f * 1024f)) else ""
        attachmentLabel = "$name$mbText"
    }

    val scrollState = rememberScrollState()
    LaunchedEffect(message) {
        if (message.isNotEmpty()) {
            scrollState.animateScrollTo(scrollState.maxValue)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = colors.onBackground)
            }
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                when (lang) { "ar" -> "إنشاء تذكرة جديدة"; "fr" -> "Nouveau ticket"; else -> "New Feedback Ticket" },
                fontWeight = FontWeight.Bold,
                fontSize = 17.sp,
                color = colors.onBackground
            )
        }

        // Category selector (vertical list with small details + rounded select button)
        Text(
            when (lang) { "ar" -> "نوع الرسالة"; "fr" -> "Catégorie"; else -> "Category" },
            fontWeight = FontWeight.SemiBold,
            fontSize = 12.5.sp,
            color = colors.onSurfaceVariant
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TicketCategory.entries.forEach { cat ->
                val selected = cat == category
                val smallDetail = when (cat) {
                    TicketCategory.BUG -> when (lang) {
                        "ar" -> "الإبلاغ عن خطأ أو مشكلة في الحجز (مع إمكانية إرفاق ملف)"
                        "fr" -> "Signaler un crash ou un bug (fichier joint possible)"
                        else -> "Report a crash, glitch, or booking issue (supports file)"
                    }
                    TicketCategory.FEATURE -> when (lang) {
                        "ar" -> "اقتراح ميزة جديدة أو تحسين للتطبيق"
                        "fr" -> "Proposer une nouvelle fonctionnalité"
                        else -> "Suggest a new feature or improvement"
                    }
                    TicketCategory.QUESTION -> when (lang) {
                        "ar" -> "استفسار حول كيفية عمل التطبيق أو الجدولة"
                        "fr" -> "Poser une question sur le fonctionnement"
                        else -> "Ask a question about how Mello works"
                    }
                    TicketCategory.REVIEW -> when (lang) {
                        "ar" -> "شاركنا رأيك وتجربتك مع التطبيق"
                        "fr" -> "Partager votre avis sur l'application"
                        else -> "Share your feedback or review about Mello"
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (selected) BlueSubtle else colors.surface)
                        .border(
                            BorderStroke(1.dp, if (selected) BlueAccent.copy(alpha = 0.7f) else colors.outline),
                            RoundedCornerShape(12.dp)
                        )
                        .clickable { category = cat }
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            cat.label(lang),
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (selected) BlueLight else colors.onSurface
                        )
                        Text(
                            smallDetail,
                            fontSize = 11.sp,
                            color = colors.onSurfaceVariant,
                            lineHeight = 14.sp
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .border(
                                BorderStroke(2.dp, if (selected) BlueLight else colors.onSurfaceVariant.copy(alpha = 0.5f)),
                                CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        if (selected) {
                            Box(
                                modifier = Modifier
                                    .size(11.dp)
                                    .clip(CircleShape)
                                    .background(BlueLight)
                            )
                        }
                    }
                }
            }
        }

        val isReview = category == TicketCategory.REVIEW
        var includeLogs by remember(category) { mutableStateOf(false) }

        // Auto-detected read-only Device Info (hidden for Reviews to keep the review form clean & focused)
        if (!isReview) {
            OutlinedTextField(
                value = deviceSummary,
                onValueChange = {},
                readOnly = true,
                enabled = false,
                label = {
                    Text(when (lang) { "ar" -> "معلومات الجهاز (تلقائي)"; "fr" -> "Appareil (auto)"; else -> "Device Info (Auto)" })
                },
                leadingIcon = { Icon(Icons.Default.PhoneAndroid, contentDescription = null, tint = BlueLight) },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            )

            // Include sanitized daily diagnostic logs checkbox
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (includeLogs) BluePrimary.copy(alpha = 0.08f) else colors.surface)
                    .border(
                        BorderStroke(
                            1.dp,
                            if (includeLogs) BlueAccent.copy(alpha = 0.45f) else colors.outline
                        ),
                        RoundedCornerShape(12.dp)
                    )
                    .clickable { includeLogs = !includeLogs }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Checkbox(
                    checked = includeLogs,
                    onCheckedChange = { includeLogs = it },
                    colors = CheckboxDefaults.colors(checkedColor = BluePrimary, checkmarkColor = Color.White)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = when (lang) {
                            "ar" -> "إرفاق سجل التشخيص (Logs)"
                            "fr" -> "Inclure les journaux de diagnostic (Logs)"
                            else -> "Include diagnostic logs"
                        },
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.5.sp,
                        color = colors.onSurface
                    )
                    Text(
                        text = when (lang) {
                            "ar" -> "اختياري: يُرفق سجل التشخيص اليومي المنقّى (يحتوي على تواريخ الحجز، أنواع الوجبات، وأسماء المطاعم؛ ولا يتضمن أبداً رقم التسجيل أو كلمة المرور أو رموز التذاكر)"
                            "fr" -> "Optionnel : joint les journaux quotidiens nettoyés (inclut les dates, types de repas et noms de restaurants ; jamais votre matricule, mot de passe ou codes de tickets)"
                            else -> "Optional: attaches sanitized daily logs (includes booking dates, meal types, and restaurant names; never your student ID, password, or ticket codes)"
                        },
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        color = colors.onSurfaceVariant
                    )
                }
            }
        }

        // Subject (or Display Name when category == REVIEW) with strict letter limit + live counter
        val maxSubjectLen = if (isReview) 30 else 50
        LaunchedEffect(maxSubjectLen) {
            if (subject.length > maxSubjectLen) {
                subject = subject.take(maxSubjectLen)
            }
        }
        OutlinedTextField(
            value = subject,
            onValueChange = { if (it.length <= maxSubjectLen) subject = it },
            label = {
                Text(
                    if (isReview) {
                        when (lang) { "ar" -> "الاسم الظاهر"; "fr" -> "Nom affiché"; else -> "Display Name" }
                    } else {
                        when (lang) { "ar" -> "الموضوع"; "fr" -> "Sujet"; else -> "Subject" }
                    }
                )
            },
            placeholder = {
                Text(
                    if (isReview) {
                        when (lang) {
                            "ar" -> "اسمك (سيظهر علناً مع تقييمك)"
                            "fr" -> "Votre nom (affiché publiquement avec votre avis)"
                            else -> "Your name (shown publicly with your review)"
                        }
                    } else {
                        when (lang) {
                            "ar" -> "عنوان مختصر لتذكرتك..."
                            "fr" -> "Titre court pour votre ticket..."
                            else -> "Short title for your ticket..."
                        }
                    },
                    fontSize = 13.sp
                )
            },
            supportingText = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        when (lang) {
                            "ar" -> "الحد الأقصى $maxSubjectLen حرفاً"
                            "fr" -> "Max $maxSubjectLen caractères"
                            else -> "Max $maxSubjectLen characters"
                        },
                        fontSize = 11.sp,
                        color = colors.onSurfaceVariant
                    )
                    Text(
                        "${subject.length}/$maxSubjectLen",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (subject.length >= maxSubjectLen - 5) Color(0xFFF59E0B) else colors.onSurfaceVariant
                    )
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = BlueAccent,
                unfocusedBorderColor = colors.outline
            ),
            modifier = Modifier.fillMaxWidth()
        )

        // Required 5-Star Rating (with half-star selection) placed cleanly between Display Name and Review text
        if (isReview) {
            HalfStarRatingCard(
                rating = reviewRating,
                lang = lang,
                colors = colors,
                onRatingChange = { reviewRating = it }
            )
        }

        // Message input
        OutlinedTextField(
            value = message,
            onValueChange = { message = it },
            label = {
                Text(
                    if (isReview) {
                        when (lang) { "ar" -> "اكتب تقييمك هنا..."; "fr" -> "Écrivez votre avis..."; else -> "Write your review..." }
                    } else {
                        when (lang) { "ar" -> "اكتب رسالتك هنا..."; "fr" -> "Votre message..."; else -> "Describe your feedback..." }
                    }
                )
            },
            minLines = 4,
            maxLines = 8,
            shape = RoundedCornerShape(12.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = BlueAccent,
                unfocusedBorderColor = colors.outline
            ),
            modifier = Modifier.fillMaxWidth()
        )

        // Optional attachment (images & videos for all categories, note says max 5 MB)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(colors.surface)
                .border(BorderStroke(1.dp, colors.outline), RoundedCornerShape(12.dp))
                .clickable { filePicker.launch(arrayOf("image/*", "video/*")) }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.AttachFile, contentDescription = null, tint = BlueLight, modifier = Modifier.size(18.dp))
                Text(
                    attachmentLabel.ifBlank {
                        when (lang) {
                            "ar" -> "إرفاق صورة أو فيديو (اختياري • حد 5 MB)"
                            "fr" -> "Joindre image/vidéo (optionnel • max 5 Mo)"
                            else -> "Attach image or video (optional • max 5 MB)"
                        }
                    },
                    fontSize = 12.sp,
                    color = if (attachmentLabel.isNotBlank()) BlueLight else colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (attachmentUri != null) {
                IconButton(
                    onClick = {
                        attachmentUri = null
                        attachmentLabel = ""
                    },
                    modifier = Modifier.size(24.dp)
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Remove", tint = colors.onSurfaceVariant, modifier = Modifier.size(16.dp))
                }
            }
        }

        if (!ServerChecker.isUsingSupabasePrimary()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(BlueSubtle.copy(alpha = 0.65f))
                    .border(BorderStroke(1.dp, BlueAccent.copy(alpha = 0.35f)), RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.Info, contentDescription = null, tint = BlueLight, modifier = Modifier.size(16.dp))
                Text(
                    when (lang) {
                        "ar" -> "سيتم الرد خلال 3 أيام عمل."
                        "fr" -> "Réponse sous 3 jours ouvrés."
                        else -> "Will be responded within 3 business days."
                    },
                    fontSize = 11.5.sp,
                    color = BlueLight
                )
            }
        }

        val ratingValid = !isReview || reviewRating > 0f
        Button(
            onClick = {
                if (subject.isBlank() || message.isBlank() || !ratingValid || isSubmitting) return@Button
                isSubmitting = true
                val finalMessage = if (isReview) {
                    val rStr = if (reviewRating % 1f == 0f) reviewRating.toInt().toString() else String.format(Locale.US, "%.1f", reviewRating)
                    "★ $rStr/5\n${message.trim()}"
                } else {
                    message.trim()
                }
                scope.launch {
                    val res = ServerChecker.createTicket(
                        context = context,
                        category = category,
                        messageText = finalMessage,
                        attachmentUri = attachmentUri,
                        subject = subject,
                        includeLogs = !isReview && includeLogs
                    )
                    isSubmitting = false
                    res.onSuccess { onCreated(it) }
                        .onFailure { err ->
                            val fallbackErr = when (lang) {
                                "ar" -> "فشل الإرسال"
                                "fr" -> "Échec de l'envoi"
                                else -> "Failed to send"
                            }
                            Toast.makeText(context, err.message ?: fallbackErr, Toast.LENGTH_LONG).show()
                        }
                }
            },
            enabled = subject.isNotBlank() && message.isNotBlank() && ratingValid && !isSubmitting,
            colors = ButtonDefaults.buttonColors(containerColor = BluePrimary),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth().height(48.dp)
        ) {
            if (isSubmitting) {
                CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
            } else {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    when (lang) { "ar" -> "إرسال التذكرة"; "fr" -> "Envoyer le ticket"; else -> "Submit Ticket" },
                    fontWeight = FontWeight.Bold
                )
            }
        }
        Spacer(modifier = Modifier.height(28.dp))
    }

}

@Composable
private fun HalfStarRatingCard(
    rating: Float,
    lang: String,
    colors: ColorScheme,
    onRatingChange: (Float) -> Unit
) {
    val gold = Color(0xFFFBBF24)
    val isRtl = lang == "ar"
    var rowWidthPx by remember { mutableIntStateOf(1) }

    fun computeHalfStar(xPx: Float): Float {
        if (rowWidthPx <= 0) return 0.5f
        val fraction = (xPx / rowWidthPx.toFloat()).coerceIn(0f, 1f)
        val directed = if (isRtl) (1f - fraction) else fraction
        val halfSteps = kotlin.math.ceil((directed * 10f).toDouble()).toInt().coerceIn(1, 10)
        return halfSteps * 0.5f
    }

    val labelText = when (lang) {
        "ar" -> "التقييم (مطلوب)"
        "fr" -> "Note (obligatoire)"
        else -> "Rating (Required)"
    }
    val ratingBadgeText = if (rating <= 0f) {
        when (lang) {
            "ar" -> "اضغط للتقييم"
            "fr" -> "Appuyez pour noter"
            else -> "Tap or slide"
        }
    } else {
        val rStr = if (rating % 1f == 0f) rating.toInt().toString() else String.format(Locale.US, "%.1f", rating)
        "$rStr / 5"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surface)
            .border(
                BorderStroke(1.dp, if (rating > 0f) gold.copy(alpha = 0.55f) else colors.outline),
                RoundedCornerShape(12.dp)
            )
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = labelText,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurfaceVariant
            )
            Text(
                text = ratingBadgeText,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = if (rating > 0f) gold else colors.onSurfaceVariant
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .onSizeChanged { rowWidthPx = it.width.coerceAtLeast(1) }
                .pointerInput(isRtl) {
                    detectTapGestures { offset ->
                        onRatingChange(computeHalfStar(offset.x))
                    }
                }
                .pointerInput(isRtl) {
                    detectHorizontalDragGestures { change, _ ->
                        change.consume()
                        onRatingChange(computeHalfStar(change.position.x))
                    }
                },
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            for (star in 1..5) {
                val icon = when {
                    rating >= star.toFloat() -> Icons.Default.Star
                    rating >= star - 0.5f -> Icons.AutoMirrored.Filled.StarHalf
                    else -> Icons.Default.StarBorder
                }
                val tint = if (rating >= star - 0.5f) gold else colors.onSurfaceVariant.copy(alpha = 0.55f)
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(38.dp)
                )
            }
        }
    }
}

@Composable
private fun TicketChatView(
    ticket: FeedbackTicket,
    lang: String,
    colors: ColorScheme,
    onTicketUpdated: (FeedbackTicket) -> Unit = {},
    onBack: () -> Unit,
    onDeleted: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var messages by remember(ticket.id) { mutableStateOf(ServerChecker.getCachedMessages(context, ticket.id)) }
    var currentTicket by remember(ticket.id) { mutableStateOf(ticket) }

    LaunchedEffect(ticket.id) {
        val checkedList = ServerChecker.silentCheckForResponsesIfDue(context, force = true)
        val refreshed = checkedList.firstOrNull { it.id == ticket.id }
        if (refreshed != null && refreshed != currentTicket) {
            currentTicket = refreshed
            onTicketUpdated(refreshed)
        }
        messages = ServerChecker.getCachedMessages(context, ticket.id)
    }

    var replyText by remember { mutableStateOf("") }
    var attachmentUri by remember { mutableStateOf<Uri?>(null) }
    var attachmentLabel by remember { mutableStateOf("") }
    var isSending by remember { mutableStateOf(false) }
    var viewingMedia by remember { mutableStateOf<Pair<String, String>?>(null) }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val mime = context.contentResolver.getType(uri).orEmpty().lowercase(Locale.US)
        val langCode = SecurePreferences(context).appLanguage
        if (!mime.startsWith("image/") && !mime.startsWith("video/")) {
            val msg = when (langCode) {
                "ar" -> "يُسمح بالصور والفيديوهات فقط"
                "fr" -> "Seules les images et vidéos sont autorisées"
                else -> "Only images and videos are allowed"
            }
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            return@rememberLauncherForActivityResult
        }
        var name = "media"
        var size = -1L
        context.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val si = c.getColumnIndex(OpenableColumns.SIZE)
            if (c.moveToFirst()) {
                if (ni >= 0) name = c.getString(ni) ?: "media"
                if (si >= 0) size = c.getLong(si)
            }
        }
        if (size > ServerChecker.MAX_ATTACHMENT_BYTES) {
            val msg = when (langCode) {
                "ar" -> "الحد الأقصى لحجم الملف هو 5 ميجابايت"
                "fr" -> "La taille maximale du fichier est de 5 Mo"
                else -> "Max file size is 5 MB"
            }
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            return@rememberLauncherForActivityResult
        }
        attachmentUri = uri
        attachmentLabel = name
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.size - 1)
        }
    }

    Column(modifier = Modifier.fillMaxSize().imePadding()) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = colors.onBackground)
                }
                Spacer(modifier = Modifier.width(6.dp))
                Column {
                    Text("${ticket.id} • ${ticket.category.label(lang)}", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = colors.onBackground)
                    Text(ticket.deviceInfo, fontSize = 10.5.sp, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (ticket.status == TicketStatus.CLOSED) {
                IconButton(
                    onClick = {
                        scope.launch {
                            ServerChecker.deleteTicket(context, ticket)
                            onDeleted()
                        }
                    },
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(RedError.copy(alpha = 0.14f))
                ) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete Ticket", tint = RedError, modifier = Modifier.size(18.dp))
                }
            }
        }

        // Pinned response-time notice when ticket is OPEN on Firestore overflow
        if (ticket.status == TicketStatus.OPEN && ticket.backend == FeedbackBackend.FIREBASE_FIRESTORE) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(BlueSubtle.copy(alpha = 0.65f))
                    .border(BorderStroke(1.dp, BlueAccent.copy(alpha = 0.35f)), RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.Info, contentDescription = null, tint = BlueLight, modifier = Modifier.size(15.dp))
                Text(
                    when (lang) {
                        "ar" -> "سيتم الرد خلال 3 أيام عمل. يتم التحقق تلقائياً كل 24 ساعة."
                        "fr" -> "Réponse sous 3 jours ouvrés. Vérifié automatiquement toutes les 24h."
                        else -> "Will be responded within 3 business days. Checked automatically every 24h."
                    },
                    fontSize = 11.sp,
                    color = BlueLight,
                    lineHeight = 15.sp
                )
            }
        }

        // Messages
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 8.dp)
        ) {
            items(messages, key = { it.id }) { msg ->
                val isUser = msg.sender == "user"
                val timeStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(msg.createdAt))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
                ) {
                    Column(
                        modifier = Modifier
                            .widthIn(max = 280.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (isUser) BluePrimary else colors.surface)
                            .then(
                                if (!isUser) Modifier.border(BorderStroke(1.dp, EmeraldAccent.copy(alpha = 0.45f)), RoundedCornerShape(14.dp))
                                else Modifier
                            )
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (!isUser) {
                            Text("Mello Support", fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = EmeraldLight)
                        }
                        Text(
                            msg.body,
                            fontSize = 13.sp,
                            color = if (isUser) Color.White else colors.onSurface
                        )
                        if (!msg.attachmentUrl.isNullOrBlank()) {
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color.Black.copy(alpha = 0.22f))
                                    .clickable {
                                        viewingMedia = msg.attachmentUrl to (msg.attachmentName ?: "Media")
                                    }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(Icons.Default.AttachFile, contentDescription = null, tint = Color.White, modifier = Modifier.size(13.dp))
                                Text(msg.attachmentName ?: "Attachment", fontSize = 11.sp, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        Text(
                            timeStr,
                            fontSize = 10.sp,
                            color = if (isUser) Color.White.copy(alpha = 0.7f) else colors.onSurfaceVariant,
                            modifier = Modifier.align(Alignment.End)
                        )
                    }
                }
            }
        }

        // Bottom reply bar or Closed banner
        if (ticket.status == TicketStatus.CLOSED) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.surfaceVariant)
                    .padding(12.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    when (lang) {
                        "ar" -> "تم إغلاق هذه التذكرة"
                        "fr" -> "Ce ticket est fermé"
                        else -> "This ticket is closed"
                    },
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurfaceVariant
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (attachmentLabel.isNotBlank()) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(BlueSubtle)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Default.AttachFile, contentDescription = null, tint = BlueLight, modifier = Modifier.size(14.dp))
                        Text(attachmentLabel, fontSize = 11.sp, color = BlueLight)
                        Icon(
                            Icons.Default.Close,
                            contentDescription = "Clear",
                            tint = BlueLight,
                            modifier = Modifier.size(14.dp).clickable {
                                attachmentUri = null
                                attachmentLabel = ""
                            }
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(
                        onClick = { filePicker.launch(arrayOf("image/*", "video/*")) },
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(colors.surface)
                            .border(BorderStroke(1.dp, colors.outline), CircleShape)
                    ) {
                        Icon(Icons.Default.AttachFile, contentDescription = "Attach", tint = BlueLight, modifier = Modifier.size(18.dp))
                    }

                    OutlinedTextField(
                        value = replyText,
                        onValueChange = { replyText = it },
                        placeholder = {
                            Text(
                                when (lang) { "ar" -> "اكتب رداً..."; "fr" -> "Répondre..."; else -> "Write a reply..." },
                                fontSize = 13.sp
                            )
                        },
                        maxLines = 4,
                        shape = RoundedCornerShape(22.dp),
                        modifier = Modifier.weight(1f)
                    )

                    IconButton(
                        onClick = {
                            if ((replyText.isBlank() && attachmentUri == null) || isSending) return@IconButton
                            isSending = true
                            val txt = replyText.ifBlank { attachmentLabel }
                            val att = attachmentUri
                            scope.launch {
                                val res = ServerChecker.sendReply(context, ticket, txt, att)
                                isSending = false
                                res.onSuccess {
                                    messages = ServerChecker.getCachedMessages(context, ticket.id)
                                    replyText = ""
                                    attachmentUri = null
                                    attachmentLabel = ""
                                }.onFailure { err ->
                                    Toast.makeText(context, err.message ?: "Failed", Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(BluePrimary)
                    ) {
                        if (isSending) {
                            CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                        } else {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send", tint = Color.White, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }

    viewingMedia?.let { (mediaUrl, mediaName) ->
        MediaViewerDialog(
            url = mediaUrl,
            name = mediaName,
            onDismiss = { viewingMedia = null }
        )
    }
}

@Composable
private fun MediaViewerDialog(
    url: String,
    name: String,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val lower = (url + " " + name).lowercase(Locale.US)
    val isVideo = lower.contains(".mp4") || lower.contains(".mov") || lower.contains(".mkv") ||
        lower.contains(".webm") || lower.contains(".3gp") || lower.contains(".avi")
    val isTextLog = lower.endsWith(".txt") || lower.endsWith(".log") ||
        lower.contains(".txt?") || lower.contains(".log?")

    var resolvedUrl by remember(url) { mutableStateOf<String?>(null) }
    var bitmap by remember(url) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var textContent by remember(url) { mutableStateOf<String?>(null) }
    var isLoading by remember(url) { mutableStateOf(true) }
    var loadError by remember(url) { mutableStateOf(false) }

    LaunchedEffect(url) {
        isLoading = true
        loadError = false
        val signed = ServerChecker.resolveAttachmentUrl(context, url)
        resolvedUrl = signed
        if (isTextLog) {
            val txt = ServerChecker.fetchTextAttachment(context, signed)
            textContent = txt
            loadError = txt == null
        } else if (!isVideo) {
            val bmp = withContext(Dispatchers.IO) {
                try {
                    URL(signed).openStream().use { BitmapFactory.decodeStream(it) }
                } catch (_: Exception) {
                    null
                }
            }
            bitmap = bmp
            loadError = bmp == null
        }
        isLoading = false
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = Color(0xFF0A0E17)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF111827))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Close", tint = Color.White)
                        }
                        Text(
                            text = name,
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(onClick = {
                        try {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(resolvedUrl ?: url)))
                        } catch (_: Exception) {}
                    }) {
                        Icon(Icons.Default.OpenInBrowser, contentDescription = "Open Externally", tint = BlueLight)
                    }
                }

                Box(
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (isLoading || (isVideo && resolvedUrl == null)) {
                        CircularProgressIndicator(color = BlueLight)
                    } else if (isVideo && resolvedUrl != null) {
                        AndroidView(
                            factory = { ctx ->
                                VideoView(ctx).apply {
                                    val controller = MediaController(ctx)
                                    controller.setAnchorView(this)
                                    setMediaController(controller)
                                    setVideoURI(Uri.parse(resolvedUrl))
                                    setOnPreparedListener { mp ->
                                        mp.isLooping = true
                                        start()
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    } else if (isTextLog && textContent != null) {
                        val currentText = textContent ?: ""
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF111827))
                                .padding(12.dp)
                                .verticalScroll(rememberScrollState())
                        ) {
                            Text(
                                text = currentText,
                                color = Color(0xFFE5E7EB),
                                fontSize = 11.sp,
                                lineHeight = 16.sp,
                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
                            )
                        }
                    } else if (bitmap != null) {
                        bitmap?.let { loadedBitmap ->
                            Image(
                                bitmap = loadedBitmap.asImageBitmap(),
                                contentDescription = name,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    } else if (loadError) {
                        val viewerLang = remember { SecurePreferences(context).appLanguage }
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                when (viewerLang) {
                                    "ar" -> "تعذر تحميل المعاينة داخل التطبيق"
                                    "fr" -> "Impossible de charger l'aperçu dans l'application"
                                    else -> "Could not load preview in-app"
                                },
                                color = Color.White.copy(alpha = 0.7f),
                                fontSize = 13.sp
                            )
                            Button(onClick = {
                                try {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(resolvedUrl ?: url)))
                                } catch (_: Exception) {}
                            }) {
                                Text(
                                    when (viewerLang) {
                                        "ar" -> "فتح خارجياً"
                                        "fr" -> "Ouvrir en externe"
                                        else -> "Open Externally"
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
