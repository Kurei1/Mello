package com.mealbooker.app.ui.screens

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Coffee
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.RateReview
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import com.mealbooker.app.ui.theme.BluePrimary

private val KofiCoral = Color(0xFFFF5E5B)
private val WebCyan = Color(0xFF38BDF8)

// =========================================================================
// EDIT YOUR PERSONAL MESSAGE HERE LATER (EN / FR / AR)
// =========================================================================
private const val KUREI_NOTE_EN =
    "Thanks for using Mello! (Personal note from Kurei coming soon...)"

private const val KUREI_NOTE_FR =
    "Merci d'utiliser Mello ! (Mot personnel de Kurei à venir...)"

private const val KUREI_NOTE_AR =
    "شكراً لاستخدامك Mello! (رسالة شخصية من Kurei قريباً...)"
// =========================================================================

@Composable
fun SupportScreen(
    langCode: String,
    onBack: () -> Unit,
    onOpenReview: () -> Unit
) {
    val ctx = LocalContext.current
    val colors = MaterialTheme.colorScheme
    BackHandler(onBack = onBack)

    fun tr(en: String, fr: String, ar: String): String = when (langCode) {
        "ar" -> ar
        "fr" -> fr
        else -> en
    }

    fun openUrl(url: String) {
        runCatching {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
        }
    }

    val projectLang = when (langCode) {
        "ar" -> "ar"
        "fr" -> "fr"
        else -> "en"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(38.dp)) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = tr("Back", "Retour", "رجوع"),
                    tint = colors.onBackground
                )
            }
            Text(
                tr("Support Mello", "Soutenir Mello", "ادعم Mello"),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = colors.onBackground
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Hero Card — Personal Note from Kurei
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = colors.surface,
                border = BorderStroke(1.dp, BluePrimary.copy(alpha = 0.30f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(54.dp)
                            .clip(CircleShape)
                            .background(KofiCoral.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.Favorite,
                            contentDescription = null,
                            tint = KofiCoral,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                    Text(
                        tr("A Note from Kurei", "Un mot de Kurei", "رسالة من Kurei"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = colors.onSurface,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        tr(KUREI_NOTE_EN, KUREI_NOTE_FR, KUREI_NOTE_AR),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        textAlign = TextAlign.Start,
                        lineHeight = 19.sp
                    )
                }
            }

            // 1. Ko-fi Support Card
            Surface(
                onClick = { openUrl("https://ko-fi.com/kurei1") },
                shape = RoundedCornerShape(20.dp),
                color = colors.surface,
                border = BorderStroke(1.dp, KofiCoral.copy(alpha = 0.40f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(KofiCoral.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.Coffee, null, tint = KofiCoral, modifier = Modifier.size(22.dp))
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            tr("Support on Ko-fi", "Soutenir sur Ko-fi", "الدعم عبر Ko-fi"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = colors.onSurface
                        )
                        Text(
                            tr(
                                "Buy me a coffee to help keep Mello updated",
                                "Offrez-moi un café pour aider à maintenir Mello à jour",
                                "اشترِ لي قهوة للمساعدة في إبقاء Mello محدّثاً"
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant
                        )
                        Text("ko-fi.com/kurei1", fontSize = 11.sp, color = KofiCoral, fontWeight = FontWeight.Medium)
                    }
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, null, tint = KofiCoral, modifier = Modifier.size(18.dp))
                }
            }

            // 2. Project Page & Reviews Card
            Surface(
                onClick = { openUrl("https://kurei.kureiuser.workers.dev/project?id=mello&lang=$projectLang") },
                shape = RoundedCornerShape(20.dp),
                color = colors.surface,
                border = BorderStroke(1.dp, WebCyan.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(WebCyan.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.Public, null, tint = WebCyan, modifier = Modifier.size(22.dp))
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            tr("Project Page & Reviews", "Page du projet & Avis", "صفحة المشروع والتقييمات"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = colors.onSurface
                        )
                        Text(
                            tr(
                                "Visit the Mello website & see community reviews",
                                "Visitez le site de Mello et découvrez les avis de la communauté",
                                "زُر موقع Mello واطّلع على تقييمات المجتمع"
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant
                        )
                        Text("kurei.kureiuser.workers.dev", fontSize = 11.sp, color = WebCyan, fontWeight = FontWeight.Medium)
                        Text(
                            tr(
                                "(LoL I don't even have a domain)",
                                "(MDR je n'ai même pas de nom de domaine)",
                                "(لول، لا أملك حتى نطاقاً خاصاً)"
                            ),
                            fontSize = 10.5.sp,
                            color = colors.onSurfaceVariant
                        )
                    }
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, null, tint = WebCyan, modifier = Modifier.size(18.dp))
                }
            }

            // 3. Write a Review shortcut (goes straight to Feedback -> Review)
            Surface(
                onClick = onOpenReview,
                shape = RoundedCornerShape(20.dp),
                color = colors.surface,
                border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.55f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(BluePrimary.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.RateReview, null, tint = BluePrimary, modifier = Modifier.size(22.dp))
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            tr("Write a Review", "Écrire un avis", "اكتب تقييماً"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onSurface
                        )
                        Text(
                            tr(
                                "Send a Review via Feedback — featured reviews appear on the project page!",
                                "Envoyez un avis via Feedback — les avis sélectionnés s'affichent sur la page du projet !",
                                "أرسل تقييماً عبر صفحة الملاحظات — التقييمات المميزة تظهر في صفحة المشروع!"
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}
