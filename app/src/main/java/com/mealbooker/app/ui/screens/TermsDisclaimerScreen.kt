package com.mealbooker.app.ui.screens

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mealbooker.app.ui.theme.BluePrimary
import java.util.Locale

object TermsStore {
    private const val PREFS_NAME = "mello_terms_prefs"
    private const val KEY_ACCEPTED = "terms_accepted_v2"

    fun isAccepted(context: Context): Boolean =
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ACCEPTED, false)

    fun setAccepted(context: Context) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ACCEPTED, true)
            .apply()
    }
}

private data class TermsPoint(
    val heading: String,
    val body: String
)

@Composable
fun TermsDisclaimerScreen(
    initialLang: String = "",
    onLanguageSelected: (String) -> Unit = {},
    onAgree: (String) -> Unit,
    onDisagreeAndClose: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val defaultLang = remember(initialLang) {
        when (initialLang.lowercase(Locale.US)) {
            "ar", "fr", "en" -> initialLang.lowercase(Locale.US)
            else -> when (Locale.getDefault().language.lowercase(Locale.US)) {
                "ar" -> "ar"
                "fr" -> "fr"
                else -> "en"
            }
        }
    }
    var selectedLang by remember { mutableStateOf(defaultLang) }
    var checked by remember { mutableStateOf(false) }

    val dir = if (selectedLang == "ar") LayoutDirection.Rtl else LayoutDirection.Ltr

    val title = when (selectedLang) {
        "ar" -> "شروط الاستخدام وإخلاء المسؤولية"
        "fr" -> "Conditions d'utilisation et clause de non-responsabilité"
        else -> "Terms of Use & Disclaimer"
    }

    val points = when (selectedLang) {
        "ar" -> listOf(
            TermsPoint(
                heading = "تطبيق غير رسمي ومستقل",
                body = "تطبيق Mello هو أداة طلابية غير رسمية ومستقلة، وليس تابعاً لوزارة التعليم العالي والبحث العلمي (MESRS) أو الديوان الوطني للخدمات الجامعية (ONOU) أو فريق PROGRES الرسمي."
            ),
            TermsPoint(
                heading = "بدون حقن أو هندسة عكسية",
                body = "لا يقوم Mello بأي حقن برمجي أو تعديل أو هندسة عكسية لتطبيق PROGRES الأصلي؛ كل ما يفعله هو استخدام صلاحية إمكانية الوصول التي تمنحها له لتنفيذ ماكرو تلقائي على الشاشة."
            ),
            TermsPoint(
                heading = "تسجيل الدخول والمصادقة الثنائية (2FA)",
                body = "أثناء الحجز، قد يضغط Mello على «لاحقاً» في شاشة تذكير المصادقة الثنائية ويسجّل الدخول بكلمة المرور المحفوظة بدلاً من البصمة. وإذا كانت المصادقة الثنائية (2FA) مفعّلة على حسابك في PROGRES، يتوقف Mello مؤقتاً ويمنحك مؤقتاً لمدة دقيقتين (مع خيار التمديد) لإدخال الرمز يدوياً ثم يستأنف الحجز تلقائياً."
            ),
            TermsPoint(
                heading = "خصوصية محلية بالكامل",
                body = "بيانات دخولك تبقى مشفّرة داخل جهازك ولا تغادره أبداً."
            ),
            TermsPoint(
                heading = "إحصاءات التثبيت وسجلات الأخطاء",
                body = "يسجّل Mello التثبيت مرة واحدة فقط (عنوان IP مجزّأ/مشفّر والبلد فقط) لحساب التثبيتات، ولا تُرسل سجلات التشخيص (بدون بيانات دخول أو رموز تذاكر) إلا عندما تختار إرفاقها مع بلاغ عن خطأ."
            ),
            TermsPoint(
                heading = "عدم مقاطعة الهاتف أثناء الحجز",
                body = "لمس الهاتف أو استخدامه أثناء الحجز قد يؤدي إلى ضغط التطبيق على أزرار خاطئة، ولا يتحمل المطوّر أي مسؤولية عن أي ضغطات أو إجراءات غير مقصودة."
            ),
            TermsPoint(
                heading = "إيقاف في أي وقت",
                body = "إذا كنت تحتاج هاتفك، يمكنك إيقاف الحجز في أي لحظة وتركه يحجز في وقت آخر يناسبك."
            )
        )
        "fr" -> listOf(
            TermsPoint(
                heading = "Application non officielle et indépendante",
                body = "Mello est un outil étudiant non officiel et indépendant, non affilié au MESRS, à l'ONOU ni à l'équipe officielle PROGRES."
            ),
            TermsPoint(
                heading = "Aucune modification ni rétro-ingénierie",
                body = "Mello n'injecte aucun code et ne modifie pas l'application officielle PROGRES. Il utilise uniquement l'autorisation d'accessibilité que vous accordez pour exécuter une macro à l'écran (en appuyant sur les mêmes boutons que vous)."
            ),
            TermsPoint(
                heading = "Connexion et double authentification (2FA)",
                body = "Pendant la réservation, Mello peut appuyer sur « Plus tard » sur l'écran d'invitation 2FA et se connecter avec votre mot de passe enregistré au lieu de l'empreinte. Si la 2FA est activée sur votre compte PROGRES, Mello se met en pause avec un minuteur de 2 minutes (prolongeable) pour vous laisser saisir le code manuellement, puis reprend automatiquement."
            ),
            TermsPoint(
                heading = "Confidentialité locale",
                body = "Vos identifiants restent chiffrés sur votre appareil et ne le quittent jamais."
            ),
            TermsPoint(
                heading = "Comptage des installations et journaux de bugs",
                body = "Mello enregistre les installations une seule fois (IP hachée et pays uniquement) et n'envoie les journaux de diagnostic (sans identifiants ni codes de ticket) qu'avec vos signalements de bugs."
            ),
            TermsPoint(
                heading = "Ne pas toucher pendant la réservation",
                body = "Utiliser votre téléphone pendant que Mello réserve peut l'amener à appuyer au mauvais endroit. Le développeur décline toute responsabilité en cas d'actions involontaires."
            ),
            TermsPoint(
                heading = "Arrêt à tout moment",
                body = "Si vous avez besoin de votre téléphone, vous pouvez arrêter la réservation à tout moment et la laisser s'exécuter plus tard."
            )
        )
        else -> listOf(
            TermsPoint(
                heading = "Unofficial & independent app",
                body = "Mello is an unofficial, independent tool and is not affiliated with MESRS, ONOU, or the official PROGRES team."
            ),
            TermsPoint(
                heading = "No hacking or reverse engineering",
                body = "Mello does not inject code into, modify, or reverse-engineer the official PROGRES app. It only uses the Accessibility permission you grant to run an on-screen macro (tapping the same buttons you would)."
            ),
            TermsPoint(
                heading = "Login & Two-Factor (2FA) note",
                body = "During booking, Mello may tap \"Later\" on an optional 2FA setup prompt and log in with your saved password instead of fingerprint. If 2FA is enabled on your PROGRES account, Mello pauses with an extendable 2-minute countdown so you can enter your code manually, then resumes booking automatically."
            ),
            TermsPoint(
                heading = "Local-only privacy",
                body = "Your login info stays encrypted on your device and never leaves it."
            ),
            TermsPoint(
                heading = "Install stats & bug report logs",
                body = "Mello registers installs once (hashed IP and country only) and sends diagnostic logs (without credentials or ticket codes) only when you attach them to a bug report."
            ),
            TermsPoint(
                heading = "Do not interfere while booking",
                body = "Touching or using your phone while Mello is booking can cause it to tap the wrong things. The developer takes no responsibility for any unintended taps or actions."
            ),
            TermsPoint(
                heading = "Stop anytime",
                body = "If you need your phone, you can stop the booking at any time and let it run later at a different time."
            )
        )
    }

    val checkboxLabel = when (selectedLang) {
        "ar" -> "قرأت هذه الشروط وأوافق عليها، وأتحمل المسؤولية الكاملة عن استخدامي لتطبيق Mello."
        "fr" -> "J'ai lu et j'accepte ces conditions, et j'assume l'entière responsabilité de mon utilisation de Mello."
        else -> "I have read and agree to these terms, and I take full responsibility for my use of Mello."
    }

    val agreeLabel = when (selectedLang) {
        "ar" -> "موافقة ومتابعة"
        "fr" -> "Accepter et continuer"
        else -> "Agree & Continue"
    }

    val disagreeLabel = when (selectedLang) {
        "ar" -> "أرفض وإغلاق التطبيق"
        "fr" -> "Refuser et fermer"
        else -> "Disagree & Close"
    }

    CompositionLocalProvider(LocalLayoutDirection provides dir) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.background)
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Language selector pill (EN / FR / AR)
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = colors.surface,
                border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.55f))
            ) {
                Row(
                    modifier = Modifier.padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf("en" to "English", "fr" to "Français", "ar" to "العربية").forEach { (code, label) ->
                        val active = selectedLang == code
                        Surface(
                            onClick = {
                                selectedLang = code
                                onLanguageSelected(code)
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = if (active) BluePrimary else Color.Transparent
                        ) {
                            Text(
                                text = label,
                                fontSize = 12.5.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                color = if (active) Color.White else colors.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(18.dp))

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(58.dp)
                        .clip(CircleShape)
                        .background(BluePrimary.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Default.Gavel,
                        contentDescription = null,
                        tint = BluePrimary,
                        modifier = Modifier.size(28.dp)
                    )
                }

                Spacer(Modifier.height(12.dp))

                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    color = colors.onBackground
                )

                Spacer(Modifier.height(16.dp))

                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = colors.surface,
                    border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(11.dp)
                    ) {
                        points.forEachIndexed { idx, pt ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                Box(
                                    modifier = Modifier
                                        .padding(top = 6.dp)
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(BluePrimary)
                                )
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = pt.heading,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.5.sp,
                                        color = colors.onSurface
                                    )
                                    Text(
                                        text = pt.body,
                                        fontSize = 12.5.sp,
                                        lineHeight = 18.5.sp,
                                        color = colors.onSurfaceVariant
                                    )
                                }
                            }
                            if (idx < points.lastIndex) {
                                HorizontalDivider(color = colors.outline.copy(alpha = 0.25f))
                            }
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (checked) BluePrimary.copy(alpha = 0.12f) else colors.surface,
                    border = BorderStroke(
                        1.dp,
                        if (checked) BluePrimary.copy(alpha = 0.55f) else colors.outline.copy(alpha = 0.55f)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { checked = !checked }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { checked = it },
                            colors = CheckboxDefaults.colors(
                                checkedColor = BluePrimary,
                                checkmarkColor = Color.White
                            )
                        )
                        Text(
                            text = checkboxLabel,
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            Button(
                onClick = { onAgree(selectedLang) },
                enabled = checked,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = BluePrimary,
                    contentColor = Color.White
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text(agreeLabel, fontWeight = FontWeight.Bold, fontSize = 14.5.sp)
            }

            Spacer(Modifier.height(4.dp))

            TextButton(
                onClick = onDisagreeAndClose,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = disagreeLabel,
                    fontSize = 13.sp,
                    color = colors.onSurfaceVariant
                )
            }
        }
    }
}
