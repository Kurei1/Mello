package com.mealbooker.app.data.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import com.mealbooker.app.BuildConfig
import com.mealbooker.app.data.log.MelloLogger
import com.mealbooker.app.data.pref.SecurePreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

data class RemoteNotificationItem(
    val id: String,
    val title: String,
    val message: String,
    val actionType: String = "info", // "update", "link", "info", "warning", "welcome", "tip", "error", "success"
    val actionLabel: String = "",
    val actionUrl: String = "",
    val timestamp: Long = 0L,
    val durationSeconds: Int = 6,
    val isRead: Boolean = false,
    val version: String = "",
    val badgeText: String = "",
    val titleFr: String = "",
    val titleAr: String = "",
    val messageFr: String = "",
    val messageAr: String = "",
    val actionLabelFr: String = "",
    val actionLabelAr: String = ""
) {
    fun localizedTitle(lang: String): String = when (lang) {
        "ar" -> titleAr.ifBlank { title }
        "fr" -> titleFr.ifBlank { title }
        else -> title
    }

    fun localizedMessage(lang: String): String = when (lang) {
        "ar" -> messageAr.ifBlank { message }
        "fr" -> messageFr.ifBlank { message }
        else -> message
    }

    fun localizedActionLabel(lang: String): String = when (lang) {
        "ar" -> actionLabelAr.ifBlank { actionLabel }
        "fr" -> actionLabelFr.ifBlank { actionLabel }
        else -> actionLabel
    }
}

data class WhatsNewInfo(
    val version: String,
    val notes: String
)

sealed class InlineApkDownloadState {
    object Idle : InlineApkDownloadState()
    data class Downloading(
        val progressFraction: Float,
        val percentage: Int,
        val formattedDownloaded: String,
        val formattedTotal: String
    ) : InlineApkDownloadState()
    data class Downloaded(val apkFile: File) : InlineApkDownloadState()
    data class Error(val message: String) : InlineApkDownloadState()
}

data class ScrolledPhraseItem(
    val message: String,
    val showForSeconds: Double = 3.8,
    val color: String = "blue"
)

sealed class UpdateDownloadState {
    object Idle : UpdateDownloadState()
    object LoadingMetadata : UpdateDownloadState()
    data class ReadyToDownload(
        val versionName: String,
        val sizeBytes: Long,
        val formattedSize: String,
        val releaseNotes: String,
        val assetUrl: String
    ) : UpdateDownloadState()
    data class Downloading(
        val bytesDownloaded: Long,
        val totalBytes: Long,
        val progressFraction: Float,
        val formattedDownloaded: String,
        val formattedTotal: String,
        val percentage: Int
    ) : UpdateDownloadState()
    data class ReadyToInstall(
        val apkFile: File,
        val versionName: String
    ) : UpdateDownloadState()
    data class Error(val message: String) : UpdateDownloadState()
}

/**
 * Public GitHub Release Update & Remote Notification Checker (no tokens embedded in APK).
 */
object MelloUpdateManager {
    // Public repo endpoints
    private const val GITHUB_OWNER = "Kurei1"
    // Placeholder repo for future releases (user will create later)
    private const val GITHUB_APP_REPO = "Mello"
    private const val GITHUB_RELEASES_API = "https://api.github.com/repos/$GITHUB_OWNER/$GITHUB_APP_REPO/releases/latest"
    private const val GITHUB_NOTIF_RAW_URL = "https://raw.githubusercontent.com/$GITHUB_OWNER/Notifications/main/Mello/notifications.json"
    private const val GITHUB_NOTIF_API_URL = "https://api.github.com/repos/$GITHUB_OWNER/Notifications/contents/Mello/notifications.json"
    private const val GITHUB_SCROLLED_SCREEN_URL = "https://raw.githubusercontent.com/$GITHUB_OWNER/Notifications/main/Mello/scrolled_screen.json"
    private const val GITHUB_SCROLLED_API_URL = "https://api.github.com/repos/$GITHUB_OWNER/Notifications/contents/Mello/scrolled_screen.json"

    private const val PREFS_NAME = "mello_updates_prefs"
    private const val KEY_DISMISSED_NOTIFS = "dismissed_notif_ids"
    private const val KEY_DELETED_NOTIFS = "deleted_notif_ids"
    private const val KEY_NOTIFS_MUTED = "notifs_muted"
    private const val KEY_POSTED_SYS_NOTIFS = "posted_sys_notif_ids"
    private const val KEY_CACHED_NOTIFS_JSON = "cached_notifs_json"
    private const val KEY_LOCAL_USER_NOTIFS_JSON = "cached_local_user_notifs_json"
    private const val KEY_CACHED_SCROLLED_JSON = "cached_scrolled_json"
    private const val KEY_PENDING_WHATS_NEW_VERSION = "pending_whats_new_version"
    private const val KEY_PENDING_WHATS_NEW_TEXT = "pending_whats_new_text"
    private const val KEY_LAST_SEEN_WHATS_NEW_VERSION = "last_seen_whats_new_version"
    private const val KEY_LAST_SEEN_BETA_VERSION = "last_seen_beta_version"

