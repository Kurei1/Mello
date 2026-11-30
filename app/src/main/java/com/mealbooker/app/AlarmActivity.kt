package com.mealbooker.app

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mealbooker.app.actions.BookingAlertEvaluator
import com.mealbooker.app.actions.BookingPlanner
import com.mealbooker.app.data.pref.SecurePreferences
import com.mealbooker.app.service.BookingScheduler
import com.mealbooker.app.ui.theme.BlueAccent
import com.mealbooker.app.ui.theme.BlueLight
import com.mealbooker.app.ui.theme.BluePrimary
import com.mealbooker.app.ui.theme.BlueTransport

class AlarmActivity : ComponentActivity() {

    companion object {
        const val EXTRA_IS_TEST = "extra_is_test"
        const val EXTRA_URGENT_SUMMARY = "extra_urgent_summary"
        const val EXTRA_URGENT_DATES = "extra_urgent_dates"

        fun createIntent(
            context: Context,
            isTest: Boolean = false,
            urgentSummary: String? = null,
            urgentDateIsos: List<String> = emptyList()
        ): Intent {
            return Intent(context, AlarmActivity::class.java).apply {
                putExtra(EXTRA_IS_TEST, isTest)
                if (!urgentSummary.isNullOrBlank()) {
                    putExtra(EXTRA_URGENT_SUMMARY, urgentSummary)
                }
                if (urgentDateIsos.isNotEmpty()) {
                    putStringArrayListExtra(EXTRA_URGENT_DATES, ArrayList(urgentDateIsos))
                }
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
            }
        }
    }

    private var mediaPlayer: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var audioManager: AudioManager? = null
    private var previousAlarmVolume: Int? = null
    private var audioFocusRequest: AudioFocusRequest? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        volumeControlStream = AudioManager.STREAM_ALARM

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
            val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
            km?.requestDismissKeyguard(this, null)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val prefs = SecurePreferences(this)
        val isTest = intent.getBooleanExtra(EXTRA_IS_TEST, false)
        val urgentSummary = intent.getStringExtra(EXTRA_URGENT_SUMMARY)
        val urgentDates = intent.getStringArrayListExtra(EXTRA_URGENT_DATES).orEmpty()
        val dayCfg = BookingScheduler.getTodayAlertConfig(prefs)
        val snoozeMinutes = dayCfg.alarmSnoozeMinutes.coerceAtLeast(5)

        startAlarmSoundAndVibration(prefs)

