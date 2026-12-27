package com.bookledger.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/**
 * Material 3 Expressive shape tokens aligned with DESIGN.md:
 * generous outer curvature contrasted with crisp inner segmented corners.
 */
val ExpressiveShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

object SegmentedItemShapes {
    val Single = RoundedCornerShape(20.dp)
    val Top = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 5.dp, bottomEnd = 5.dp)
    val Middle = RoundedCornerShape(5.dp)
    val Bottom = RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp, bottomStart = 20.dp, bottomEnd = 20.dp)

    fun forIndex(index: Int, count: Int): RoundedCornerShape = when {
        count <= 1 -> Single
        index == 0 -> Top
        index == count - 1 -> Bottom
        else -> Middle
    }
}
