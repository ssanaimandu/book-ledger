package com.bookledger.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext

@Composable
fun BookLedgerTheme(
    themeStyle: AppThemeStyle = AppThemeStyle.EDITORIAL_BOOKSTORE,
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val colorScheme = if (themeStyle == AppThemeStyle.DYNAMIC_EXPRESSIVE && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else if (themeStyle == AppThemeStyle.DYNAMIC_EXPRESSIVE) {
        if (darkTheme) expressiveFallbackDarkColorScheme() else expressiveFallbackLightColorScheme()
    } else {
        themeStyle.toColorScheme()
    }

    CompositionLocalProvider(LocalExpressiveMotion provides ExpressiveMotion()) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = themeStyle.toTypography(),
            shapes = themeStyle.toShapes(),
            content = content
        )
    }
}