        setContent {
            ObsidianPulseAlarmScreen(
                langCode = prefs.appLanguage,
                snoozeMinutes = snoozeMinutes,
                isTest = isTest,
                urgentSummary = urgentSummary,
                onBookNow = {
                    stopAlarmSoundAndVibration()
                    if (!isTest) {
                        com.mealbooker.app.actions.UserHabitLearner.recordAnswered(this)
                        BookingScheduler.triggerNow(this, isManual = true)
                    }
                    finish()
                },
                onSnooze = {
                    stopAlarmSoundAndVibration()
                    if (!isTest) {
                        com.mealbooker.app.actions.UserHabitLearner.recordMissed(this)
                        BookingScheduler.scheduleSnoozeAlarm(this, snoozeMinutes)
                    }
                    finish()
                },
                onDismiss = {
                    stopAlarmSoundAndVibration()
                    if (!isTest) {
                        com.mealbooker.app.actions.UserHabitLearner.recordMissed(this)
                        val toSettle = urgentDates.ifEmpty {
                            BookingAlertEvaluator.evaluateBlocking(this).urgentDateIsos
                        }
                        BookingAlertEvaluator.markDatesSettled(this, toSettle)
                        BookingPlanner.clearPendingTodo(this)
                        BookingScheduler.cancelRecheckLoop(this)
                    }
                    finish()
                }
            )
        }
    }

    private fun startAlarmSoundAndVibration(prefs: SecurePreferences) {
        val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        audioManager = am
        val alarmAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        if (am != null) {
            try {
                val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_ALARM)
                val curVol = am.getStreamVolume(AudioManager.STREAM_ALARM)
                val targetVol = (maxVol * 0.85f).toInt().coerceIn(1, maxVol)
                if (curVol < targetVol) {
                    previousAlarmVolume = curVol
                    am.setStreamVolume(AudioManager.STREAM_ALARM, targetVol, 0)
                }
            } catch (_: SecurityException) {
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(alarmAttrs)
                    .build()
                audioFocusRequest = req
                am.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(null, AudioManager.STREAM_ALARM, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            }
        }

        try {
            val uriStr = prefs.alarmSoundUri.trim()
            val uri: Uri = when {
                uriStr == "mello_default" ->
                    Uri.parse("android.resource://$packageName/${R.raw.alarm_default}")
                uriStr.isNotEmpty() ->
                    Uri.parse(uriStr)
                else ->
                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                        ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                        ?: Uri.parse("android.resource://$packageName/${R.raw.alarm_default}")
            }

            mediaPlayer = MediaPlayer().apply {
                setAudioAttributes(alarmAttrs)
                setDataSource(this@AlarmActivity, uri)
                setVolume(1.0f, 1.0f)
                isLooping = prefs.alarmLoopEnabled
                prepare()
                start()
            }
        } catch (_: Exception) {
            // Fallback to bundled alarm_default if custom URI is unavailable
            try {
                mediaPlayer?.release()
                val fallbackUri = Uri.parse("android.resource://$packageName/${R.raw.alarm_default}")
                mediaPlayer = MediaPlayer().apply {
                    setAudioAttributes(alarmAttrs)
                    setDataSource(this@AlarmActivity, fallbackUri)
                    setVolume(1.0f, 1.0f)
                    isLooping = prefs.alarmLoopEnabled
                    prepare()
                    start()
                }
            } catch (_: Exception) {
            }
        }

        if (prefs.vibrateNotificationEnabled) {
            vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            val pattern = longArrayOf(0, 500, 350, 500, 700)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator?.vibrate(VibrationEffect.createWaveform(pattern, 0))
            } else {
                @Suppress("DEPRECATION")
                vibrator?.vibrate(pattern, 0)
            }
        }
    }

    private fun stopAlarmSoundAndVibration() {
        try {
            mediaPlayer?.stop()
        } catch (_: Exception) {
        }
        try {
            mediaPlayer?.release()
        } catch (_: Exception) {
        }
        mediaPlayer = null

        try {
            vibrator?.cancel()
        } catch (_: Exception) {
        }
        vibrator = null

        val prevVol = previousAlarmVolume
        if (prevVol != null) {
            try {
                audioManager?.setStreamVolume(AudioManager.STREAM_ALARM, prevVol, 0)
            } catch (_: SecurityException) {
            }
            previousAlarmVolume = null
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest?.let { audioManager?.abandonAudioFocusRequest(it) }
            audioFocusRequest = null
        }
    }

    override fun onDestroy() {
        stopAlarmSoundAndVibration()
        super.onDestroy()
    }
}

