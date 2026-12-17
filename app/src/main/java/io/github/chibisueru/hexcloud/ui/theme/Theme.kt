package io.github.chibisueru.hexcloud.ui.theme

import io.github.chibisueru.hexcloud.shared.ui.ExpressiveTheme
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

// Fallback palette (used when Material You dynamic color is switched off), seed #1F5FBF.
@Composable
fun HexCloudTheme(themeMode: Int, dynamicColor: Boolean, content: @Composable () -> Unit) {
    val dark = when (themeMode) {
        1 -> false
        2 -> true
        else -> isSystemInDarkTheme()
    }
    val context = LocalContext.current
    val scheme = when {
        dynamicColor && dark -> dynamicDarkColorScheme(context)
        dynamicColor -> dynamicLightColorScheme(context)
        dark -> io.github.chibisueru.hexcloud.shared.ui.HexDarkColors
        else -> io.github.chibisueru.hexcloud.shared.ui.HexLightColors
    }
    // The app's own dark look has the flutterhex backdrop behind the pages.
    androidx.compose.runtime.CompositionLocalProvider(io.github.chibisueru.hexcloud.shared.ui.LocalHexBackdrop provides (!dynamicColor && dark)) {
        ExpressiveTheme(scheme, content)
    }
}
