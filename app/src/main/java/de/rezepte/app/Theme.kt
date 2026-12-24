package de.rezepte.app

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Bg = Color(0xFF14110F)
val Card = Color(0xFF211C18)
val Card2 = Color(0xFF2B2520)
val Accent = Color(0xFFFF8A3D)
val AccentDim = Color(0xFF3A2312)
val Muted = Color(0xFFBDB2A7)
val TextC = Color(0xFFF4ECE4)

@Composable
fun RezepteTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Accent, onPrimary = Color(0xFF1A0D00), background = Bg, onBackground = TextC,
            surface = Card, onSurface = TextC, surfaceVariant = Card2, onSurfaceVariant = Muted,
            secondaryContainer = AccentDim, onSecondaryContainer = Accent
        ),
        content = content
    )
}