@Composable
private fun ObsidianPulseAlarmScreen(
    langCode: String,
    snoozeMinutes: Int,
    isTest: Boolean,
    urgentSummary: String? = null,
    onBookNow: () -> Unit,
    onSnooze: () -> Unit,
    onDismiss: () -> Unit
) {
    val infinite = rememberInfiniteTransition(label = "alarmPulse")
    val ring1Progress by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ring1"
    )
    val ring2Progress by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2000, delayMillis = 650, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ring2"
    )

    val titleText = when (langCode) {
        "ar" -> "ميلو يتصل بك"
        "fr" -> "Mello vous appelle"
        else -> "Mello is calling you"
    }
    val subtitleText = if (!urgentSummary.isNullOrBlank()) {
        urgentSummary
    } else {
        when (langCode) {
            "ar" -> "وجباتك القادمة غير مؤكدة بعد"
            "fr" -> "Vos prochains repas ne sont pas encore confirmés"
            else -> "Your upcoming meals aren't confirmed yet"
        }
    }
    val hintText = when (langCode) {
        "ar" -> "اضغط لحجز جميع الأيام المعلقة دفعة واحدة"
        "fr" -> "Appuyez pour réserver tous les jours en attente"
        else -> "Tap Book All Now to reserve all pending days at once"
    }
    val bookNowText = when (langCode) {
        "ar" -> "احجز الكل الآن"
        "fr" -> "Tout réserver"
        else -> "Book All Now"
    }
    val snoozeH = snoozeMinutes / 60
    val snoozeM = snoozeMinutes % 60
    val snoozeDurationText = when {
        snoozeH > 0 && snoozeM > 0 -> "${snoozeH}h ${snoozeM}m"
        snoozeH > 0 -> "${snoozeH}h"
        else -> "${snoozeM}m"
    }
    val snoozeDurationAr = when {
        snoozeH > 0 && snoozeM > 0 -> "${snoozeH}س ${snoozeM}د"
        snoozeH > 0 -> "${snoozeH}س"
        else -> "${snoozeM}د"
    }
    val snoozeText = when (langCode) {
        "ar" -> "غفوة $snoozeDurationAr"
        "fr" -> "Rappel $snoozeDurationText"
        else -> "Snooze $snoozeDurationText"
    }
    val dismissText = when (langCode) {
        "ar" -> "إيقاف"
        "fr" -> "Ignorer"
        else -> "Dismiss"
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(Color(0xFF172554), Color(0xFF0B0F17)),
                    radius = 1100f
                )
            )
            .systemBarsPadding()
            .padding(horizontal = 24.dp, vertical = 28.dp)
    ) {
        // Top label
        Text(
            text = if (isTest) "MELLO ALARM • TEST" else "MELLO ALARM",
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.6.sp,
            color = BlueLight.copy(alpha = 0.8f),
            modifier = Modifier.align(Alignment.TopCenter)
        )

        // Center pulsing mascot + call headline
        Column(
            modifier = Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier.size(210.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(164.dp)
                        .scale(0.92f + 0.42f * ring1Progress)
                        .alpha((1f - ring1Progress).coerceIn(0f, 0.75f))
                        .border(2.dp, BlueAccent, CircleShape)
                )
                Box(
                    modifier = Modifier
                        .size(164.dp)
                        .scale(0.92f + 0.42f * ring2Progress)
                        .alpha((1f - ring2Progress).coerceIn(0f, 0.75f))
                        .border(2.dp, Color(0xFF38BDF8), CircleShape)
                )
                Box(
                    modifier = Modifier
                        .size(152.dp)
                        .clip(CircleShape)
                        .border(2.5.dp, Color(0xFF5CE2FF).copy(alpha = 0.65f), CircleShape)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.mello_spoon_calling),
                        contentDescription = "Mello Calling",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .scale(1.1f)
                    )
                }
            }

            Spacer(modifier = Modifier.height(28.dp))

            Text(
                text = titleText,
                fontSize = 28.sp,
                fontWeight = FontWeight.ExtraBold,
                color = Color(0xFFF8FAFC),
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = subtitleText,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFF93C5FD),
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = hintText,
                fontSize = 12.sp,
                color = Color(0xFF64748B),
                textAlign = TextAlign.Center,
                lineHeight = 17.sp
            )
        }

        // Bottom pill actions
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Button(
                onClick = onBookNow,
                shape = RoundedCornerShape(999.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent),
                contentPadding = PaddingValues(0.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.horizontalGradient(listOf(BluePrimary, BlueTransport)),
                            RoundedCornerShape(999.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = bookNowText,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onSnooze,
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, Color(0xFF232F42)),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = Color(0xFF131B26),
                        contentColor = Color(0xFFCBD5E1)
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                ) {
                    Text(snoozeText, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                }

                OutlinedButton(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, Color(0xFF232F42)),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = Color(0xFF131B26),
                        contentColor = Color(0xFF94A3B8)
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                ) {
                    Text(dismissText, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
