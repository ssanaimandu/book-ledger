package com.bookledger.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

enum class AppThemeStyle(
    val code: String,
    val displayName: String,
    val isDark: Boolean,
    val previewColors: List<Color>
) {
    DYNAMIC_EXPRESSIVE(
        code = "M3E",
        displayName = "다이나믹 익스프레시브",
        isDark = false,
        previewColors = listOf(Color(0xFFF3F8F6), Color(0xFF006A60), Color(0xFFB34B2E))
    ),
    EDITORIAL_BOOKSTORE(
        code = "AD1",
        displayName = "에디토리얼 서점",
        isDark = false,
        previewColors = listOf(Color(0xFFFAF6F0), Color(0xFFC85A32), Color(0xFF26201B))
    ),
    KYOTO_PAPER(
        code = "AD2",
        displayName = "교토 페이퍼",
        isDark = false,
        previewColors = listOf(Color(0xFFFDFCFA), Color(0xFF1C1917), Color(0xFFA8A29E))
    ),
    MODERN_INDIGO(
        code = "AD3",
        displayName = "모던 인디고",
        isDark = false,
        previewColors = listOf(Color(0xFFF5F3FF), Color(0xFF4F46E5), Color(0xFF9333EA))
    ),
    MIDNIGHT_OLED(
        code = "AD4",
        displayName = "미드나잇 OLED",
        isDark = true,
        previewColors = listOf(Color(0xFF090A0D), Color(0xFF151821), Color(0xFFF5B041))
    ),
    TACTILE_BENTO(
        code = "AD5",
        displayName = "택타일 벤토",
        isDark = false,
        previewColors = listOf(Color(0xFFF1F5F9), Color(0xFF0EA5E9), Color(0xFF10B981))
    ),
    FOREST_LIBRARY(
        code = "AD6",
        displayName = "포레스트 도서관",
        isDark = false,
        previewColors = listOf(Color(0xFFF8F4EC), Color(0xFF1B3B2B), Color(0xFFC59B43))
    ),
    PASTEL_CLAY(
        code = "AD7",
        displayName = "파스텔 클레이",
        isDark = false,
        previewColors = listOf(Color(0xFFFBF8FF), Color(0xFF8B5CF6), Color(0xFFFFE8DB))
    ),
    SWISS_GRID(
        code = "AD8",
        displayName = "스위스 그리드",
        isDark = false,
        previewColors = listOf(Color(0xFFFFFFFF), Color(0xFF111111), Color(0xFFE63946))
    );

    companion object {
        fun fromName(raw: String?): AppThemeStyle =
            entries.firstOrNull { it.name == raw || it.code.equals(raw, ignoreCase = true) }
                ?: EDITORIAL_BOOKSTORE
    }
}

internal fun expressiveFallbackLightColorScheme(): ColorScheme = lightColorScheme(
    primary = Color(0xFF006A60),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFA6F2E4),
    onPrimaryContainer = Color(0xFF00201C),
    secondary = Color(0xFF4A635F),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCCE8E2),
    onSecondaryContainer = Color(0xFF05201C),
    tertiary = Color(0xFFB34B2E),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFDBD0),
    onTertiaryContainer = Color(0xFF3A0B00),
    background = Color(0xFFF4FAF8),
    onBackground = Color(0xFF161D1C),
    surface = Color(0xFFF4FAF8),
    onSurface = Color(0xFF161D1C),
    surfaceVariant = Color(0xFFDAE5E2),
    onSurfaceVariant = Color(0xFF3F4947),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFEEF5F3),
    surfaceContainer = Color(0xFFE8EFED),
    surfaceContainerHigh = Color(0xFFE3EAE7),
    surfaceContainerHighest = Color(0xFFDDE4E2),
    outline = Color(0xFF6F7977),
    outlineVariant = Color(0xFFBEC9C6)
)

