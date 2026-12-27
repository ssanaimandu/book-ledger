package com.bookledger.ui.theme

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Material 3 Expressive spring physics tokens aligned with DESIGN.md.
 * - Spatial specs (bouncy): size, position, shape morphing ONLY.
 * - Effects specs (critically damped, no bounce): color, alpha transitions ONLY.
 */
@Immutable
data class ExpressiveMotion(
    val fastSpatialDamping: Float = 0.72f,
    val fastSpatialStiffness: Float = 900f,
    val defaultSpatialDamping: Float = 0.78f,
    val defaultSpatialStiffness: Float = 450f,
    val slowSpatialDamping: Float = 0.82f,
    val slowSpatialStiffness: Float = 220f,
    val fastEffectsStiffness: Float = 1600f,
    val defaultEffectsStiffness: Float = 750f
) {
    fun <T> fastSpatialSpec(): SpringSpec<T> =
        spring(dampingRatio = fastSpatialDamping, stiffness = fastSpatialStiffness)

    fun <T> defaultSpatialSpec(): SpringSpec<T> =
        spring(dampingRatio = defaultSpatialDamping, stiffness = defaultSpatialStiffness)

    fun <T> slowSpatialSpec(): SpringSpec<T> =
        spring(dampingRatio = slowSpatialDamping, stiffness = slowSpatialStiffness)

    fun <T> fastEffectsSpec(): SpringSpec<T> =
        spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = fastEffectsStiffness)

    fun <T> defaultEffectsSpec(): SpringSpec<T> =
        spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = defaultEffectsStiffness)
}

val LocalExpressiveMotion = staticCompositionLocalOf { ExpressiveMotion() }
