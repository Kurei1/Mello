package com.mealbooker.app.data.feedback

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import com.mealbooker.app.BuildConfig
import com.mealbooker.app.data.pref.SecurePreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID

data class AdminReplyAlert(
    val ticketId: String,
    val preview: String
)

/**
 * Multi-backend ServerChecker for Feedback Tickets:
 * - Primary DB/Chat: Supabase Postgres REST API (unlimited free-tier reads/writes)
 * - Automatic Fallback/Overflow: Firebase Firestore (`apps/mello/{category}/{ticketId}`)
 * - Attachment Storage: Supabase Storage bucket "Mello-tickts" under `mello/{ticketId}/...`
 */
object ServerChecker {

    private const val PREFS_NAME = "mello_feedback_cache"
    private const val APP_ID = "mello"
    private const val APP_NAME = "Mello"
    private const val KEY_OWNER_ID = "owner_id"
    private const val KEY_TICKETS_JSON = "cached_tickets_v1"
    private const val KEY_DELETED_TICKET_IDS = "deleted_ticket_ids_v1"
    private const val KEY_MESSAGES_PREFIX = "cached_msgs_v1_"
    private const val KEY_LAST_RESPONSE_CHECK_MS = "last_response_check_ms"
    private const val KEY_LAST_SUPA_CHECK_MS = "last_supa_response_check_ms"
    private const val KEY_NOTIFIED_ADMIN_MSG_IDS = "notified_admin_msg_ids_v1"
    private const val KEY_SUPA_ACCESS_TOKEN = "supa_access_token"
    private const val KEY_SUPA_REFRESH_TOKEN = "supa_refresh_token"
    private const val KEY_SUPA_USER_ID = "supa_user_id"
    private const val KEY_SUPA_TOKEN_EXPIRES_AT = "supa_token_expires_at"
    private const val KEY_MEMBER_REGISTERED = "member_registered_v2"
    private const val MEMBER_REGISTER_URL = "https://kurei.kureiuser.workers.dev/api/member-register"
    private const val BUCKET_NAME = "Mello-tickts"
    private const val SUPA_CHECK_COOLDOWN_MS = 6L * 60L * 60L * 1000L
    private const val FIRESTORE_CHECK_COOLDOWN_MS = 24L * 60L * 60L * 1000L
    // Accept up to 6 MB (Supabase bucket limit) while keeping UI note at 5 MB
    const val MAX_ATTACHMENT_BYTES = 6L * 1024L * 1024L

    @Volatile
    private var inMemorySupabaseSession: SecurePreferences.StoredSupabaseSession? = null

    private val _pendingAdminReplyAlert = MutableStateFlow<AdminReplyAlert?>(null)
    val pendingAdminReplyAlert: StateFlow<AdminReplyAlert?> = _pendingAdminReplyAlert.asStateFlow()

    fun dismissAdminReplyAlert() {
        _pendingAdminReplyAlert.value = null
    }

