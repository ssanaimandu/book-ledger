package com.bookledger.ui.components

import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Tactile book cover with subtle spine crease highlight and soft shadow
 * so covers feel like physical books rather than flat rectangles.
 */
@Composable
fun TactileBookCover(
    coverUrl: String?,
    coverLocalPath: String?,
    contentDescription: String,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 10.dp,
    shadowElevation: Dp = 6.dp
) {
    val shape = RoundedCornerShape(
        topStart = (cornerRadius / 2).coerceAtLeast(3.dp),
        bottomStart = (cornerRadius / 2).coerceAtLeast(3.dp),
        topEnd = cornerRadius,
        bottomEnd = cornerRadius
    )
    Box(
        modifier = modifier
            .shadow(
                elevation = shadowElevation,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = 0.22f),
                spotColor = Color.Black.copy(alpha = 0.28f)
            )
            .clip(shape)
    ) {
        BookCoverImage(
            coverUrl = coverUrl,
            coverLocalPath = coverLocalPath,
            contentDescription = contentDescription,
            modifier = Modifier.fillMaxSize()
        )
        // Subtle spine groove & specular sheen on the left edge
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        0.0f to Color.Black.copy(alpha = 0.20f),
                        0.05f to Color.White.copy(alpha = 0.22f),
                        0.10f to Color.Black.copy(alpha = 0.08f),
                        0.15f to Color.Transparent,
                        0.96f to Color.Transparent,
                        1.0f to Color.Black.copy(alpha = 0.12f)
                    )
                )
        )
    }
}

/**
 * Soft cover-tinted atmospheric backdrop for Hero cards and detail headers.
 */
@Composable
fun BlurredCoverBackdrop(
    coverUrl: String?,
    coverLocalPath: String?,
    modifier: Modifier = Modifier,
    scrimColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh
) {
    val hasCover = !coverLocalPath.isNullOrBlank() || !coverUrl.isNullOrBlank()
    Box(modifier = modifier.background(scrimColor)) {
        if (hasCover) {
            val imageModifier = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Modifier
                    .fillMaxSize()
                    .blur(26.dp)
                    .alpha(0.38f)
            } else {
                Modifier
                    .fillMaxSize()
                    .alpha(0.20f)
            }
            BookCoverImage(
                coverUrl = coverUrl,
                coverLocalPath = coverLocalPath,
                contentDescription = "",
                modifier = imageModifier
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.0f to scrimColor.copy(alpha = 0.45f),
                        0.55f to scrimColor.copy(alpha = 0.78f),
                        1.0f to scrimColor.copy(alpha = 0.96f)
                    )
                )
        )
    }
}

/**
 * Physical wooden/tonal shelf plank rendered beneath each row of the grid bookshelf.
 */
@Composable
fun BookshelfPlank(
    modifier: Modifier = Modifier
) {
    val topHighlight = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.65f)
    val plankBody = MaterialTheme.colorScheme.surfaceContainerHighest
    val undersideShadow = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(14.dp)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            // Shelf shadow underneath
            drawRoundRect(
                brush = Brush.verticalGradient(
                    colors = listOf(undersideShadow, Color.Transparent),
                    startY = h * 0.55f,
                    endY = h
                ),
                topLeft = Offset(10.dp.toPx(), h * 0.55f),
                size = Size(w - 20.dp.toPx(), h * 0.45f),
                cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
            )
            // Main shelf plank
            drawRoundRect(
                color = plankBody,
                topLeft = Offset(0f, 0f),
                size = Size(w, h * 0.62f),
                cornerRadius = CornerRadius(5.dp.toPx(), 5.dp.toPx())
            )
            // Top rim highlight
            drawRoundRect(
                color = topHighlight,
                topLeft = Offset(2.dp.toPx(), 0.5.dp.toPx()),
                size = Size(w - 4.dp.toPx(), 2.dp.toPx()),
                cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
            )
        }
    }
}

/**
 * Theme-adaptive vector illustration of colorful leaning books on a shelf for empty states.
 */