internal fun expressiveFallbackDarkColorScheme(): ColorScheme = darkColorScheme(
    primary = Color(0xFF8AD6C8),
    onPrimary = Color(0xFF003731),
    primaryContainer = Color(0xFF005048),
    onPrimaryContainer = Color(0xFFA6F2E4),
    secondary = Color(0xFFB1CCC6),
    onSecondary = Color(0xFF1C3531),
    secondaryContainer = Color(0xFF334B47),
    onSecondaryContainer = Color(0xFFCCE8E2),
    tertiary = Color(0xFFFFB59D),
    onTertiary = Color(0xFF5D1905),
    tertiaryContainer = Color(0xFF8B331B),
    onTertiaryContainer = Color(0xFFFFDBD0),
    background = Color(0xFF0E1513),
    onBackground = Color(0xFFDDE4E2),
    surface = Color(0xFF0E1513),
    onSurface = Color(0xFFDDE4E2),
    surfaceVariant = Color(0xFF3F4947),
    onSurfaceVariant = Color(0xFFBEC9C6),
    surfaceContainerLowest = Color(0xFF090F0E),
    surfaceContainerLow = Color(0xFF161D1C),
    surfaceContainer = Color(0xFF1A2120),
    surfaceContainerHigh = Color(0xFF252B2A),
    surfaceContainerHighest = Color(0xFF303635),
    outline = Color(0xFF899390),
    outlineVariant = Color(0xFF3F4947)
)

