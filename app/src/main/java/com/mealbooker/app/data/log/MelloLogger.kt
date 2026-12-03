package com.mealbooker.app.data.log

import android.content.Context
import android.os.Build
import android.util.Log
import com.mealbooker.app.BuildConfig
import com.mealbooker.app.data.pref.SecurePreferences
import com.mealbooker.app.service.CalibrationStore
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Daily structured diagnostic log pipeline for Mello.
 *
 * - Stores one sanitized daily log file per day in `filesDir/logs/mello-YYYY-MM-DD.log`
 * - Automatically retains the last 7 days and caps each daily file at 512 KB
 * - Marks entries clearly: INFO | WARN | [ERR] | [CRASH]
 * - Redacts credentials/tokens/passwords before writing to disk
 * - Exports a compact feedback log bundle with an ERRORS & CRASHES SUMMARY header
 */
object MelloLogger {

    private const val LOGS_DIR_NAME = "logs"
    private const val FILE_PREFIX = "mello-"
    private const val FILE_EXT = ".log"
    private const val MAX_DAYS_RETAINED = 7
    private const val MAX_DAILY_BYTES = 512L * 1024L
    private const val MAX_EXPORT_BYTES = 220 * 1024

    private val writerExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "MelloLogger").apply { isDaemon = true }
    }

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var crashHandlerInstalled = false

    private val dayFmt = ThreadLocal.withInitial { SimpleDateFormat("yyyy-MM-dd", Locale.US) }
    private val tsFmt = ThreadLocal.withInitial { SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US) }

    private val secretPatterns = listOf(
        Regex("""(?i)(password|passwd|pwd|pass|token|apikey|api_key|bearer|authorization|secret)\s*[:=]\s*\S+"""),
        Regex("""(?i)\b(sb_publishable_[A-Za-z0-9._-]+|eyJ[A-Za-z0-9._-]{20,}|ghp_[A-Za-z0-9]+|gho_[A-Za-z0-9]+)\b"""),
        Regex("""\bUN[A-Za-z0-9]{8,}\b"""),
        Regex("""(?i)TICKET:[^|\s'"]+""")
    )

    fun init(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        writerExecutor.execute {
            runCatching { pruneOldLogs(ctx) }
        }
        i("App", "Mello started (v${BuildConfig.VERSION_NAME}, Android ${Build.VERSION.RELEASE} / API ${Build.VERSION.SDK_INT}, ${Build.MANUFACTURER} ${Build.MODEL})")
    }

    fun installCrashHandler(context: Context) {
        if (crashHandlerInstalled) return
        crashHandlerInstalled = true
        val ctx = context.applicationContext
        appContext = ctx
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val sw = StringWriter()
                throwable.printStackTrace(PrintWriter(sw))
                val stack = sw.toString().take(4000)
                writeLineSync(ctx, "[CRASH]", "Uncaught:${thread.name}", "${throwable.javaClass.simpleName}: ${throwable.message}\n$stack")
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    fun i(tag: String, message: String) {
        Log.i("Mello/$tag", message)
        enqueue("INFO ", tag, message)
    }

    fun w(tag: String, message: String) {
        Log.w("Mello/$tag", message)
        enqueue("WARN ", tag, message)
    }

    fun e(tag: String, message: String, throwable: Throwable? = null) {
        Log.e("Mello/$tag", message, throwable)
        val full = if (throwable != null) {
            val sw = StringWriter()
            throwable.printStackTrace(PrintWriter(sw))
            "$message | ${throwable.javaClass.simpleName}: ${throwable.message}\n${sw.toString().take(1500)}"
        } else {
            message
        }
        enqueue("[ERR]", tag, full)
    }

    private fun enqueue(level: String, tag: String, rawMessage: String) {
        val ctx = appContext ?: return
        writerExecutor.execute {
            runCatching { writeLineSync(ctx, level, tag, rawMessage) }
        }
    }

    internal fun sanitize(raw: String): String {
        var out = raw.replace("\r", "")
        for (re in secretPatterns) {
            out = re.replace(out, "[REDACTED]")
        }
        return out
    }

    private fun logsDir(context: Context): File =
        File(context.filesDir, LOGS_DIR_NAME).apply { if (!exists()) mkdirs() }

    private fun todayFile(context: Context): File {
        val day = dayFmt.get()?.format(Date()) ?: "unknown"
        return File(logsDir(context), "$FILE_PREFIX$day$FILE_EXT")
    }

    @Synchronized
    private fun writeLineSync(context: Context, level: String, tag: String, rawMessage: String) {
        val file = todayFile(context)
        if (file.exists() && file.length() > MAX_DAILY_BYTES) {
            // Keep the newest half when cap is reached
            val tail = file.readText().takeLast((MAX_DAILY_BYTES / 2).toInt())
            file.writeText("--- [Log trimmed to stay within 512 KB daily cap] ---\n$tail")
        }
        val ts = tsFmt.get()?.format(Date()) ?: ""
        val cleanTag = tag.take(24)
        val cleanMsg = sanitize(rawMessage).replace("\n", "\n    ")
        file.appendText("$ts | $level | [$cleanTag] $cleanMsg\n")
    }

    private fun pruneOldLogs(context: Context) {
        val dir = logsDir(context)
        val files = dir.listFiles { f -> f.isFile && f.name.startsWith(FILE_PREFIX) && f.name.endsWith(FILE_EXT) }
            ?.sortedByDescending { it.name }
            ?: return
        if (files.size > MAX_DAYS_RETAINED) {
            files.drop(MAX_DAYS_RETAINED).forEach { runCatching { it.delete() } }
        }
    }

    /**
     * Builds a sanitized, structured diagnostic log bundle (filename + UTF-8 bytes)
     * ready to attach to a Feedback ticket.
     */
    fun buildFeedbackLogPayload(context: Context): Pair<String, ByteArray> {
        val ctx = context.applicationContext
        val dir = logsDir(ctx)
        val recentFiles = dir.listFiles { f ->
            f.isFile && f.name.startsWith(FILE_PREFIX) && f.name.endsWith(FILE_EXT)
        }?.sortedByDescending { it.name }?.take(2)?.reversed().orEmpty()

        val allLines = mutableListOf<String>()
        for (f in recentFiles) {
            allLines.add("--- File: ${f.name} ---")
            runCatching { allLines.addAll(f.readLines().map { sanitize(it) }) }
        }

        val errLines = allLines.filter { it.contains("| [ERR] |") || it.contains("| [CRASH] |") }
        val warnCount = allLines.count { it.contains("| WARN  |") }
        val crashCount = allLines.count { it.contains("| [CRASH] |") }

        val prefs = runCatching { SecurePreferences(ctx) }.getOrNull()
        val lang = prefs?.appLanguage ?: "unknown"
        val calibDone = runCatching { CalibrationStore(ctx).getPoint("confirm_btn") != null }.getOrDefault(false)
        val day = dayFmt.get()?.format(Date()) ?: "logs"
        val fileName = "mello-logs-$day.txt"

        val sb = StringBuilder()
        sb.appendLine("==================================================")
        sb.appendLine("MELLO DIAGNOSTIC LOGS")
        sb.appendLine("==================================================")
        sb.appendLine("App Version : v${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE})")
        sb.appendLine("Device      : ${Build.MANUFACTURER} ${Build.MODEL}")
        sb.appendLine("Android     : ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        sb.appendLine("Language    : $lang")
        sb.appendLine("Calibrated  : $calibDone")
        sb.appendLine("Generated   : ${tsFmt.get()?.format(Date())}")
        sb.appendLine("Summary     : Errors=${errLines.size} | Crashes=$crashCount | Warnings=$warnCount")
        sb.appendLine("Privacy     : Sanitized (excludes student ID, password, ticket codes, and tokens; includes booking dates, meals, and restaurant names for debugging)")
        sb.appendLine()

        if (errLines.isNotEmpty()) {
            sb.appendLine("=== ERRORS & CRASHES SUMMARY (last ${minOf(errLines.size, 30)}) ===")
            errLines.takeLast(30).forEach { sb.appendLine(it) }
            sb.appendLine()
        }

        sb.appendLine("=== DAILY LOGS ===")
        if (allLines.isEmpty()) {
            sb.appendLine("(No log entries recorded yet)")
        } else {
            val joined = allLines.joinToString("\n")
            val trimmed = if (joined.length > MAX_EXPORT_BYTES) {
                "... [earlier lines truncated] ...\n" + joined.takeLast(MAX_EXPORT_BYTES)
            } else {
                joined
            }
            sb.appendLine(trimmed)
        }

        return fileName to sb.toString().toByteArray(Charsets.UTF_8)
    }
}
