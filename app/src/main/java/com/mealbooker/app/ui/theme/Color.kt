package com.mealbooker.app.ui.theme

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

// Obsidian Dark Theme
val DarkBg = Color(0xFF0B0F17)
val DarkSurface = Color(0xFF131B26)
val DarkSurfaceElevated = Color(0xFF1B2433)
val DarkBorder = Color(0xFF232F42)
val DarkBorderActive = Color(0xFF3B82F6)

val TextPrimaryDark = Color(0xFFF1F5F9)
val TextSecondaryDark = Color(0xFF8B9BB4)
val TextMutedDark = Color(0xFF5E6F88)

// Clean Light Theme
val LightBg = Color(0xFFF8FAFC)
val LightSurface = Color(0xFFFFFFFF)
val LightSurfaceElevated = Color(0xFFF1F5F9)
val LightBorder = Color(0xFFE2E8F0)
val LightBorderActive = Color(0xFF2563EB)

val TextPrimaryLight = Color(0xFF0F172A)
val TextSecondaryLight = Color(0xFF475569)
val TextMutedLight = Color(0xFF94A3B8)

// Primary Brand Accents (#03 Arctic Slate Blue)
val BluePrimary = Color(0xFF2563EB)
val BlueAccent = Color(0xFF3B82F6)
val BlueLight = Color(0xFF60A5FA)
val BlueSubtle = Color(0x2460A5FA)

// Semantic Success / Booked Accents (Emerald)
val EmeraldPrimary = Color(0xFF059669)
val EmeraldAccent = Color(0xFF10B981)
val EmeraldLight = Color(0xFF34D399)
val EmeraldSubtle = Color(0x2610B981)

val OrangeMeal = Color(0xFFF97316)
val BlueTransport = Color(0xFF0EA5E9)
val RedError = Color(0xFFEF4444)
val RedErrorBg = Color(0x26EF4444)

data class TicketColorPreset(
    val id: String,
    val gradStart: Color,
    val gradEnd: Color
)

object TicketColorPresets {
    val ALL = listOf(
        TicketColorPreset("amber", Color(0xFFD97706), Color(0xFF78350F)),
        TicketColorPreset("rose", Color(0xFFE11D48), Color(0xFF881337)),
        TicketColorPreset("indigo", Color(0xFF4F46E5), Color(0xFF312E81)),
        TicketColorPreset("emerald", Color(0xFF10B981), Color(0xFF064E3B)),
        TicketColorPreset("ocean", Color(0xFF0284C7), Color(0xFF0C4A6E)),
        TicketColorPreset("violet", Color(0xFF9333EA), Color(0xFF581C87)),
        TicketColorPreset("teal", Color(0xFF0D9488), Color(0xFF134E4A)),
        TicketColorPreset("sunset", Color(0xFFEA580C), Color(0xFF7C2D12))
    )

    var version by mutableIntStateOf(0)

    fun byId(id: String, fallbackId: String): TicketColorPreset =
        ALL.firstOrNull { it.id == id } ?: ALL.first { it.id == fallbackId }
}