@Composable
fun EmptyBookshelfIllustration(
    modifier: Modifier = Modifier
) {
    val primary = MaterialTheme.colorScheme.primary
    val primaryContainer = MaterialTheme.colorScheme.primaryContainer
    val secondary = MaterialTheme.colorScheme.secondary
    val secondaryContainer = MaterialTheme.colorScheme.secondaryContainer
    val tertiary = MaterialTheme.colorScheme.tertiary
    val tertiaryContainer = MaterialTheme.colorScheme.tertiaryContainer
    val shelfColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val accentDot = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.25f)

    Canvas(modifier = modifier.size(width = 160.dp, height = 112.dp)) {
        val w = size.width
        val h = size.height
        val shelfY = h * 0.80f

        // Soft organic backdrop blob
        drawOval(
            color = primaryContainer.copy(alpha = 0.55f),
            topLeft = Offset(w * 0.14f, h * 0.08f),
            size = Size(w * 0.72f, h * 0.74f)
        )

        // Book 1 (tall, primary)
        drawRoundRect(
            color = primary,
            topLeft = Offset(w * 0.22f, h * 0.22f),
            size = Size(w * 0.14f, shelfY - h * 0.22f),
            cornerRadius = CornerRadius(5.dp.toPx(), 5.dp.toPx())
        )
        drawRoundRect(
            color = primaryContainer.copy(alpha = 0.7f),
            topLeft = Offset(w * 0.25f, h * 0.32f),
            size = Size(w * 0.08f, h * 0.06f),
            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
        )

        // Book 2 (medium, tertiaryContainer + bookmark ribbon)
        drawRoundRect(
            color = tertiaryContainer,
            topLeft = Offset(w * 0.38f, h * 0.30f),
            size = Size(w * 0.15f, shelfY - h * 0.30f),
            cornerRadius = CornerRadius(5.dp.toPx(), 5.dp.toPx())
        )
        // Bookmark ribbon peeking out
        val ribbon = Path().apply {
            moveTo(w * 0.43f, h * 0.18f)
            lineTo(w * 0.48f, h * 0.18f)
            lineTo(w * 0.48f, h * 0.34f)
            lineTo(w * 0.455f, h * 0.30f)
            lineTo(w * 0.43f, h * 0.34f)
            close()
        }
        drawPath(ribbon, color = tertiary)

        // Book 3 (leaning right, secondary)
        rotate(degrees = -14f, pivot = Offset(w * 0.62f, shelfY)) {
            drawRoundRect(
                color = secondary,
                topLeft = Offset(w * 0.57f, h * 0.28f),
                size = Size(w * 0.13f, shelfY - h * 0.28f),
                cornerRadius = CornerRadius(5.dp.toPx(), 5.dp.toPx())
            )
            drawRoundRect(
                color = secondaryContainer.copy(alpha = 0.8f),
                topLeft = Offset(w * 0.60f, h * 0.42f),
                size = Size(w * 0.07f, h * 0.16f),
                cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
            )
        }

        // Sparkle accents
        drawCircle(color = tertiary, radius = 3.5.dp.toPx(), center = Offset(w * 0.78f, h * 0.24f))
        drawCircle(color = accentDot, radius = 2.5.dp.toPx(), center = Offset(w * 0.16f, h * 0.30f))

        // Shelf plank
        drawRoundRect(
            color = shelfColor,
            topLeft = Offset(w * 0.08f, shelfY),
            size = Size(w * 0.84f, h * 0.10f),
            cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
        )
    }
}

/**
 * Compact reading streak / progress emblem for the Stats screen hero header.
 */
@Composable
fun ReadingStreakEmblem(
    isActive: Boolean,
    modifier: Modifier = Modifier
) {
    val bgColor = if (isActive) {
        MaterialTheme.colorScheme.tertiaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerHighest
    }
    val fgColor = if (isActive) {
        MaterialTheme.colorScheme.tertiary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val accentColor = MaterialTheme.colorScheme.primary

    Canvas(modifier = modifier.size(56.dp)) {
        val w = size.width
        val h = size.height
        // Soft rounded diamond/badge backdrop
        drawRoundRect(
            color = bgColor,
            topLeft = Offset(w * 0.06f, h * 0.06f),
            size = Size(w * 0.88f, h * 0.88f),
            cornerRadius = CornerRadius(18.dp.toPx(), 18.dp.toPx())
        )
        // Open book silhouette
        val leftPage = Path().apply {
            moveTo(w * 0.50f, h * 0.34f)
            lineTo(w * 0.24f, h * 0.28f)
            lineTo(w * 0.24f, h * 0.68f)
            lineTo(w * 0.50f, h * 0.74f)
            close()
        }
        val rightPage = Path().apply {
            moveTo(w * 0.50f, h * 0.34f)
            lineTo(w * 0.76f, h * 0.28f)
            lineTo(w * 0.76f, h * 0.68f)
            lineTo(w * 0.50f, h * 0.74f)
            close()
        }
        drawPath(leftPage, color = fgColor.copy(alpha = 0.85f))
        drawPath(rightPage, color = fgColor)
        if (isActive) {
            drawCircle(color = accentColor, radius = 4.dp.toPx(), center = Offset(w * 0.76f, h * 0.24f))
        }
    }
}