    /**
     * Registers this install once via Cloudflare Worker (which hashes CF-Connecting-IP + reads
     * Cloudflare's GeoIP 2-letter country code and stores it in Supabase `app_members`).
     * Retries on next launch or reconnect if offline.
     */
    suspend fun registerMemberIfNeeded(context: Context) {
        val appCtx = context.applicationContext
        if (!com.mealbooker.app.ui.screens.TermsStore.isAccepted(appCtx)) return
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_MEMBER_REGISTERED, false)) return

        withContext(Dispatchers.IO) {
            runCatching {
                val payload = JSONObject().put("app_id", APP_ID).toString()
                val conn = (URL(MEMBER_REGISTER_URL).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 8_000
                    readTimeout = 8_000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    setRequestProperty("User-Agent", "Mello-Android")
                }
                try {
                    conn.outputStream.use { os ->
                        os.write(payload.toByteArray(Charsets.UTF_8))
                    }
                    val code = conn.responseCode
                    if (code in 200..299) {
                        prefs.edit().putBoolean(KEY_MEMBER_REGISTERED, true).apply()
                    }
                } finally {
                    conn.disconnect()
                }
            }
        }
    }

    @Volatile
    private var supabaseDegradedUntilMs: Long = 0L

    @Volatile
    private var firestoreDegradedUntilMs: Long = 0L

    @Volatile
    private var checkedSupabaseThisProcess: Boolean = false

    fun isSupabaseDegraded(): Boolean = System.currentTimeMillis() < supabaseDegradedUntilMs

    private fun markSupabaseDegraded() {
        supabaseDegradedUntilMs = System.currentTimeMillis() + 10L * 60L * 1000L
    }

    /**
     * Backend Server Detector: true when Supabase is configured and healthy (Primary).
     * False when fallen back to Firebase Firestore overflow.
     */
    fun isUsingSupabasePrimary(): Boolean =
        BuildConfig.SUPABASE_URL.isNotBlank() &&
            BuildConfig.SUPABASE_PUBLISHABLE_KEY.isNotBlank() &&
            !isSupabaseDegraded()

    private fun isFirestoreDegraded(): Boolean = System.currentTimeMillis() < firestoreDegradedUntilMs

    private fun markFirestoreDegraded() {
        // Cool off Firestore for 10 minutes before retrying primary
        firestoreDegradedUntilMs = System.currentTimeMillis() + 10L * 60L * 1000L
    }

    private fun isQuotaOrFallbackError(t: Throwable): Boolean {
        if (t is FirebaseFirestoreException) {
            return when (t.code) {
                FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED,
                FirebaseFirestoreException.Code.UNAVAILABLE,
                FirebaseFirestoreException.Code.DEADLINE_EXCEEDED,
                FirebaseFirestoreException.Code.PERMISSION_DENIED,
                FirebaseFirestoreException.Code.UNAUTHENTICATED -> true
                else -> false
            }
        }
        val msg = (t.message ?: "").lowercase()
        return msg.contains("quota") ||
            msg.contains("resource_exhausted") ||
            msg.contains("429") ||
            msg.contains("503") ||
            msg.contains("permission") ||
            msg.contains("limit")
    }

    private fun isFirebaseAvailable(context: Context): Boolean = runCatching {
        com.google.firebase.FirebaseApp.getApps(context.applicationContext).isNotEmpty()
    }.getOrDefault(false)

    suspend fun getOrCreateOwnerId(context: Context): String = withContext(Dispatchers.IO) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val cached = prefs.getString(KEY_OWNER_ID, "").orEmpty()

        // Try Firebase Anonymous Auth first if configured & available
        if (isFirebaseAvailable(context)) {
            try {
                val auth = FirebaseAuth.getInstance()
                val uid = auth.currentUser?.uid ?: auth.signInAnonymously().await().user?.uid
                if (!uid.isNullOrBlank()) {
                    if (cached != uid) prefs.edit().putString(KEY_OWNER_ID, uid).apply()
                    return@withContext uid
                }
            } catch (_: Exception) {
            }
        }

        if (cached.isNotBlank()) return@withContext cached
        val generated = "u_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        prefs.edit().putString(KEY_OWNER_ID, generated).apply()
        generated
    }

    private data class SupabaseSession(val accessToken: String, val userId: String)

    private suspend fun ensureSupabaseSession(context: Context, forceRefresh: Boolean = false): SupabaseSession {
        val securePrefs = SecurePreferences(context)
        val legacyPrefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (legacyPrefs.contains(KEY_SUPA_ACCESS_TOKEN) ||
            legacyPrefs.contains(KEY_SUPA_REFRESH_TOKEN) ||
            legacyPrefs.contains(KEY_SUPA_USER_ID) ||
            legacyPrefs.contains(KEY_SUPA_TOKEN_EXPIRES_AT)
        ) {
            val legacyToken = legacyPrefs.getString(KEY_SUPA_ACCESS_TOKEN, "").orEmpty()
            val legacyRefresh = legacyPrefs.getString(KEY_SUPA_REFRESH_TOKEN, "").orEmpty()
            val legacyUid = legacyPrefs.getString(KEY_SUPA_USER_ID, "").orEmpty()
            val legacyExp = legacyPrefs.getLong(KEY_SUPA_TOKEN_EXPIRES_AT, 0L)
            if (securePrefs.readSupabaseSession().accessToken.isBlank() &&
                (legacyToken.isNotBlank() || legacyRefresh.isNotBlank())
            ) {
                securePrefs.saveSupabaseSession(legacyToken, legacyRefresh, legacyUid, legacyExp)
                inMemorySupabaseSession = SecurePreferences.StoredSupabaseSession(
                    accessToken = legacyToken,
                    refreshToken = legacyRefresh,
                    userId = legacyUid,
                    expiresAtMs = legacyExp
                )
            }
            legacyPrefs.edit()
                .remove(KEY_SUPA_ACCESS_TOKEN)
                .remove(KEY_SUPA_REFRESH_TOKEN)
                .remove(KEY_SUPA_USER_ID)
                .remove(KEY_SUPA_TOKEN_EXPIRES_AT)
                .commit()
        }

        val diskSession = securePrefs.readSupabaseSession()
        val activeSession = if (diskSession.accessToken.isNotBlank() || diskSession.refreshToken.isNotBlank()) {
            diskSession
        } else {
            inMemorySupabaseSession ?: diskSession
        }
        val cachedToken = activeSession.accessToken
        val cachedRefresh = activeSession.refreshToken
        val cachedUid = activeSession.userId
        val expiresAt = activeSession.expiresAtMs
        val now = System.currentTimeMillis()

        if (!forceRefresh && cachedToken.isNotBlank() && cachedUid.isNotBlank() && (expiresAt == 0L || now < expiresAt - 60_000L)) {
            return SupabaseSession(cachedToken, cachedUid)
        }

        val supaUrl = BuildConfig.SUPABASE_URL.trimEnd('/')
        val supaKey = BuildConfig.SUPABASE_PUBLISHABLE_KEY
        if (supaUrl.isBlank() || supaKey.isBlank()) {
            throw IllegalStateException("Supabase is not configured")
        }

        // 1. Try refreshing existing JWT if we have a refresh_token
        if (cachedRefresh.isNotBlank()) {
            try {
                val conn = (URL("$supaUrl/auth/v1/token?grant_type=refresh_token").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 8000
                    readTimeout = 8000
                    doOutput = true
                    setRequestProperty("apikey", supaKey)
                    setRequestProperty("Content-Type", "application/json")
                }
                val payload = JSONObject().put("refresh_token", cachedRefresh).toString()
                conn.outputStream.use { it.write(payload.toByteArray()) }
                if (conn.responseCode in 200..299) {
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    conn.disconnect()
                    val json = JSONObject(body)
                    val token = json.optString("access_token", "")
                    val newRefresh = json.optString("refresh_token", cachedRefresh)
                    val uid = json.optJSONObject("user")?.optString("id", "").orEmpty().ifBlank { cachedUid }
                    val expiresIn = json.optLong("expires_in", 3600L)
                    if (token.isNotBlank() && uid.isNotBlank()) {
                        val newExpiresAt = now + expiresIn * 1000L
                        securePrefs.saveSupabaseSession(token, newRefresh, uid, newExpiresAt)
                        inMemorySupabaseSession = SecurePreferences.StoredSupabaseSession(
                            accessToken = token,
                            refreshToken = newRefresh,
                            userId = uid,
                            expiresAtMs = newExpiresAt
                        )
                        return SupabaseSession(token, uid)
                    }
                } else {
                    conn.disconnect()
                }
            } catch (_: Exception) {
            }
        }

        // 2. Sign up anonymously via POST /auth/v1/signup ({})
        val conn = (URL("$supaUrl/auth/v1/signup").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 8000
            readTimeout = 8000
            doOutput = true
            setRequestProperty("apikey", supaKey)
            setRequestProperty("Content-Type", "application/json")
        }
        conn.outputStream.use { it.write("{}".toByteArray()) }
        val code = conn.responseCode
        if (code in 200..299) {
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            val json = JSONObject(body)
            val token = json.optString("access_token", "")
            val refresh = json.optString("refresh_token", "")
            val uid = json.optJSONObject("user")?.optString("id", "").orEmpty()
            val expiresIn = json.optLong("expires_in", 3600L)
            if (token.isNotBlank() && uid.isNotBlank()) {
                val newExpiresAt = now + expiresIn * 1000L
                securePrefs.saveSupabaseSession(token, refresh, uid, newExpiresAt)
                inMemorySupabaseSession = SecurePreferences.StoredSupabaseSession(
                    accessToken = token,
                    refreshToken = refresh,
                    userId = uid,
                    expiresAtMs = newExpiresAt
                )
                return SupabaseSession(token, uid)
            }
        } else {
            val err = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: "HTTP $code"
            conn.disconnect()
            throw IllegalStateException("Supabase anon auth failed ($code): $err")
        }
        throw IllegalStateException("Supabase anon auth returned empty session")
    }

    private suspend fun ensureSupabaseBearer(context: Context): String = try {
        ensureSupabaseSession(context).accessToken
    } catch (_: Exception) {
        BuildConfig.SUPABASE_PUBLISHABLE_KEY
    }

    /**
     * Uploads a bug attachment (<= 5 MB) to Supabase Storage bucket "Mello-tickts".
     * Returns (publicUrl, fileName, fileSizeBytes).
     */
    suspend fun uploadBugAttachment(
        context: Context,
        ticketId: String,
        uri: Uri
    ): Result<Triple<String, String, Long>> = withContext(Dispatchers.IO) {
        try {
            val supaUrl = BuildConfig.SUPABASE_URL.trimEnd('/')
            val supaKey = BuildConfig.SUPABASE_PUBLISHABLE_KEY
            if (supaUrl.isBlank() || supaKey.isBlank()) {
                return@withContext Result.failure(IllegalStateException("Supabase storage is not configured."))
            }

            var displayName = "attachment"
            var reportedSize = -1L
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (cursor.moveToFirst()) {
                    if (nameIdx >= 0) displayName = cursor.getString(nameIdx) ?: "attachment"
                    if (sizeIdx >= 0) reportedSize = cursor.getLong(sizeIdx)
                }
            }

            if (reportedSize > MAX_ATTACHMENT_BYTES) {
                return@withContext Result.failure(IllegalArgumentException("File exceeds 5 MB limit."))
            }

            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return@withContext Result.failure(IllegalStateException("Unable to read selected file."))

            if (bytes.size.toLong() > MAX_ATTACHMENT_BYTES) {
                return@withContext Result.failure(IllegalArgumentException("File exceeds 5 MB limit."))
            }

            val mimeType = context.contentResolver.getType(uri) ?: "application/octet-stream"
            val safeName = displayName.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val session = ensureSupabaseSession(context)
            val objectPath = "$APP_ID/${session.userId}/$ticketId/${UUID.randomUUID().toString().take(8)}_$safeName"
            val encodedPath = objectPath.split("/").joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }

            val uploadUrl = "$supaUrl/storage/v1/object/$BUCKET_NAME/$encodedPath"
            val conn = (URL(uploadUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15000
                readTimeout = 20000
                doOutput = true
                setRequestProperty("apikey", supaKey)
                setRequestProperty("Authorization", "Bearer ${session.accessToken}")
                setRequestProperty("Content-Type", mimeType)
                setRequestProperty("x-upsert", "true")
            }
            conn.outputStream.use { it.write(bytes) }

            val code = conn.responseCode
            if (code !in 200..299) {
                val err = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: "HTTP $code"
                conn.disconnect()
                return@withContext Result.failure(IllegalStateException("Upload failed ($code): $err"))
            }
            conn.disconnect()

            val privateUrl = "$supaUrl/storage/v1/object/authenticated/$BUCKET_NAME/$encodedPath"
            Result.success(Triple(privateUrl, displayName, bytes.size.toLong()))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun uploadLogBytes(
        context: Context,
        ticketId: String,
        fileName: String,
        bytes: ByteArray
    ): Result<Triple<String, String, Long>> = withContext(Dispatchers.IO) {
        try {
            val supaUrl = BuildConfig.SUPABASE_URL.trimEnd('/')
            val supaKey = BuildConfig.SUPABASE_PUBLISHABLE_KEY
            if (supaUrl.isBlank() || supaKey.isBlank()) {
                return@withContext Result.failure(IllegalStateException("Supabase storage is not configured."))
            }
            val safeName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val session = ensureSupabaseSession(context)
            val objectPath = "$APP_ID/${session.userId}/$ticketId/${UUID.randomUUID().toString().take(8)}_$safeName"
            val encodedPath = objectPath.split("/").joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
            val uploadUrl = "$supaUrl/storage/v1/object/$BUCKET_NAME/$encodedPath"
            val conn = (URL(uploadUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15000
                readTimeout = 20000
                doOutput = true
                setRequestProperty("apikey", supaKey)
                setRequestProperty("Authorization", "Bearer ${session.accessToken}")
                setRequestProperty("Content-Type", "text/plain; charset=utf-8")
                setRequestProperty("x-upsert", "true")
            }
            conn.outputStream.use { it.write(bytes) }
            val code = conn.responseCode
            conn.disconnect()
            if (code !in 200..299) {
                return@withContext Result.failure(IllegalStateException("Log upload failed ($code)"))
            }
            val privateUrl = "$supaUrl/storage/v1/object/authenticated/$BUCKET_NAME/$encodedPath"
            Result.success(Triple(privateUrl, safeName, bytes.size.toLong()))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun resolveAttachmentUrl(context: Context, rawUrl: String): String = withContext(Dispatchers.IO) {
        val supaUrl = BuildConfig.SUPABASE_URL.trimEnd('/')
        val supaKey = BuildConfig.SUPABASE_PUBLISHABLE_KEY
        if (supaUrl.isBlank() || supaKey.isBlank()) return@withContext rawUrl
        val authPrefix = "$supaUrl/storage/v1/object/authenticated/"
        val pubPrefix = "$supaUrl/storage/v1/object/public/"
        val remainder = when {
            rawUrl.startsWith(authPrefix) -> rawUrl.removePrefix(authPrefix)
            rawUrl.startsWith(pubPrefix) -> rawUrl.removePrefix(pubPrefix)
            else -> return@withContext rawUrl
        }.substringBefore("?")

        val slashIdx = remainder.indexOf('/')
        if (slashIdx <= 0 || slashIdx >= remainder.length - 1) return@withContext rawUrl
        val bucket = remainder.substring(0, slashIdx)
        val restPath = remainder.substring(slashIdx + 1)
        val signEndpoint = "$supaUrl/storage/v1/object/sign/$bucket/$restPath"

        fun requestSign(bearer: String): Pair<Int, String> {
            val conn = (URL(signEndpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 8000
                readTimeout = 10000
                doOutput = true
                setRequestProperty("apikey", supaKey)
                setRequestProperty("Authorization", "Bearer $bearer")
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
            return try {
                conn.outputStream.use { it.write("""{"expiresIn":300}""".toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                val body = if (code in 200..299) {
                    conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                } else {
                    ""
                }
                code to body
            } finally {
                conn.disconnect()
            }
        }

        try {
            var session = ensureSupabaseSession(context)
            var (code, body) = requestSign(session.accessToken)
            if (code == 401 || code == 403) {
                session = ensureSupabaseSession(context, forceRefresh = true)
                val retry = requestSign(session.accessToken)
                code = retry.first
                body = retry.second
            }
            if (code in 200..299 && body.isNotBlank()) {
                val signed = JSONObject(body).optString("signedURL", "")
                if (signed.isNotBlank()) {
                    return@withContext when {
                        signed.startsWith("http://") || signed.startsWith("https://") -> signed
                        signed.startsWith("/storage/v1/") -> "$supaUrl$signed"
                        signed.startsWith("/") -> "$supaUrl/storage/v1$signed"
                        else -> "$supaUrl/storage/v1/$signed"
                    }
                }
            }
        } catch (_: Exception) {
        }
        rawUrl
    }

    suspend fun fetchTextAttachment(context: Context, rawUrl: String): String? = withContext(Dispatchers.IO) {
        try {
            val targetUrl = resolveAttachmentUrl(context, rawUrl)
            val supaKey = BuildConfig.SUPABASE_PUBLISHABLE_KEY
            val needsAuth = targetUrl.contains("/storage/v1/object/authenticated/")
            val bearer = if (needsAuth) ensureSupabaseSession(context).accessToken else null
            val conn = (URL(targetUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10000
                readTimeout = 15000
                if (needsAuth && bearer != null && supaKey.isNotBlank()) {
                    setRequestProperty("apikey", supaKey)
                    setRequestProperty("Authorization", "Bearer $bearer")
                }
            }
            try {
                if (conn.responseCode !in 200..299) return@withContext null
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } finally {
                conn.disconnect()
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Multi-backend createTicket:
     * 1. Tries Supabase Postgres FIRST (primary).
     * 2. On any failure (500 MB full, paused, 5xx, quota, network), marks Supabase degraded for 10 min
     *    and automatically falls back to Firebase Firestore (`apps/mello/{category}/{ticketId}`).
     */
    suspend fun createTicket(
        context: Context,
        category: TicketCategory,
        messageText: String,
        attachmentUri: Uri? = null,
        subject: String = "",
        includeLogs: Boolean = false
    ): Result<FeedbackTicket> = withContext(Dispatchers.IO) {
        val cleanSubject = subject.trim().take(120)
        val ticketId = "ML-" + UUID.randomUUID().toString().replace("-", "").take(6).uppercase()
        val now = System.currentTimeMillis()
        val deviceInfo = DeviceInfoHelper.currentDeviceSummary()

        var attUrl: String? = null
        var attName: String? = null
        var attSize: Long? = null
        if (attachmentUri != null) {
            val up = uploadBugAttachment(context, ticketId, attachmentUri)
            if (up.isFailure) return@withContext Result.failure(up.exceptionOrNull() ?: IllegalStateException("Attachment upload failed"))
            val (u, n, s) = up.getOrThrow()
            attUrl = u
            attName = n
            attSize = s
        }

        var extraLogAttachment: Triple<String, String, Long>? = null
        if (includeLogs && category != TicketCategory.REVIEW) {
            runCatching {
                val (logName, logBytes) = com.mealbooker.app.data.log.MelloLogger.buildFeedbackLogPayload(context)
                val logUp = uploadLogBytes(context, ticketId, logName, logBytes)
                if (logUp.isSuccess) {
                    val triple = logUp.getOrThrow()
                    if (attUrl == null) {
                        attUrl = triple.first
                        attName = triple.second
                        attSize = triple.third
                    } else {
                        extraLogAttachment = triple
                    }
                }
            }
        }

        val msg = FeedbackMessage(
            id = "msg_${UUID.randomUUID().toString().replace("-", "").take(10)}",
            ticketId = ticketId,
            sender = "user",
            body = messageText.trim(),
            attachmentUrl = attUrl,
            attachmentName = attName,
            attachmentSize = attSize,
            createdAt = now
        )

        // 1. Try Supabase Postgres FIRST
        if (isUsingSupabasePrimary()) {
            try {
                val session = ensureSupabaseSession(context)
                val supaTicket = FeedbackTicket(
                    id = ticketId,
                    ownerId = session.userId,
                    subject = cleanSubject,
                    category = category,
                    deviceInfo = deviceInfo,
                    status = TicketStatus.OPEN,
                    createdAt = now,
                    updatedAt = now,
                    lastMessage = messageText.trim(),
                    backend = FeedbackBackend.SUPABASE_POSTGRES,
                    collection = collectionFor(category)
                )
                createTicketInSupabase(context, supaTicket, msg)
                val initialMsgs = mutableListOf(msg)
                extraLogAttachment?.let { (lUrl, lName, lSize) ->
                    runCatching {
                        val logMsg = FeedbackMessage(
                            id = "msg_${UUID.randomUUID().toString().replace("-", "").take(10)}",
                            ticketId = ticketId,
                            sender = "user",
                            body = "📋 Diagnostic logs attached",
                            attachmentUrl = lUrl,
                            attachmentName = lName,
                            attachmentSize = lSize,
                            createdAt = now + 500L
                        )
                        sendReplyInSupabase(context, supaTicket.id, logMsg, updateTicketRow = false)
                        initialMsgs.add(logMsg)
                    }
                }
                cacheTicketLocally(context, supaTicket)
                saveCachedMessages(context, supaTicket.id, initialMsgs)
                return@withContext Result.success(supaTicket)
            } catch (_: Exception) {
                markSupabaseDegraded()
            }
        }

        // 2. Automatic Fallback / Overflow to Firebase Firestore
        if (!isFirebaseAvailable(context)) {
            return@withContext Result.failure(IllegalStateException("Feedback backend is not configured in this build"))
        }
        return@withContext try {
            val firebaseUid = getOrCreateOwnerId(context)
            val colPath = collectionFor(category)
            val fsTicket = FeedbackTicket(
                id = ticketId,
                ownerId = firebaseUid,
                subject = cleanSubject,
                category = category,
                deviceInfo = deviceInfo,
                status = TicketStatus.OPEN,
                createdAt = now,
                updatedAt = now,
                lastMessage = messageText.trim(),
                backend = FeedbackBackend.FIREBASE_FIRESTORE,
                collection = colPath
            )
            createTicketInFirestore(fsTicket, msg)
            cacheTicketLocally(context, fsTicket)
            saveCachedMessages(context, fsTicket.id, listOf(msg))
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putLong(KEY_LAST_RESPONSE_CHECK_MS, now).apply()
            Result.success(fsTicket)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun sendReply(
        context: Context,
        ticket: FeedbackTicket,
        messageText: String,
        attachmentUri: Uri? = null
    ): Result<FeedbackMessage> = withContext(Dispatchers.IO) {
        if (ticket.status == TicketStatus.CLOSED) {
            return@withContext Result.failure(IllegalStateException("Ticket is closed."))
        }

        var attUrl: String? = null
        var attName: String? = null
        var attSize: Long? = null
        if (attachmentUri != null) {
            val up = uploadBugAttachment(context, ticket.id, attachmentUri)
            if (up.isFailure) return@withContext Result.failure(up.exceptionOrNull() ?: IllegalStateException("Attachment upload failed"))
            val (u, n, s) = up.getOrThrow()
            attUrl = u
            attName = n
            attSize = s
        }

        val now = System.currentTimeMillis()
        val msg = FeedbackMessage(
            id = "msg_${UUID.randomUUID().toString().replace("-", "").take(10)}",
            ticketId = ticket.id,
            sender = "user",
            body = messageText.trim(),
            attachmentUrl = attUrl,
            attachmentName = attName,
            attachmentSize = attSize,
            createdAt = now
        )

        return@withContext try {
            if (ticket.backend == FeedbackBackend.SUPABASE_POSTGRES) {
                sendReplyInSupabase(context, ticket.id, msg, updateTicketRow = true)
            } else {
                if (!isFirebaseAvailable(context)) {
                    return@withContext Result.failure(IllegalStateException("Firebase feedback backend is not configured in this build"))
                }
                sendReplyInFirestore(ticket, msg)
            }
            val updatedMsgs = loadCachedMessages(context, ticket.id) + msg
            saveCachedMessages(context, ticket.id, updatedMsgs)
            cacheTicketLocally(context, ticket.copy(updatedAt = now, lastMessage = msg.body))
            Result.success(msg)
        } catch (e: Exception) {
            if (ticket.backend == FeedbackBackend.SUPABASE_POSTGRES) markSupabaseDegraded()
            Result.failure(e)
        }
    }

    fun getCachedTickets(context: Context): List<FeedbackTicket> {
        val deleted = getDeletedTicketIds(context)
        return loadCachedTickets(context)
            .filterNot { it.id in deleted }
            .sortedByDescending { it.updatedAt }
    }

    fun getCachedMessages(context: Context, ticketId: String): List<FeedbackMessage> =
        loadCachedMessages(context, ticketId).sortedBy { it.createdAt }

    private fun notifyIfNewAdminMessages(
        context: Context,
        ticketId: String,
        messages: List<FeedbackMessage>
    ) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val notified = (prefs.getStringSet(KEY_NOTIFIED_ADMIN_MSG_IDS, emptySet()) ?: emptySet()).toMutableSet()
        var newestAdmin: FeedbackMessage? = null
        var changed = false
        for (m in messages) {
            if (m.sender.equals("admin", ignoreCase = true) && m.id !in notified) {
                notified.add(m.id)
                newestAdmin = m
                changed = true
            }
        }
        if (changed) {
            prefs.edit().putStringSet(KEY_NOTIFIED_ADMIN_MSG_IDS, notified).apply()
            if (newestAdmin != null) {
                _pendingAdminReplyAlert.value = AdminReplyAlert(
                    ticketId = ticketId,
                    preview = newestAdmin.body.take(100)
                )
            }
        }
    }

    /**
     * Dynamic multi-backend response checker:
     * - Supabase tickets: checked on EVERY fresh app launch (`isFreshLaunch == true`) AND every 6 hours
     *   (unlimited free-tier API + keeps free Supabase project awake).
     * - Firestore tickets: silent 24-hour check (1 doc read per open ticket every 24h;
     *   only fetches `messages` if `updatedAt` or `status` changed).
     */
    suspend fun silentCheckForResponsesIfDue(
        context: Context,
        isFreshLaunch: Boolean = false,
        force: Boolean = false
    ): List<FeedbackTicket> = withContext(Dispatchers.IO) {
        val cached = getCachedTickets(context)
        val activeTickets = if (force) cached else cached.filter { it.status == TicketStatus.OPEN || it.status == TicketStatus.REPLIED }
        if (activeTickets.isEmpty()) return@withContext cached

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val updatedMap = cached.associateBy { it.id }.toMutableMap()

        // 1. Check Supabase active tickets (on force, fresh process launch, OR every 6 hours)
        val supaActive = activeTickets.filter { it.backend == FeedbackBackend.SUPABASE_POSTGRES }
        val lastSupaCheck = prefs.getLong(KEY_LAST_SUPA_CHECK_MS, 0L)
        val shouldCheckSupa = supaActive.isNotEmpty() && isUsingSupabasePrimary() &&
            (force || (isFreshLaunch && !checkedSupabaseThisProcess) || lastSupaCheck == 0L || (now - lastSupaCheck) >= SUPA_CHECK_COOLDOWN_MS)

        if (shouldCheckSupa) {
            checkedSupabaseThisProcess = true
            prefs.edit().putLong(KEY_LAST_SUPA_CHECK_MS, now).apply()
            try {
                val session = ensureSupabaseSession(context)
                val remoteTickets = fetchTicketsFromSupabase(context, session.userId)
                val remoteById = remoteTickets.associateBy { it.id }
                for (localTicket in supaActive) {
                    val remote = remoteById[localTicket.id] ?: continue
                    val remoteSubject = remote.subject.ifBlank { localTicket.subject }
                    val changed = remote.updatedAt > localTicket.updatedAt ||
                        remote.status != localTicket.status ||
                        remoteSubject != localTicket.subject
                    if (force || changed || loadCachedMessages(context, localTicket.id).isEmpty()) {
                        val msgs = fetchMessagesFromSupabase(context, localTicket.id)
                        if (msgs.isNotEmpty()) {
                            saveCachedMessages(context, localTicket.id, msgs)
                            notifyIfNewAdminMessages(context, localTicket.id, msgs)
                        }
                        updatedMap[localTicket.id] = localTicket.copy(
                            subject = remoteSubject,
                            status = remote.status,
                            updatedAt = maxOf(remote.updatedAt, localTicket.updatedAt),
                            lastMessage = remote.lastMessage.ifBlank { msgs.lastOrNull()?.body ?: localTicket.lastMessage }
                        )
                    }
                }
            } catch (_: Exception) {
                markSupabaseDegraded()
            }
        }

        // 2. Check Firestore active tickets (on force or strict 24-hour cooldown)
        val fsActive = activeTickets.filter { it.backend == FeedbackBackend.FIREBASE_FIRESTORE }
        val lastFsCheck = prefs.getLong(KEY_LAST_RESPONSE_CHECK_MS, 0L)
        val shouldCheckFs = fsActive.isNotEmpty() && !isFirestoreDegraded() && isFirebaseAvailable(context) &&
            (force || lastFsCheck == 0L || (now - lastFsCheck) >= FIRESTORE_CHECK_COOLDOWN_MS)

        if (shouldCheckFs) {
            prefs.edit().putLong(KEY_LAST_RESPONSE_CHECK_MS, now).apply()
            val db = FirebaseFirestore.getInstance()
            for (localTicket in fsActive) {
                try {
                    val col = localTicket.effectiveCollection()
                    val docSnap = withTimeoutOrNull(4500L) {
                        db.collection(col).document(localTicket.id).get().await()
                    } ?: continue

                    if (!docSnap.exists()) continue

                    val remoteUpdatedAt = docSnap.getLong("updatedAt") ?: localTicket.updatedAt
                    val remoteStatus = TicketStatus.fromCode(docSnap.getString("status") ?: localTicket.status.code)
                    val remoteLastMsg = docSnap.getString("lastMessage") ?: localTicket.lastMessage
                    val remoteSubject = docSnap.getString("subject").orEmpty().ifBlank { localTicket.subject }

                    if (force || remoteUpdatedAt > localTicket.updatedAt || remoteStatus != localTicket.status || remoteSubject != localTicket.subject) {
                        val updatedTicket = localTicket.copy(
                            subject = remoteSubject,
                            status = remoteStatus,
                            updatedAt = maxOf(remoteUpdatedAt, localTicket.updatedAt),
                            lastMessage = remoteLastMsg
                        )
                        updatedMap[localTicket.id] = updatedTicket

                        val msgs = refreshMessages(context, updatedTicket)
                        if (msgs.isNotEmpty()) {
                            saveCachedMessages(context, updatedTicket.id, msgs)
                            notifyIfNewAdminMessages(context, updatedTicket.id, msgs)
                        }
                    }
                } catch (e: Exception) {
                    if (isQuotaOrFallbackError(e)) markFirestoreDegraded()
                }
            }
        }

        val sorted = updatedMap.values.sortedByDescending { it.updatedAt }
        saveCachedTickets(context, sorted)
        sorted
    }

    suspend fun fetchTickets(context: Context): List<FeedbackTicket> =
        silentCheckForResponsesIfDue(context, isFreshLaunch = false)

    suspend fun deleteTicket(context: Context, ticket: FeedbackTicket) = withContext(Dispatchers.IO) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val deleted = (prefs.getStringSet(KEY_DELETED_TICKET_IDS, emptySet()) ?: emptySet()).toMutableSet()
        deleted.add(ticket.id)
        prefs.edit()
            .putStringSet(KEY_DELETED_TICKET_IDS, deleted)
            .remove(KEY_MESSAGES_PREFIX + ticket.id)
            .apply()
        val remaining = loadCachedTickets(context).filterNot { it.id == ticket.id }
        saveCachedTickets(context, remaining)

        val now = System.currentTimeMillis()
        if (ticket.backend == FeedbackBackend.SUPABASE_POSTGRES) {
            try {
                val payload = JSONObject().apply {
                    put("deleted_by_user", true)
                    put("tag", "deleted")
                    put("deleted_at", now)
                }
                patchSupabaseTicket(context, ticket.id, payload)
            } catch (_: Exception) {
            }
        } else if (ticket.backend == FeedbackBackend.FIREBASE_FIRESTORE && !isFirestoreDegraded() && isFirebaseAvailable(context)) {
            try {
                FirebaseFirestore.getInstance()
                    .collection(ticket.effectiveCollection())
                    .document(ticket.id)
                    .set(
                        mapOf(
                            "deletedByUser" to true,
                            "tag" to "deleted",
                            "deletedAt" to now
                        ),
                        SetOptions.merge()
                    )
                    .await()
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Local-first message stream (0 Firestore reads — no live snapshot listener).
     * Emits locally cached messages immediately; responses are synced via [silentCheckForResponsesIfDue].
     */
    fun observeMessages(context: Context, ticket: FeedbackTicket): Flow<List<FeedbackMessage>> = callbackFlow {
        val cached = getCachedMessages(context, ticket.id)
        trySend(cached)
        awaitClose { }
    }

    suspend fun refreshMessages(context: Context, ticket: FeedbackTicket): List<FeedbackMessage> = withContext(Dispatchers.IO) {
        if (ticket.backend == FeedbackBackend.FIREBASE_FIRESTORE && !isFirestoreDegraded() && isFirebaseAvailable(context)) {
            try {
                val primaryCol = ticket.effectiveCollection()
                var snap = FirebaseFirestore.getInstance()
                    .collection(primaryCol).document(ticket.id)
                    .collection("messages")
                    .orderBy("createdAt", Query.Direction.ASCENDING)
                    .get().await()
                if (snap.isEmpty && primaryCol != "tickets") {
                    snap = FirebaseFirestore.getInstance()
                        .collection("tickets").document(ticket.id)
                        .collection("messages")
                        .orderBy("createdAt", Query.Direction.ASCENDING)
                        .get().await()
                }
                return@withContext snap.documents.map { doc ->
                    FeedbackMessage(
                        id = doc.id,
                        ticketId = ticket.id,
                        sender = doc.getString("sender") ?: "user",
                        body = doc.getString("body") ?: "",
                        attachmentUrl = doc.getString("attachmentUrl"),
                        attachmentName = doc.getString("attachmentName"),
                        attachmentSize = doc.getLong("attachmentSize"),
                        createdAt = doc.getLong("createdAt") ?: 0L
                    )
                }
            } catch (_: Exception) {
            }
        }
        return@withContext try {
            fetchMessagesFromSupabase(context, ticket.id)
        } catch (_: Exception) {
            emptyList()
        }
    }

    // --- Firestore helpers (per-app folder -> per-type subcollection: apps/mello/{category}/{ticketId}) ---
    private fun collectionFor(category: TicketCategory): String = "apps/$APP_ID/${category.code}"

    private suspend fun createTicketInFirestore(ticket: FeedbackTicket, firstMsg: FeedbackMessage) {
        val db = FirebaseFirestore.getInstance()
        // Merge-write parent app doc so `apps/mello` appears as a real document in Firebase Console
        val appDocMap = hashMapOf(
            "appId" to APP_ID,
            "name" to APP_NAME,
            "updatedAt" to ticket.updatedAt
        )
        db.collection("apps").document(APP_ID).set(appDocMap, SetOptions.merge()).await()

        val col = ticket.effectiveCollection()
        val ticketDoc = db.collection(col).document(ticket.id)
        val ticketMap = hashMapOf(
            "id" to ticket.id,
            "appId" to APP_ID,
            "ownerId" to ticket.ownerId,
            "subject" to ticket.subject,
            "category" to ticket.category.code,
            "deviceInfo" to ticket.deviceInfo,
            "status" to ticket.status.code,
            "createdAt" to ticket.createdAt,
            "updatedAt" to ticket.updatedAt,
            "lastMessage" to ticket.lastMessage
        )
        ticketDoc.set(ticketMap).await()
        sendReplyInFirestore(ticket, firstMsg)
    }

    private suspend fun sendReplyInFirestore(ticket: FeedbackTicket, msg: FeedbackMessage) {
        val db = FirebaseFirestore.getInstance()
        val col = ticket.effectiveCollection()
        val msgMap = hashMapOf<String, Any?>(
            "id" to msg.id,
            "ticketId" to msg.ticketId,
            "sender" to msg.sender,
            "body" to msg.body,
            "attachmentUrl" to msg.attachmentUrl,
            "attachmentName" to msg.attachmentName,
            "attachmentSize" to msg.attachmentSize,
            "createdAt" to msg.createdAt
        )
        db.collection(col).document(ticket.id)
            .collection("messages").document(msg.id)
            .set(msgMap).await()
        db.collection(col).document(ticket.id)
            .update(mapOf("updatedAt" to msg.createdAt, "lastMessage" to msg.body)).await()
    }

    private suspend fun fetchTicketsFromFirestore(ownerId: String): List<FeedbackTicket> = coroutineScope {
        val db = FirebaseFirestore.getInstance()
        val collections = listOf("tickets_bug", "tickets_feature", "tickets_question", "tickets_review", "tickets")
        collections.map { col ->
            async {
                try {
                    val snap = db.collection(col)
                        .whereEqualTo("ownerId", ownerId)
                        .get().await()
                    snap.documents.map { doc ->
                        FeedbackTicket(
                            id = doc.id,
                            ownerId = doc.getString("ownerId") ?: ownerId,
                            category = TicketCategory.fromCode(doc.getString("category") ?: "question"),
                            deviceInfo = doc.getString("deviceInfo") ?: "",
                            status = TicketStatus.fromCode(doc.getString("status") ?: "open"),
                            createdAt = doc.getLong("createdAt") ?: 0L,
                            updatedAt = doc.getLong("updatedAt") ?: 0L,
                            lastMessage = doc.getString("lastMessage") ?: "",
                            backend = FeedbackBackend.FIREBASE_FIRESTORE,
                            collection = col
                        )
                    }
                } catch (_: Exception) {
                    emptyList()
                }
            }
        }.awaitAll().flatten()
    }

    // --- Supabase REST helpers ---
    private suspend fun createTicketInSupabase(context: Context, ticket: FeedbackTicket, firstMsg: FeedbackMessage) {
        val supaUrl = BuildConfig.SUPABASE_URL.trimEnd('/')
        val supaKey = BuildConfig.SUPABASE_PUBLISHABLE_KEY
        val bearer = ensureSupabaseSession(context).accessToken

        val tJson = JSONObject().apply {
            put("id", ticket.id)
            put("app_id", APP_ID)
            put("owner_id", ticket.ownerId)
            if (ticket.subject.isNotBlank()) put("subject", ticket.subject)
            put("category", ticket.category.code)
            put("device_info", ticket.deviceInfo)
            put("status", ticket.status.code)
            put("last_message", ticket.lastMessage)
            put("deleted_by_user", false)
            put("created_at", ticket.createdAt)
            put("updated_at", ticket.updatedAt)
        }
        try {
            postJsonWithRetry(context, "$supaUrl/rest/v1/tickets", supaKey, bearer, tJson)
        } catch (err: Exception) {
            val msgStr = err.message.orEmpty()
            if (ticket.subject.isNotBlank() && (msgStr.contains("PGRST204") || msgStr.contains("subject"))) {
                tJson.remove("subject")
                postJsonWithRetry(context, "$supaUrl/rest/v1/tickets", supaKey, bearer, tJson)
            } else {
                throw err
            }
        }
        sendReplyInSupabase(context, ticket.id, firstMsg, updateTicketRow = false)
    }

    private suspend fun sendReplyInSupabase(
        context: Context,
        ticketId: String,
        msg: FeedbackMessage,
        updateTicketRow: Boolean = true
    ) {
        val supaUrl = BuildConfig.SUPABASE_URL.trimEnd('/')
        val supaKey = BuildConfig.SUPABASE_PUBLISHABLE_KEY
        val bearer = ensureSupabaseSession(context).accessToken

        val mJson = JSONObject().apply {
            put("id", msg.id)
            put("ticket_id", ticketId)
            put("sender", msg.sender)
            put("body", msg.body)
            if (msg.attachmentUrl != null) put("attachment_url", msg.attachmentUrl)
            if (msg.attachmentName != null) put("attachment_name", msg.attachmentName)
            if (msg.attachmentSize != null) put("attachment_size", msg.attachmentSize)
            put("created_at", msg.createdAt)
        }
        postJsonWithRetry(context, "$supaUrl/rest/v1/ticket_messages", supaKey, bearer, mJson)

        if (updateTicketRow) {
            val patch = JSONObject().apply {
                put("updated_at", msg.createdAt)
                put("last_message", msg.body)
            }
            patchSupabaseTicket(context, ticketId, patch)
        }
    }

    private suspend fun patchSupabaseTicket(context: Context, ticketId: String, payload: JSONObject) {
        val supaUrl = BuildConfig.SUPABASE_URL.trimEnd('/')
        val supaKey = BuildConfig.SUPABASE_PUBLISHABLE_KEY
        val bearer = ensureSupabaseSession(context).accessToken
        val encodedId = URLEncoder.encode(ticketId, "UTF-8")
        val url = "$supaUrl/rest/v1/tickets?id=eq.$encodedId"
        try {
            patchJson(url, supaKey, bearer, payload)
        } catch (e: Exception) {
            if (e.message?.contains("401") == true) {
                val fresh = ensureSupabaseSession(context, forceRefresh = true).accessToken
                patchJson(url, supaKey, fresh, payload)
            } else {
                throw e
            }
        }
    }

    private suspend fun fetchTicketsFromSupabase(context: Context, ownerId: String): List<FeedbackTicket> {
        val supaUrl = BuildConfig.SUPABASE_URL.trimEnd('/')
        val supaKey = BuildConfig.SUPABASE_PUBLISHABLE_KEY
        if (supaUrl.isBlank() || supaKey.isBlank()) return emptyList()
        val bearer = ensureSupabaseSession(context).accessToken
        val encodedOwner = URLEncoder.encode(ownerId, "UTF-8")
        val url = "$supaUrl/rest/v1/tickets?owner_id=eq.$encodedOwner&app_id=eq.$APP_ID&order=updated_at.desc"
        val body = try {
            getJson(url, supaKey, bearer)
        } catch (e: Exception) {
            if (e.message?.contains("401") == true) {
                val fresh = ensureSupabaseSession(context, forceRefresh = true).accessToken
                getJson(url, supaKey, fresh)
            } else {
                throw e
            }
        }
        val arr = JSONArray(body)
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            FeedbackTicket(
                id = o.getString("id"),
                ownerId = o.optString("owner_id", ownerId),
                subject = o.optString("subject", ""),
                category = TicketCategory.fromCode(o.optString("category", "question")),
                deviceInfo = o.optString("device_info", ""),
                status = TicketStatus.fromCode(o.optString("status", "open")),
                createdAt = o.optLong("created_at", 0L),
                updatedAt = o.optLong("updated_at", 0L),
                lastMessage = o.optString("last_message", ""),
                backend = FeedbackBackend.SUPABASE_POSTGRES
            )
        }
    }

    private suspend fun fetchMessagesFromSupabase(context: Context, ticketId: String): List<FeedbackMessage> {
        val supaUrl = BuildConfig.SUPABASE_URL.trimEnd('/')
        val supaKey = BuildConfig.SUPABASE_PUBLISHABLE_KEY
        if (supaUrl.isBlank() || supaKey.isBlank()) return emptyList()
        val bearer = ensureSupabaseSession(context).accessToken
        val encodedId = URLEncoder.encode(ticketId, "UTF-8")
        val url = "$supaUrl/rest/v1/ticket_messages?ticket_id=eq.$encodedId&order=created_at.asc"
        val body = try {
            getJson(url, supaKey, bearer)
        } catch (e: Exception) {
            if (e.message?.contains("401") == true) {
                val fresh = ensureSupabaseSession(context, forceRefresh = true).accessToken
                getJson(url, supaKey, fresh)
            } else {
                throw e
            }
        }
        val arr = JSONArray(body)
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            FeedbackMessage(
                id = o.getString("id"),
                ticketId = ticketId,
                sender = o.optString("sender", "user"),
                body = o.optString("body", ""),
                attachmentUrl = o.optString("attachment_url", "").ifBlank { null },
                attachmentName = o.optString("attachment_name", "").ifBlank { null },
                attachmentSize = if (o.has("attachment_size") && !o.isNull("attachment_size")) o.optLong("attachment_size") else null,
                createdAt = o.optLong("created_at", 0L)
            )
        }
    }

    private suspend fun postJsonWithRetry(
        context: Context,
        urlStr: String,
        apiKey: String,
        bearer: String,
        payload: JSONObject
    ) {
        try {
            postJson(urlStr, apiKey, bearer, payload)
        } catch (e: Exception) {
            if (e.message?.contains("401") == true) {
                val fresh = ensureSupabaseSession(context, forceRefresh = true).accessToken
                postJson(urlStr, apiKey, fresh, payload)
            } else {
                throw e
            }
        }
    }

    private fun patchJson(urlStr: String, apiKey: String, bearer: String, payload: JSONObject) {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "PATCH"
            connectTimeout = 8000
            readTimeout = 8000
            doOutput = true
            setRequestProperty("apikey", apiKey)
            setRequestProperty("Authorization", "Bearer $bearer")
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Prefer", "return=minimal")
        }
        conn.outputStream.use { it.write(payload.toString().toByteArray()) }
        val code = conn.responseCode
        if (code !in 200..299) {
            val err = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: "HTTP $code"
            conn.disconnect()
            throw IllegalStateException("Supabase PATCH HTTP $code: $err")
        }
        conn.disconnect()
    }

    private fun postJson(urlStr: String, apiKey: String, bearer: String, payload: JSONObject) {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 8000
            readTimeout = 8000
            doOutput = true
            setRequestProperty("apikey", apiKey)
            setRequestProperty("Authorization", "Bearer $bearer")
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Prefer", "return=minimal")
        }
        conn.outputStream.use { it.write(payload.toString().toByteArray()) }
        val code = conn.responseCode
        if (code !in 200..299) {
            val err = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: "HTTP $code"
            conn.disconnect()
            throw IllegalStateException("Supabase HTTP $code: $err")
        }
        conn.disconnect()
    }

    private fun getJson(urlStr: String, apiKey: String, bearer: String): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 8000
            setRequestProperty("apikey", apiKey)
            setRequestProperty("Authorization", "Bearer $bearer")
        }
        val code = conn.responseCode
        if (code !in 200..299) {
            val err = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: "HTTP $code"
            conn.disconnect()
            throw IllegalStateException("Supabase HTTP $code: $err")
        }
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        conn.disconnect()
        return body
    }

    // --- Local cache helpers ---
    private fun cacheTicketLocally(context: Context, ticket: FeedbackTicket) {
        val current = loadCachedTickets(context).filter { it.id != ticket.id } + ticket
        saveCachedTickets(context, current.sortedByDescending { it.updatedAt })
    }

    private fun getDeletedTicketIds(context: Context): Set<String> =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getStringSet(KEY_DELETED_TICKET_IDS, emptySet()) ?: emptySet()

    private fun saveCachedMessages(context: Context, ticketId: String, list: List<FeedbackMessage>) {
        val arr = JSONArray()
        for (m in list) {
            arr.put(JSONObject().apply {
                put("id", m.id)
                put("ticketId", m.ticketId)
                put("sender", m.sender)
                put("body", m.body)
                put("attachmentUrl", m.attachmentUrl ?: JSONObject.NULL)
                put("attachmentName", m.attachmentName ?: JSONObject.NULL)
                put("attachmentSize", m.attachmentSize ?: JSONObject.NULL)
                put("createdAt", m.createdAt)
            })
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_MESSAGES_PREFIX + ticketId, arr.toString()).apply()
    }

    private fun loadCachedMessages(context: Context, ticketId: String): List<FeedbackMessage> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_MESSAGES_PREFIX + ticketId, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                FeedbackMessage(
                    id = o.getString("id"),
                    ticketId = o.optString("ticketId", ticketId),
                    sender = o.optString("sender", "user"),
                    body = o.optString("body", ""),
                    attachmentUrl = o.optString("attachmentUrl", "").takeIf { it.isNotBlank() && it != "null" },
                    attachmentName = o.optString("attachmentName", "").takeIf { it.isNotBlank() && it != "null" },
                    attachmentSize = if (o.isNull("attachmentSize")) null else o.optLong("attachmentSize"),
                    createdAt = o.optLong("createdAt", 0L)
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun saveCachedTickets(context: Context, list: List<FeedbackTicket>) {
        val arr = JSONArray()
        for (t in list) {
            arr.put(JSONObject().apply {
                put("id", t.id)
                put("ownerId", t.ownerId)
                put("subject", t.subject)
                put("category", t.category.code)
                put("deviceInfo", t.deviceInfo)
                put("status", t.status.code)
                put("createdAt", t.createdAt)
                put("updatedAt", t.updatedAt)
                put("lastMessage", t.lastMessage)
                put("backend", t.backend.name)
                put("collection", t.collection)
            })
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_TICKETS_JSON, arr.toString()).apply()
    }

    private fun loadCachedTickets(context: Context): List<FeedbackTicket> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_TICKETS_JSON, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                FeedbackTicket(
                    id = o.getString("id"),
                    ownerId = o.optString("ownerId", ""),
                    subject = o.optString("subject", ""),
                    category = TicketCategory.fromCode(o.optString("category", "question")),
                    deviceInfo = o.optString("deviceInfo", ""),
                    status = TicketStatus.fromCode(o.optString("status", "open")),
                    createdAt = o.optLong("createdAt", 0L),
                    updatedAt = o.optLong("updatedAt", 0L),
                    lastMessage = o.optString("lastMessage", ""),
                    backend = runCatching { FeedbackBackend.valueOf(o.optString("backend", "FIREBASE_FIRESTORE")) }
                        .getOrDefault(FeedbackBackend.FIREBASE_FIRESTORE),
                    collection = o.optString("collection", "")
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
