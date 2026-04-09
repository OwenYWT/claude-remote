package com.clauderemote.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

// ═══════════════════════════════════════
//  Brand
// ═══════════════════════════════════════
val ClaudeOrange = Color(0xFFDA7756)

// ═══════════════════════════════════════
//  Backgrounds (iOS-style light)
// ═══════════════════════════════════════
val BgPage = Color(0xFFF2F2F7)        // iOS grouped background
val BgCard = Color(0xFFFFFFFF)         // Cards, nav bars, input bars
val BgSecondary = Color(0xFFE5E5EA)    // Secondary elements

// ═══════════════════════════════════════
//  Text hierarchy
// ═══════════════════════════════════════
val TextPrimary = Color(0xFF1C1C1E)
val TextSecondary = Color(0xFF3C3C43)  // use with alpha 0.6
val TextTertiary = Color(0xFF8E8E93)

// ═══════════════════════════════════════
//  Chat bubbles (iMessage-style)
// ═══════════════════════════════════════
val UserBubbleBg = ClaudeOrange
val UserBubbleText = Color.White
val AssistantBubbleBg = Color(0xFFE9E9EB)
val AssistantBubbleText = Color(0xFF1C1C1E)

// ═══════════════════════════════════════
//  Terminal / Output area
// ═══════════════════════════════════════
val TerminalBg = Color(0xFFF2F2F7)
val TerminalText = Color(0xFF1C1C1E)

// ═══════════════════════════════════════
//  Semantic output colors (iOS system)
// ═══════════════════════════════════════
val AssistantColor = Color(0xFF1C1C1E)
val UserColor = Color.White
val ToolUseColor = Color(0xFF007AFF)      // iOS blue
val ToolResultColor = Color(0xFF34C759)    // iOS green
val ErrorColor = Color(0xFFFF3B30)         // iOS red
val SystemColor = Color(0xFFAEAEB2)

// ═══════════════════════════════════════
//  Status colors (iOS system palette)
// ═══════════════════════════════════════
val StatusRunning = Color(0xFF34C759)      // iOS green
val StatusIdle = Color(0xFF5856D6)         // iOS purple
val StatusWaiting = Color(0xFFFF9500)      // iOS orange
val StatusStopped = Color(0xFF8E8E93)      // iOS gray
val StatusError = Color(0xFFFF3B30)        // iOS red

// ═══════════════════════════════════════
//  Diff preview
// ═══════════════════════════════════════
val DiffBg = Color(0xFFF6F8FA)
val DiffRed = Color(0xFFCF222E)
val DiffGreen = Color(0xFF1A7F37)

// ═══════════════════════════════════════
//  Separator
// ═══════════════════════════════════════
val Separator = Color(0xFFC6C6C8)

// ═══════════════════════════════════════
//  Surface tint (kept for legacy)
// ═══════════════════════════════════════
val BgSurface = BgCard
val BgElevated = BgCard

// ═══════════════════════════════════════
//  Color Scheme
// ═══════════════════════════════════════
private val LightColorScheme = lightColorScheme(
    primary = ClaudeOrange,
    secondary = Color(0xFFE8C8A0),
    background = BgPage,
    surface = BgCard,
    surfaceVariant = BgPage,
    surfaceContainerHigh = BgCard,
    onPrimary = Color.White,
    onSecondary = TextPrimary,
    onBackground = TextPrimary,
    onSurface = TextPrimary,
    onSurfaceVariant = TextSecondary,
    error = ErrorColor,
    primaryContainer = Color(0xFFFFF0EB),
    onPrimaryContainer = ClaudeOrange,
    secondaryContainer = Color(0xFFF2F2F7),
    onSecondaryContainer = TextSecondary,
    outline = Separator,
    outlineVariant = Color(0xFFE5E5EA),
)

// ═══════════════════════════════════════
//  Shapes
// ═══════════════════════════════════════
val AppShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun ClaudeRemoteTheme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = LightColorScheme,
        shapes = AppShapes,
        content = content
    )
}