    // Edit these release notes before pushing each new update so users who update see what was fixed!
    private fun currentReleaseNotes(lang: String): String = when (lang) {
        "ar" -> "• إصلاح مشكلة تخطي فتح قائمة المطاعم أثناء «احجز الآن» عند تطابق رقم اليوم مع رقم الإقامة (مثل 5 و15)\n• إزالة الشريط الداكن الفارغ فوق شريط التنقل السفلي في صفحتي الحجوزات والإعدادات\n• فصل موضع التمرير بين قائمة الإعدادات والصفحات الفرعية (مثل حول التطبيق)\n• تعزيز الخصوصية والأمان: إزالة رموز التذاكر من السجلات وجعل السجلات المرفوعة خاصة وإزالة التخزين الاحتياطي غير المشفّر، وإخفاء كلمة المرور المحفوظة تماماً (حقل فارغ للاستبدال فقط)، والتحقق من توقيع ملفات التحديث"
        "fr" -> "• Correction du bug qui sautait l'ouverture de la liste des restaurants lors de « Réserver » quand un numéro de jour correspondait au nom du restaurant\n• Suppression de la bande sombre au-dessus de la barre de navigation dans Mes réservations et Paramètres\n• Séparation du défilement entre le menu Paramètres et les sous-pages (comme À propos)\n• Confidentialité et sécurité : suppression des codes de ticket des journaux, envoi privé des logs, suppression du repli en clair, masquage permanent du mot de passe enregistré (champ vide pour le remplacer) et vérification de la signature des APK de mise à jour"
        else -> "• Fixed Book Now skipping the restaurant dropdown when a day number or label partially matched a restaurant name (e.g. day 5 matching residence 15)\n• Removed the dark gap strip above the bottom navigation bar on My Reservations & Settings\n• Separated scroll state between Settings menu and sub-pages (such as About)\n• Privacy & security: removed ticket codes from logs, switched log uploads to private authenticated URLs, removed plaintext password fallback, never display saved password (empty replace-only field), and verified update APK signatures"
    }

    /**
     * Returns true if the version string denotes a beta build (e.g. "1.0.0b", "1.0.1b2", "1.0.0-beta").
     */
    fun isBetaVersion(version: String): Boolean {
        val clean = version.trim().lowercase(Locale.US)
        if (clean.isBlank()) return false
        return clean.contains("beta") || Regex("""\d+b\d*$""").containsMatchIn(clean)
    }

    fun shouldShowBetaWelcome(context: Context): Boolean {
        val currentVersion = normalizeVersion(getInstalledVersion(context))
        if (!isBetaVersion(currentVersion)) return false
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val lastSeenBeta = normalizeVersion(prefs.getString(KEY_LAST_SEEN_BETA_VERSION, "") ?: "")
        return lastSeenBeta != currentVersion
    }