internal fun AppThemeStyle.toColorScheme(): ColorScheme = when (this) {
    AppThemeStyle.DYNAMIC_EXPRESSIVE -> expressiveFallbackLightColorScheme()

    AppThemeStyle.EDITORIAL_BOOKSTORE -> lightColorScheme(
        primary = Color(0xFFC85A32),
        onPrimary = Color.White,
        primaryContainer = Color(0xFFF6DFD4),
        onPrimaryContainer = Color(0xFF4A1D0D),
        secondary = Color(0xFF6E5239),
        onSecondary = Color.White,
        secondaryContainer = Color(0xFFF1E8DA),
        onSecondaryContainer = Color(0xFF3A2A1C),
        tertiary = Color(0xFF2F6B5D),
        onTertiary = Color.White,
        tertiaryContainer = Color(0xFFD2EBE3),
        onTertiaryContainer = Color(0xFF0E332B),
        background = Color(0xFFFAF6F0),
        onBackground = Color(0xFF26201B),
        surface = Color(0xFFFAF6F0),
        onSurface = Color(0xFF26201B),
        surfaceVariant = Color(0xFFF0E8DC),
        onSurfaceVariant = Color(0xFF6B5D4E),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFFFFEFB),
        surfaceContainer = Color(0xFFFFFCF7),
        surfaceContainerHigh = Color(0xFFF4EDE2),
        surfaceContainerHighest = Color(0xFFEAE0D2),
        outline = Color(0xFFD6C8B6)
    )

    AppThemeStyle.KYOTO_PAPER -> lightColorScheme(
        primary = Color(0xFF1C1917),
        onPrimary = Color(0xFFFDFCFA),
        primaryContainer = Color(0xFFE7E5E4),
        onPrimaryContainer = Color(0xFF1C1917),
        secondary = Color(0xFF57534E),
        onSecondary = Color.White,
        secondaryContainer = Color(0xFFF5F5F4),
        onSecondaryContainer = Color(0xFF292524),
        background = Color(0xFFFDFCFA),
        onBackground = Color(0xFF1C1917),
        surface = Color(0xFFFDFCFA),
        onSurface = Color(0xFF1C1917),
        surfaceVariant = Color(0xFFF5F5F4),
        onSurfaceVariant = Color(0xFF78716C),
        surfaceContainerLow = Color(0xFFFFFFFF),
        surfaceContainer = Color(0xFFFAF9F7),
        surfaceContainerHigh = Color(0xFFF2F0EC),
        surfaceContainerHighest = Color(0xFFE7E5E4),
        outline = Color(0xFFD6D3D1)
    )

    AppThemeStyle.MODERN_INDIGO -> lightColorScheme(
        primary = Color(0xFF4F46E5),
        onPrimary = Color.White,
        primaryContainer = Color(0xFFE0E7FF),
        onPrimaryContainer = Color(0xFF1E1B4B),
        secondary = Color(0xFF7C3AED),
        onSecondary = Color.White,
        secondaryContainer = Color(0xFFEDE9FE),
        onSecondaryContainer = Color(0xFF3B0764),
        background = Color(0xFFF5F3FF),
        onBackground = Color(0xFF1E1B4B),
        surface = Color(0xFFF5F3FF),
        onSurface = Color(0xFF1E1B4B),
        surfaceVariant = Color(0xFFECE9FE),
        onSurfaceVariant = Color(0xFF5B5385),
        surfaceContainerLow = Color(0xFFFFFFFF),
        surfaceContainer = Color(0xFFFFFFFF),
        surfaceContainerHigh = Color(0xFFF0ECFF),
        surfaceContainerHighest = Color(0xFFE4DEFF),
        outline = Color(0xFFC4B5FD)
    )

    AppThemeStyle.MIDNIGHT_OLED -> darkColorScheme(
        primary = Color(0xFFF5B041),
        onPrimary = Color(0xFF1C1406),
        primaryContainer = Color(0xFF3A2C12),
        onPrimaryContainer = Color(0xFFFDE68A),
        secondary = Color(0xFF94A3B8),
        onSecondary = Color(0xFF0F172A),
        secondaryContainer = Color(0xFF212636),
        onSecondaryContainer = Color(0xFFE2E8F0),
        background = Color(0xFF090A0D),
        onBackground = Color(0xFFF1F5F9),
        surface = Color(0xFF090A0D),
        onSurface = Color(0xFFF1F5F9),
        surfaceVariant = Color(0xFF1E2433),
        onSurfaceVariant = Color(0xFF94A3B8),
        surfaceContainerLow = Color(0xFF12151D),
        surfaceContainer = Color(0xFF151821),
        surfaceContainerHigh = Color(0xFF1D2230),
        surfaceContainerHighest = Color(0xFF262C3D),
        outline = Color(0xFF333C52),
        error = Color(0xFFF87171),
        errorContainer = Color(0xFF451A1A),
        onErrorContainer = Color(0xFFFECACA)
    )

    AppThemeStyle.TACTILE_BENTO -> lightColorScheme(
        primary = Color(0xFF0EA5E9),
        onPrimary = Color.White,
        primaryContainer = Color(0xFFE0F2FE),
        onPrimaryContainer = Color(0xFF0C4A6E),
        secondary = Color(0xFF10B981),
        onSecondary = Color.White,
        secondaryContainer = Color(0xFFD1FAE5),
        onSecondaryContainer = Color(0xFF065F46),
        background = Color(0xFFF1F5F9),
        onBackground = Color(0xFF0F172A),
        surface = Color(0xFFF1F5F9),
        onSurface = Color(0xFF0F172A),
        surfaceVariant = Color(0xFFE2E8F0),
        onSurfaceVariant = Color(0xFF475569),
        surfaceContainerLow = Color(0xFFFFFFFF),
        surfaceContainer = Color(0xFFFFFFFF),
        surfaceContainerHigh = Color(0xFFEBF0F6),
        surfaceContainerHighest = Color(0xFFE2E8F0),
        outline = Color(0xFFCBD5E1)
    )

    AppThemeStyle.FOREST_LIBRARY -> lightColorScheme(
        primary = Color(0xFF1B3B2B),
        onPrimary = Color(0xFFF8F4EC),
        primaryContainer = Color(0xFFD8E4DC),
        onPrimaryContainer = Color(0xFF12261C),
        secondary = Color(0xFFC59B43),
        onSecondary = Color(0xFF1D180A),
        secondaryContainer = Color(0xFFEFE6D0),
        onSecondaryContainer = Color(0xFF3B2E10),
        background = Color(0xFFF8F4EC),
        onBackground = Color(0xFF24211B),
        surface = Color(0xFFF8F4EC),
        onSurface = Color(0xFF24211B),
        surfaceVariant = Color(0xFFEBE4D4),
        onSurfaceVariant = Color(0xFF635B4E),
        surfaceContainerLow = Color(0xFFFFFDF8),
        surfaceContainer = Color(0xFFFFFCF5),
        surfaceContainerHigh = Color(0xFFF1EBE0),
        surfaceContainerHighest = Color(0xFFE6DEC9),
        outline = Color(0xFFCEC4AE)
    )

    AppThemeStyle.PASTEL_CLAY -> lightColorScheme(
        primary = Color(0xFF8B5CF6),
        onPrimary = Color.White,
        primaryContainer = Color(0xFFEDE9FE),
        onPrimaryContainer = Color(0xFF4C1D95),
        secondary = Color(0xFFEC4899),
        onSecondary = Color.White,
        secondaryContainer = Color(0xFFFFE8DB),
        onSecondaryContainer = Color(0xFF9A3412),
        background = Color(0xFFFBF8FF),
        onBackground = Color(0xFF2D2146),
        surface = Color(0xFFFBF8FF),
        onSurface = Color(0xFF2D2146),
        surfaceVariant = Color(0xFFF3EEFF),
        onSurfaceVariant = Color(0xFF6D5E8C),
        surfaceContainerLow = Color(0xFFFFFFFF),
        surfaceContainer = Color(0xFFFFFFFF),
        surfaceContainerHigh = Color(0xFFF5F0FF),
        surfaceContainerHighest = Color(0xFFEDE4FF),
        outline = Color(0xFFD8CCFB)
    )

    AppThemeStyle.SWISS_GRID -> lightColorScheme(
        primary = Color(0xFFE63946),
        onPrimary = Color.White,
        primaryContainer = Color(0xFFFDE8EA),
        onPrimaryContainer = Color(0xFF7A121B),
        secondary = Color(0xFF111111),
        onSecondary = Color.White,
        secondaryContainer = Color(0xFFF4F4F5),
        onSecondaryContainer = Color(0xFF111111),
        background = Color(0xFFFFFFFF),
        onBackground = Color(0xFF111111),
        surface = Color(0xFFFFFFFF),
        onSurface = Color(0xFF111111),
        surfaceVariant = Color(0xFFF4F4F5),
        onSurfaceVariant = Color(0xFF52525B),
        surfaceContainerLow = Color(0xFFFFFFFF),
        surfaceContainer = Color(0xFFFAFAFA),
        surfaceContainerHigh = Color(0xFFF4F4F5),
        surfaceContainerHighest = Color(0xFFE4E4E7),
        outline = Color(0xFF111111)
    )
}