    fun markBetaWelcomeSeen(context: Context) {
        val currentVersion = normalizeVersion(getInstalledVersion(context))
        if (currentVersion.isBlank()) return
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LAST_SEEN_BETA_VERSION, currentVersion)
            .apply()
    }

    private val _downloadState = MutableStateFlow<UpdateDownloadState>(UpdateDownloadState.Idle)
    val downloadState: StateFlow<UpdateDownloadState> = _downloadState.asStateFlow()

    private val _inlineDownloads = MutableStateFlow<Map<String, InlineApkDownloadState>>(emptyMap())
    val inlineDownloads: StateFlow<Map<String, InlineApkDownloadState>> = _inlineDownloads.asStateFlow()

    private val cancelledInlineIds = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    private val _remoteNotifications = MutableStateFlow<List<RemoteNotificationItem>>(emptyList())
    val remoteNotifications: StateFlow<List<RemoteNotificationItem>> = _remoteNotifications.asStateFlow()

    private val _scrolledPhrases = MutableStateFlow<List<ScrolledPhraseItem>>(emptyList())
    val scrolledPhrases: StateFlow<List<ScrolledPhraseItem>> = _scrolledPhrases.asStateFlow()

    private val _isMuted = MutableStateFlow(false)
    val isMuted: StateFlow<Boolean> = _isMuted.asStateFlow()

    @Volatile
    private var isCancelled = false

    fun resetState() {
        isCancelled = false
        _downloadState.value = UpdateDownloadState.Idle
    }

    fun cancelDownload() {
        isCancelled = true
        _downloadState.value = UpdateDownloadState.Idle
    }

    fun markNotificationRead(context: Context, id: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val set = prefs.getStringSet(KEY_DISMISSED_NOTIFS, emptySet())?.toMutableSet() ?: mutableSetOf()
        set.add(id)
        prefs.edit().putStringSet(KEY_DISMISSED_NOTIFS, set).apply()
        _remoteNotifications.value = _remoteNotifications.value.map {
            if (it.id == id) it.copy(isRead = true) else it
        }
    }

    fun markAllNotificationsRead(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val set = prefs.getStringSet(KEY_DISMISSED_NOTIFS, emptySet())?.toMutableSet() ?: mutableSetOf()
        set.addAll(_remoteNotifications.value.map { it.id })
        prefs.edit().putStringSet(KEY_DISMISSED_NOTIFS, set).apply()
        _remoteNotifications.value = _remoteNotifications.value.map { it.copy(isRead = true) }
    }

    fun toggleMute(context: Context) {
        val next = !_isMuted.value
        _isMuted.value = next
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_NOTIFS_MUTED, next).apply()
    }

    fun deleteNotification(context: Context, id: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val set = prefs.getStringSet(KEY_DELETED_NOTIFS, emptySet())?.toMutableSet() ?: mutableSetOf()
        set.add(id)
        prefs.edit().putStringSet(KEY_DELETED_NOTIFS, set).apply()
        val remainingLocal = loadLocalNotifications(prefs).filterNot { it.id == id }
        saveLocalNotifications(prefs, remainingLocal)
        _remoteNotifications.value = _remoteNotifications.value.filter { it.id != id }
    }

    fun clearAllNotifications(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val set = prefs.getStringSet(KEY_DELETED_NOTIFS, emptySet())?.toMutableSet() ?: mutableSetOf()
        set.addAll(_remoteNotifications.value.map { it.id })
        prefs.edit()
            .putStringSet(KEY_DELETED_NOTIFS, set)
            .remove(KEY_LOCAL_USER_NOTIFS_JSON)
            .apply()
        _remoteNotifications.value = emptyList()
    }

    fun addLocalNotification(context: Context, item: RemoteNotificationItem) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val existing = loadLocalNotifications(prefs).filterNot { it.id == item.id }
        val updated = existing + item
        saveLocalNotifications(prefs, updated)
        refreshMergedFromDisk(prefs)
    }

    private fun loadLocalNotifications(prefs: android.content.SharedPreferences): List<RemoteNotificationItem> {
        val raw = prefs.getString(KEY_LOCAL_USER_NOTIFS_JSON, null) ?: return emptyList()
        return parseNotificationsJson(prefs, raw, applyExpiry = false)
    }

    private fun saveLocalNotifications(prefs: android.content.SharedPreferences, items: List<RemoteNotificationItem>) {
        val arr = JSONArray()
        for (it in items) {
            arr.put(JSONObject().apply {
                put("id", it.id)
                put("title", it.title)
                put("message", it.message)
                put("type", it.actionType)
                put("url", it.actionUrl)
                put("timestamp", it.timestamp)
                put("duration_seconds", it.durationSeconds)
                put("version", it.version)
                put("sticky", true)
            })
        }
        prefs.edit().putString(KEY_LOCAL_USER_NOTIFS_JSON, arr.toString()).apply()
    }

    private fun mergeAndSortNotifications(
        githubItems: List<RemoteNotificationItem>,
        localItems: List<RemoteNotificationItem>,
        deleted: Set<String>
    ): List<RemoteNotificationItem> {
        val merged = linkedMapOf<String, RemoteNotificationItem>()
        for (item in localItems) {
            if (item.id !in deleted) merged[item.id] = item
        }
        for (item in githubItems) {
            if (item.id !in deleted) merged[item.id] = item
        }
        return merged.values.sortedByDescending { it.timestamp }
    }

    private fun refreshMergedFromDisk(prefs: android.content.SharedPreferences) {
        val deleted = prefs.getStringSet(KEY_DELETED_NOTIFS, emptySet()).orEmpty()
        val ghRaw = prefs.getString(KEY_CACHED_NOTIFS_JSON, null)
        val ghItems = if (ghRaw != null) parseNotificationsJson(prefs, ghRaw) else emptyList()
        val localItems = loadLocalNotifications(prefs)
        _remoteNotifications.value = mergeAndSortNotifications(ghItems, localItems, deleted)
    }

    fun loadCached(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        _isMuted.value = prefs.getBoolean(KEY_NOTIFS_MUTED, false)

        if (_scrolledPhrases.value.isEmpty()) {
            prefs.getString(KEY_CACHED_SCROLLED_JSON, null)?.let { cached ->
                val parsed = parseScrolledJson(cached)
                if (parsed.isNotEmpty()) _scrolledPhrases.value = parsed
            }
        }
        if (_remoteNotifications.value.isEmpty()) {
            refreshMergedFromDisk(prefs)
        }
    }

    private fun parseDateMillis(rawDate: String): Long? {
        val trimmed = rawDate.trim()
        if (trimmed.isEmpty()) return null
        val patterns = listOf("yy/MM/dd/HH/mm", "yyyy/MM/dd/HH/mm", "yy/MM/dd HH:mm", "yyyy-MM-dd HH:mm")
        for (pattern in patterns) {
            try {
                val sdf = java.text.SimpleDateFormat(pattern, Locale.US).apply { isLenient = false }
                sdf.parse(trimmed)?.let { return it.time }
            } catch (_: Exception) {
            }
        }
        return null
    }

    private fun extractVersion(explicit: String, title: String, url: String): String {
        val cleanExplicit = explicit.trim().removePrefix("v").removePrefix("V")
        if (cleanExplicit.isNotBlank()) return cleanExplicit
        val regex = Regex("""[vV](\d+\.\d+(?:\.\d+)?)""")
        regex.find(title)?.groupValues?.getOrNull(1)?.let { return it }
        regex.find(url)?.groupValues?.getOrNull(1)?.let { return it }
        return ""
    }

    private fun parseNotificationsJson(
        prefs: android.content.SharedPreferences,
        body: String,
        applyExpiry: Boolean = true
    ): List<RemoteNotificationItem> {
        return try {
            val cleanBody = body
                .removePrefix("\uFEFF")
                .lines()
                .filterNot { it.trimStart().startsWith("//") }
                .joinToString("\n")
                .trim()
            val dismissed = prefs.getStringSet(KEY_DISMISSED_NOTIFS, emptySet()).orEmpty()
            val deleted = prefs.getStringSet(KEY_DELETED_NOTIFS, emptySet()).orEmpty()
            val arr = if (cleanBody.startsWith("[")) JSONArray(cleanBody) else JSONObject(cleanBody).optJSONArray("notifications") ?: JSONArray()
            val nowMs = System.currentTimeMillis()
            val maxAgeMs = 24L * 60L * 60L * 1000L
            val evergreenTypes = setOf("welcome", "tip", "update")
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("id", "n_$i")
                if (id in deleted) return@mapNotNull null
                val type = o.optString("type", o.optString("actionType", o.optString("action_type", "info")))
                val sticky = o.optBoolean("sticky", false)
                val rawAction = o.optString("action", "").trim()
                val rawUrl = o.optString("url", o.optString("actionUrl", o.optString("action_url", o.optString("link", "")))).trim()
                val url = when {
                    rawUrl.isNotBlank() -> rawUrl
                    rawAction.startsWith("http://", ignoreCase = true) || rawAction.startsWith("https://", ignoreCase = true) -> rawAction
                    else -> ""
                }
                val rawLabel = o.optString(
                    "action_label",
                    o.optString(
                        "action_text",
                        o.optString(
                            "button",
                            o.optString(
                                "btn",
                                if (!rawAction.startsWith("http://", ignoreCase = true) && !rawAction.startsWith("https://", ignoreCase = true)) rawAction else ""
                            )
                        )
                    )
                ).trim()
                val rawBadge = o.optString("badge", "").trim()

                val enBlock = o.optJSONObject("en")
                val frBlock = o.optJSONObject("fr")
                val arBlock = o.optJSONObject("ar")

                fun pickLocalized(field: String, fallback: String): Triple<String, String, String> {
                    val obj = o.optJSONObject(field)
                    val enVal = obj?.optString("en", "")?.takeIf { it.isNotBlank() }
                        ?: enBlock?.optString(field, "")?.takeIf { it.isNotBlank() }
                        ?: o.optString("${field}_en", "").takeIf { it.isNotBlank() }
                        ?: (if (obj == null) o.optString(field, "").takeIf { it.isNotBlank() } else null)
                        ?: fallback
                    val frVal = obj?.optString("fr", "")?.takeIf { it.isNotBlank() }
                        ?: frBlock?.optString(field, "")?.takeIf { it.isNotBlank() }
                        ?: o.optString("${field}_fr", "").takeIf { it.isNotBlank() }
                        ?: ""
                    val arVal = obj?.optString("ar", "")?.takeIf { it.isNotBlank() }
                        ?: arBlock?.optString(field, "")?.takeIf { it.isNotBlank() }
                        ?: o.optString("${field}_ar", "").takeIf { it.isNotBlank() }
                        ?: ""
                    return Triple(enVal, frVal, arVal)
                }

                val (titleEn, titleFr, titleAr) = pickLocalized("title", "Mello")
                val (msgEn, msgFr, msgAr) = pickLocalized("message", "")
                val (lblEn, lblFr, lblAr) = pickLocalized("action_label", rawLabel)

                val explicitVer = o.optString("version", "").ifBlank {
                    o.optString("ver", "").ifBlank { o.optString("tag", "") }
                }
                val version = extractVersion(explicitVer, titleEn, url)
                val dur = o.optInt("duration_seconds", o.optInt("durationSeconds", o.optInt("duration", 6)))
                val dateStr = o.optString("date", "")
                val parsedDateTs = parseDateMillis(dateStr) ?: o.optLong("timestamp", 0L).takeIf { it > 0L }
                val ts = parsedDateTs ?: nowMs

                // For non-evergreen, non-sticky notifications, ignore if older than 24 hours
                val isEvergreen = sticky || type.lowercase(Locale.US) in evergreenTypes
                if (applyExpiry && !isEvergreen && parsedDateTs != null && (nowMs - parsedDateTs) > maxAgeMs) {
                    return@mapNotNull null
                }

                RemoteNotificationItem(
                    id = id,
                    title = titleEn,
                    message = msgEn,
                    actionType = type,
                    actionLabel = lblEn,
                    actionUrl = url,
                    timestamp = ts,
                    durationSeconds = dur,
                    isRead = id in dismissed,
                    version = version,
                    badgeText = rawBadge,
                    titleFr = titleFr,
                    titleAr = titleAr,
                    messageFr = msgFr,
                    messageAr = msgAr,
                    actionLabelFr = lblFr,
                    actionLabelAr = lblAr
                )
            }.sortedByDescending { it.timestamp }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun parseScrolledJson(body: String): List<ScrolledPhraseItem> {
        return try {
            val arr = if (body.trimStart().startsWith("[")) {
                JSONArray(body)
            } else {
                JSONObject(body).optJSONArray("phrases")
                    ?: JSONObject(body).optJSONArray("items")
                    ?: JSONArray()
            }
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i)
                if (obj != null) {
                    val msg = obj.optString("message", obj.optString("text", "")).trim()
                    if (msg.isBlank()) return@mapNotNull null
                    val rawShowFor = obj.opt("showfor") ?: obj.opt("showFor") ?: obj.opt("duration")
                    val secs = when (rawShowFor) {
                        is Number -> rawShowFor.toDouble()
                        is String -> rawShowFor.lowercase(Locale.US).replace("s", "").trim().toDoubleOrNull() ?: 3.8
                        else -> 3.8
                    }.coerceIn(0.8, 60.0)
                    val color = obj.optString("color", "blue").trim().ifBlank { "blue" }
                    ScrolledPhraseItem(message = msg, showForSeconds = secs, color = color)
                } else {
                    val str = arr.optString(i, "").trim()
                    if (str.isBlank()) null else ScrolledPhraseItem(message = str)
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun fetchGithubFileWithFallback(rawUrl: String, apiUrl: String): String? {
        // 1. Try cache-busted raw feed first
        try {
            val busted = "$rawUrl?t=${System.currentTimeMillis()}"
            val conn = (URL(busted).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 4500
                readTimeout = 4500
                setRequestProperty("Cache-Control", "no-cache")
                setRequestProperty("Pragma", "no-cache")
                setRequestProperty("User-Agent", "Mello-Android")
            }
            if (conn.responseCode == 200) {
                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                conn.disconnect()
                if (body.isNotBlank()) return body
            } else {
                conn.disconnect()
            }
        } catch (_: Exception) {
        }

        // 2. Fallback to GitHub Contents API (Base64 decoded)
        try {
            val conn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 5000
                readTimeout = 5000
                setRequestProperty("Accept", "application/vnd.github.v3+json")
                setRequestProperty("User-Agent", "Mello-Android")
            }
            if (conn.responseCode == 200) {
                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                conn.disconnect()
                val b64 = JSONObject(body).optString("content", "").replace("\n", "").replace("\r", "")
                if (b64.isNotBlank()) {
                    return String(android.util.Base64.decode(b64, android.util.Base64.DEFAULT), Charsets.UTF_8)
                }
            } else {
                conn.disconnect()
            }
        } catch (_: Exception) {
        }
        return null
    }

    suspend fun fetchRemoteNotifications(context: Context): Boolean = withContext(Dispatchers.IO) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        _isMuted.value = prefs.getBoolean(KEY_NOTIFS_MUTED, false)
        var foundNewNotif = false
        try {
            val body = fetchGithubFileWithFallback(GITHUB_NOTIF_RAW_URL, GITHUB_NOTIF_API_URL)
            if (body != null) {
                prefs.edit().putString(KEY_CACHED_NOTIFS_JSON, body).apply()
                val deleted = prefs.getStringSet(KEY_DELETED_NOTIFS, emptySet()).orEmpty()
                val parsedGithub = parseNotificationsJson(prefs, body)
                val localItems = loadLocalNotifications(prefs)
                val merged = mergeAndSortNotifications(parsedGithub, localItems, deleted)
                _remoteNotifications.value = merged

                val lang = com.mealbooker.app.data.pref.SecurePreferences(context).appLanguage
                val posted = (prefs.getStringSet(KEY_POSTED_SYS_NOTIFS, emptySet()) ?: emptySet()).toMutableSet()
                var changed = false
                for (item in parsedGithub) {
                    if (!item.isRead && item.id !in posted) {
                        foundNewNotif = true
                        // Post to Android top bar under "App Info" channel only if not muted
                        if (!_isMuted.value) {
                            com.mealbooker.app.service.NotificationHelper.showAppInfoNotification(
                                context = context,
                                id = item.id,
                                title = item.localizedTitle(lang),
                                message = item.localizedMessage(lang),
                                type = item.actionType
                            )
                        }
                        posted.add(item.id)
                        changed = true
                    }
                }
                if (changed) {
                    prefs.edit().putStringSet(KEY_POSTED_SYS_NOTIFS, posted).apply()
                }
            }
        } catch (_: Exception) {
        }
        foundNewNotif
    }

    suspend fun fetchScrolledPhrases(context: Context) = withContext(Dispatchers.IO) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        try {
            val body = fetchGithubFileWithFallback(GITHUB_SCROLLED_SCREEN_URL, GITHUB_SCROLLED_API_URL)
            if (body != null) {
                val parsed = parseScrolledJson(body.removePrefix("\uFEFF"))
                if (parsed.isNotEmpty()) {
                    prefs.edit().putString(KEY_CACHED_SCROLLED_JSON, body).apply()
                    _scrolledPhrases.value = parsed
                }
            }
        } catch (_: Exception) {
        }
    }

    suspend fun checkForUpdates(context: Context, userInitiated: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        if (userInitiated) {
            _downloadState.value = UpdateDownloadState.LoadingMetadata
        }
        isCancelled = false
        try {
            val conn = (URL(GITHUB_RELEASES_API).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("Accept", "application/vnd.github.v3+json")
                setRequestProperty("User-Agent", "Mello-Android")
            }
            val code = conn.responseCode
            if (code == 200) {
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()
                val json = JSONObject(body)
                val tagName = json.optString("tag_name", "").removePrefix("v").trim()
                val notes = json.optString("body", "Bug fixes and improvements.")
                val assets = json.optJSONArray("assets")

                var apkUrl = ""
                var apkSize = 0L
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val asset = assets.optJSONObject(i) ?: continue
                        val name = asset.optString("name", "")
                        if (name.endsWith(".apk", ignoreCase = true)) {
                            apkUrl = asset.optString("browser_download_url", "")
                            apkSize = asset.optLong("size", 0L)
                            break
                        }
                    }
                }

                val isNewer = isNewerVersion(tagName, BuildConfig.VERSION_NAME)
                if (isNewer && apkUrl.isNotBlank()) {
                    _downloadState.value = UpdateDownloadState.ReadyToDownload(
                        versionName = "v$tagName",
                        sizeBytes = apkSize,
                        formattedSize = formatBytes(apkSize),
                        releaseNotes = notes,
                        assetUrl = apkUrl
                    )
                    return@withContext true
                } else {
                    if (userInitiated) {
                        _downloadState.value = UpdateDownloadState.Idle
                        withContext(Dispatchers.Main) {
                            Toast.makeText(context, "You are on the latest version (v${BuildConfig.VERSION_NAME})", Toast.LENGTH_SHORT).show()
                        }
                    }
                    return@withContext false
                }
            } else {
                conn.disconnect()
                if (userInitiated) {
                    _downloadState.value = UpdateDownloadState.Idle
                    withContext(Dispatchers.Main) {
                        val msg = if (code == 404) "Update repo not published yet" else "Update check failed ($code)"
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    }
                }
                return@withContext false
            }
        } catch (e: Exception) {
            if (userInitiated) {
                _downloadState.value = UpdateDownloadState.Error(e.message ?: "Network error")
            }
            return@withContext false
        }
    }

    suspend fun downloadUpdate(
        context: Context,
        assetUrl: String,
        versionName: String,
        releaseNotes: String = ""
    ) = withContext(Dispatchers.IO) {
        isCancelled = false
        var tmpFile: File? = null
        try {
            val conn = (URL(assetUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = true
                connectTimeout = 15000
                readTimeout = 20000
                setRequestProperty("User-Agent", "Mello-Android")
            }
            if (conn.responseCode !in 200..299) {
                _downloadState.value = UpdateDownloadState.Error("Download failed (${conn.responseCode})")
                conn.disconnect()
                return@withContext
            }

            val totalBytes = conn.contentLengthLong.coerceAtLeast(1L)
            val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
            val normVer = normalizeVersion(versionName).ifBlank { versionName }
            val temp = File(updatesDir, "mello_update_$normVer.apk.tmp")
            tmpFile = temp
            val outFile = File(updatesDir, "mello_update_$normVer.apk")

            conn.inputStream.use { input ->
                FileOutputStream(temp).use { output ->
                    val buf = ByteArray(8192)
                    var downloaded = 0L
                    var read: Int
                    while (input.read(buf).also { read = it } != -1) {
                        if (isCancelled) {
                            temp.delete()
                            _downloadState.value = UpdateDownloadState.Idle
                            return@withContext
                        }
                        output.write(buf, 0, read)
                        downloaded += read
                        val frac = (downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                        _downloadState.value = UpdateDownloadState.Downloading(
                            bytesDownloaded = downloaded,
                            totalBytes = totalBytes,
                            progressFraction = frac,
                            formattedDownloaded = formatBytes(downloaded),
                            formattedTotal = formatBytes(totalBytes),
                            percentage = (frac * 100).toInt()
                        )
                    }
                }
            }
            conn.disconnect()
            if (outFile.exists()) outFile.delete()
            if (!temp.renameTo(outFile)) {
                temp.copyTo(outFile, overwrite = true)
                temp.delete()
            }
            if (!isGenuineUpdate(context, outFile)) {
                outFile.delete()
                val errMsg = untrustedApkErrorMessage(context)
                MelloLogger.e("Security", "Rejected downloaded update APK (invalid signature or package name): ${outFile.name}")
                _downloadState.value = UpdateDownloadState.Error(errMsg)
                return@withContext
            }
            if (releaseNotes.isNotBlank()) {
                savePendingWhatsNew(context, normVer, releaseNotes)
            }
            _downloadState.value = UpdateDownloadState.ReadyToInstall(outFile, versionName)
        } catch (e: Exception) {
            tmpFile?.delete()
            _downloadState.value = UpdateDownloadState.Error(e.message ?: "Download failed")
        }
    }

    fun getInstalledVersion(context: Context): String {
        return try {
            val pm = context.packageManager
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(context.packageName, android.content.pm.PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(context.packageName, 0)
            }
            info.versionName?.takeIf { it.isNotBlank() } ?: BuildConfig.VERSION_NAME
        } catch (_: Exception) {
            BuildConfig.VERSION_NAME
        }
    }

    fun normalizeVersion(raw: String): String =
        raw.trim().removePrefix("v").removePrefix("V").substringBefore("-").trim()

    fun getCachedApkForVersion(context: Context, version: String): File? {
        val norm = normalizeVersion(version)
        if (norm.isBlank()) return null
        val updatesDir = File(context.cacheDir, "updates")
        val candidates = listOf(
            File(updatesDir, "mello_update_$norm.apk"),
            File(updatesDir, "mello_update_v$norm.apk")
        )
        for (candidate in candidates) {
            if (!candidate.exists() || candidate.length() <= 100_000L) continue
            if (isGenuineUpdate(context, candidate)) {
                return candidate
            }
            candidate.delete()
        }
        return null
    }

    private fun resolveReleasesApiUrl(url: String): String {
        if (url.contains("api.github.com/repos/")) return url
        val repoRegex = Regex("""github\.com/([^/]+)/([^/]+)""", RegexOption.IGNORE_CASE)
        val match = repoRegex.find(url)
        if (match != null) {
            val owner = match.groupValues[1]
            val repo = match.groupValues[2].removeSuffix(".git")
            val tagMatch = Regex("""/releases/tag/([^/?#]+)""").find(url)
            return if (tagMatch != null) {
                "https://api.github.com/repos/$owner/$repo/releases/tags/${tagMatch.groupValues[1]}"
            } else {
                "https://api.github.com/repos/$owner/$repo/releases/latest"
            }
        }
        return GITHUB_RELEASES_API
    }

    fun cancelInlineDownload(notifId: String) {
        cancelledInlineIds.add(notifId)
        _inlineDownloads.value = _inlineDownloads.value - notifId
    }

    suspend fun downloadNotificationApk(context: Context, item: RemoteNotificationItem) = withContext(Dispatchers.IO) {
        val notifId = item.id
        cancelledInlineIds.remove(notifId)
        val normVersion = normalizeVersion(item.version).ifBlank { "latest" }

        // If already cached on disk, immediately mark downloaded
        getCachedApkForVersion(context, normVersion)?.let { cached ->
            _inlineDownloads.value = _inlineDownloads.value + (notifId to InlineApkDownloadState.Downloaded(cached))
            return@withContext
        }

        _inlineDownloads.value = _inlineDownloads.value + (
            notifId to InlineApkDownloadState.Downloading(0f, 0, "0 MB", "Resolving...")
        )

        try {
            var resolvedApkUrl = item.actionUrl.trim()
            var resolvedVersion = normVersion
            var resolvedNotes = item.message

            // Resolve direct .apk URL if actionUrl is blank or points to a GitHub Releases page / API
            if (resolvedApkUrl.isBlank() || (!resolvedApkUrl.lowercase(Locale.US).endsWith(".apk") && !resolvedApkUrl.contains("/releases/download/", ignoreCase = true))) {
                val apiUrl = resolveReleasesApiUrl(resolvedApkUrl)
                val metaConn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 8000
                    readTimeout = 8000
                    setRequestProperty("Accept", "application/vnd.github.v3+json")
                    setRequestProperty("User-Agent", "Mello-Android")
                }
                if (metaConn.responseCode == 200) {
                    val metaBody = metaConn.inputStream.bufferedReader().use { it.readText() }
                    metaConn.disconnect()
                    val json = JSONObject(metaBody)
                    val tag = normalizeVersion(json.optString("tag_name", ""))
                    if (tag.isNotBlank()) resolvedVersion = tag
                    val bodyNotes = json.optString("body", "").trim()
                    if (bodyNotes.isNotBlank()) resolvedNotes = bodyNotes
                    val assets = json.optJSONArray("assets")
                    var foundApk = ""
                    if (assets != null) {
                        for (i in 0 until assets.length()) {
                            val asset = assets.optJSONObject(i) ?: continue
                            if (asset.optString("name", "").endsWith(".apk", ignoreCase = true)) {
                                foundApk = asset.optString("browser_download_url", "")
                                break
                            }
                        }
                    }
                    if (foundApk.isNotBlank()) {
                        resolvedApkUrl = foundApk
                    } else {
                        _inlineDownloads.value = _inlineDownloads.value + (notifId to InlineApkDownloadState.Error("No APK asset found in release"))
                        return@withContext
                    }
                } else {
                    val code = metaConn.responseCode
                    metaConn.disconnect()
                    _inlineDownloads.value = _inlineDownloads.value + (notifId to InlineApkDownloadState.Error("Release fetch failed ($code)"))
                    return@withContext
                }
            }

            // Re-check cache after resolving version
            getCachedApkForVersion(context, resolvedVersion)?.let { cached ->
                savePendingWhatsNew(context, resolvedVersion, resolvedNotes)
                _inlineDownloads.value = _inlineDownloads.value + (notifId to InlineApkDownloadState.Downloaded(cached))
                return@withContext
            }

            val conn = (URL(resolvedApkUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = true
                connectTimeout = 15000
                readTimeout = 20000
                setRequestProperty("User-Agent", "Mello-Android")
            }
            if (conn.responseCode !in 200..299) {
                val code = conn.responseCode
                conn.disconnect()
                _inlineDownloads.value = _inlineDownloads.value + (notifId to InlineApkDownloadState.Error("Download failed ($code)"))
                return@withContext
            }

            val totalBytes = conn.contentLengthLong.coerceAtLeast(1L)
            val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
            val tmpFile = File(updatesDir, "mello_update_$resolvedVersion.apk.tmp")
            val outFile = File(updatesDir, "mello_update_$resolvedVersion.apk")

            conn.inputStream.use { input ->
                FileOutputStream(tmpFile).use { output ->
                    val buf = ByteArray(16_384)
                    var downloaded = 0L
                    var lastEmit = 0L
                    var read: Int
                    while (input.read(buf).also { read = it } != -1) {
                        if (notifId in cancelledInlineIds) {
                            tmpFile.delete()
                            _inlineDownloads.value = _inlineDownloads.value - notifId
                            return@withContext
                        }
                        output.write(buf, 0, read)
                        downloaded += read
                        val now = System.currentTimeMillis()
                        if (now - lastEmit >= 120L || downloaded >= totalBytes) {
                            lastEmit = now
                            val frac = (downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                            _inlineDownloads.value = _inlineDownloads.value + (
                                notifId to InlineApkDownloadState.Downloading(
                                    progressFraction = frac,
                                    percentage = (frac * 100).toInt(),
                                    formattedDownloaded = formatBytes(downloaded),
                                    formattedTotal = formatBytes(totalBytes)
                                )
                            )
                        }
                    }
                }
            }
            conn.disconnect()
            if (outFile.exists()) outFile.delete()
            if (!tmpFile.renameTo(outFile)) {
                tmpFile.copyTo(outFile, overwrite = true)
                tmpFile.delete()
            }
            if (!isGenuineUpdate(context, outFile)) {
                outFile.delete()
                val errMsg = untrustedApkErrorMessage(context)
                MelloLogger.e("Security", "Rejected notification update APK (invalid signature or package name): ${outFile.name}")
                _inlineDownloads.value = _inlineDownloads.value + (notifId to InlineApkDownloadState.Error(errMsg))
                return@withContext
            }
            savePendingWhatsNew(context, resolvedVersion, resolvedNotes)
            _inlineDownloads.value = _inlineDownloads.value + (notifId to InlineApkDownloadState.Downloaded(outFile))
        } catch (e: Exception) {
            _inlineDownloads.value = _inlineDownloads.value + (notifId to InlineApkDownloadState.Error(e.message ?: "Download failed"))
        }
    }

    fun savePendingWhatsNew(context: Context, version: String, notes: String) {
        val norm = normalizeVersion(version)
        if (norm.isBlank()) return
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_PENDING_WHATS_NEW_VERSION, norm)
            .putString(KEY_PENDING_WHATS_NEW_TEXT, notes.trim())
            .apply()
    }

    fun getWhatsNewIfUnseen(context: Context): WhatsNewInfo? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val currentVersion = normalizeVersion(getInstalledVersion(context))
        if (currentVersion.isBlank()) return null

        // Initial beta (1.0.0b) and initial stable release (1.0.0) never show a "What's New" update popup
        if (currentVersion.equals("1.0.0b", ignoreCase = true) || currentVersion == "1.0.0") {
            prefs.edit().putString(KEY_LAST_SEEN_WHATS_NEW_VERSION, currentVersion).apply()
            return null
        }

        val lastSeen = normalizeVersion(prefs.getString(KEY_LAST_SEEN_WHATS_NEW_VERSION, "") ?: "")
        // Fresh install: record current version silently so we only show "What's New" after an actual update
        if (lastSeen.isBlank()) {
            prefs.edit().putString(KEY_LAST_SEEN_WHATS_NEW_VERSION, currentVersion).apply()
            return null
        }
        if (currentVersion == lastSeen) return null

        val pendingVer = normalizeVersion(prefs.getString(KEY_PENDING_WHATS_NEW_VERSION, "") ?: "")
        val pendingText = prefs.getString(KEY_PENDING_WHATS_NEW_TEXT, "")?.trim().orEmpty()
        val lang = com.mealbooker.app.data.pref.SecurePreferences(context).appLanguage.lowercase(Locale.US)
        val notes = if (pendingVer == currentVersion && pendingText.isNotBlank()) {
            pendingText
        } else {
            currentReleaseNotes(lang)
        }
        return WhatsNewInfo(version = currentVersion, notes = notes)
    }

    fun markWhatsNewSeen(context: Context, version: String) {
        val norm = normalizeVersion(version)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit().putString(KEY_LAST_SEEN_WHATS_NEW_VERSION, norm)
        val pendingVer = normalizeVersion(prefs.getString(KEY_PENDING_WHATS_NEW_VERSION, "") ?: "")
        if (pendingVer == norm) {
            editor.remove(KEY_PENDING_WHATS_NEW_VERSION).remove(KEY_PENDING_WHATS_NEW_TEXT)
        }
        editor.apply()
    }

    private fun untrustedApkErrorMessage(context: Context): String {
        val pref = SecurePreferences(context).appLanguage.lowercase(Locale.US)
        val lang = if (pref.isBlank() || pref == "system") {
            Locale.getDefault().language.lowercase(Locale.US)
        } else {
            pref
        }
        return when {
            lang.startsWith("ar") -> "فشل التحقق الأمني للتحديث — تم حذف الملف لأن توقيعه لا يطابق التطبيق الأصلي"
            lang.startsWith("fr") -> "Vérification de sécurité échouée — fichier APK supprimé car sa signature ne correspond pas à Mello"
            else -> "Update verification failed — APK deleted because its signature does not match Mello"
        }
    }

    @Suppress("DEPRECATION")
    private fun isGenuineUpdate(context: Context, apk: File): Boolean {
        if (!apk.exists() || !apk.isFile) return false
        return try {
            val pm = context.packageManager
            val modern = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
            val flags = if (modern) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                PackageManager.GET_SIGNATURES
            }

            fun certs(info: PackageInfo?): Set<Signature> =
                if (modern) info?.signingInfo?.apkContentsSigners?.toSet().orEmpty()
                else info?.signatures?.toSet().orEmpty()

            val downloaded = pm.getPackageArchiveInfo(apk.absolutePath, flags) ?: return false
            val installed = pm.getPackageInfo(context.packageName, flags)
            val mine = certs(installed)

            downloaded.packageName == context.packageName &&
                mine.isNotEmpty() &&
                certs(downloaded) == mine
        } catch (_: Exception) {
            false
        }
    }

    fun installApk(context: Context, apkFile: File, pendingVersion: String = "", pendingNotes: String = "") {
        if (!isGenuineUpdate(context, apkFile)) {
            apkFile.delete()
            val errMsg = untrustedApkErrorMessage(context)
            MelloLogger.e("Security", "Blocked installing unverified APK: ${apkFile.name}")
            if (_downloadState.value is UpdateDownloadState.ReadyToInstall) {
                _downloadState.value = UpdateDownloadState.Error(errMsg)
            }
            val updatedInline = _inlineDownloads.value.mapValues { (_, st) ->
                if (st is InlineApkDownloadState.Downloaded && st.apkFile.absolutePath == apkFile.absolutePath) {
                    InlineApkDownloadState.Error(errMsg)
                } else {
                    st
                }
            }
            _inlineDownloads.value = updatedInline
            Toast.makeText(context, errMsg, Toast.LENGTH_LONG).show()
            return
        }
        if (pendingVersion.isNotBlank()) {
            savePendingWhatsNew(context, pendingVersion, pendingNotes)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(permIntent)
            Toast.makeText(context, "Allow installing unknown apps, then tap Update again", Toast.LENGTH_LONG).show()
            return
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    fun isNewerVersion(remote: String, local: String): Boolean {
        val rRaw = remote.trim().removePrefix("v").removePrefix("V")
        val lRaw = local.trim().removePrefix("v").removePrefix("V")
        if (rRaw.isBlank()) return false

        fun parseParts(ver: String): List<Int> =
            Regex("""\d+""").findAll(ver.substringBefore("b").substringBefore("B").substringBefore("-"))
                .mapNotNull { it.value.toIntOrNull() }
                .toList()

        fun betaNumber(ver: String): Int {
            val m = Regex("""(?:beta|b)(\d*)$""", RegexOption.IGNORE_CASE).find(ver) ?: return Int.MAX_VALUE
            return m.groupValues[1].toIntOrNull() ?: 0
        }

        val rParts = parseParts(rRaw)
        val lParts = parseParts(lRaw)
        val max = maxOf(rParts.size, lParts.size)
        for (i in 0 until max) {
            val r = rParts.getOrElse(i) { 0 }
            val l = lParts.getOrElse(i) { 0 }
            if (r > l) return true
            if (r < l) return false
        }
        // Same numeric base (e.g. 1.0.0b vs 1.0.0, or 1.0.0b1 vs 1.0.0b2): stable (Int.MAX_VALUE) > beta
        return betaNumber(rRaw) > betaNumber(lRaw)
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "Unknown size"
        val mb = bytes / (1024.0 * 1024.0)
        return String.format(Locale.US, "%.2f MB", mb)
    }
}