internal fun AppThemeStyle.toTypography(): Typography {
    val base = Typography
    return when (this) {
        AppThemeStyle.EDITORIAL_BOOKSTORE,
        AppThemeStyle.FOREST_LIBRARY -> base.copy(
            displayLarge = base.displayLarge.copy(fontFamily = FontFamily.Serif),
            headlineLarge = base.headlineLarge.copy(fontFamily = FontFamily.Serif),
            headlineMedium = base.headlineMedium.copy(fontFamily = FontFamily.Serif),
            titleLarge = base.titleLarge.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold),
            titleMedium = base.titleMedium.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold)
        )

        AppThemeStyle.SWISS_GRID -> base.copy(
            titleLarge = base.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
            titleMedium = base.titleMedium.copy(fontWeight = FontWeight.Bold)
        )

        else -> base
    }
}

internal fun AppThemeStyle.toShapes(): Shapes = when (this) {
    AppThemeStyle.DYNAMIC_EXPRESSIVE -> ExpressiveShapes

    AppThemeStyle.SWISS_GRID -> Shapes(
        small = RoundedCornerShape(4.dp),
        medium = RoundedCornerShape(8.dp),
        large = RoundedCornerShape(12.dp)
    )

    AppThemeStyle.KYOTO_PAPER -> Shapes(
        small = RoundedCornerShape(8.dp),
        medium = RoundedCornerShape(14.dp),
        large = RoundedCornerShape(18.dp)
    )

    else -> ExpressiveShapes
}
