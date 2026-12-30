package com.bookledger.ui.components

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.StarHalf
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.bookledger.domain.model.BookRatingHelper
import com.bookledger.ui.theme.withTabularNumbers

private val StarFilledColor = Color(0xFFF5A623)

/**
 * Interactive 0.0 ~ 5.0 star rating bar supporting 0.5-star increments via horizontal drag or tap.
 * Dragging all the way to the left edge cleanly sets the rating to 0.0.
 */
@Composable
fun HalfStarRatingBar(
    rating: Float,
    onRatingChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onRatingChangeFinished: ((Float) -> Unit)? = null,
    starSize: Dp = 36.dp,
    starSpacing: Dp = 4.dp,
    showValueLabel: Boolean = true,
    interactive: Boolean = true
) {
    val normalized = BookRatingHelper.normalize(rating)
    val haptic = LocalHapticFeedback.current
    var barWidthPx by remember { mutableFloatStateOf(0f) }
    var lastEmitted by remember(normalized) { mutableFloatStateOf(normalized) }
    val latestOnChange by rememberUpdatedState(onRatingChange)
    val latestOnFinished by rememberUpdatedState(onRatingChangeFinished)

    fun updateFromX(xPx: Float): Float {
        if (barWidthPx <= 0f) return lastEmitted
        val next = BookRatingHelper.ratingFromFraction(xPx / barWidthPx)
        if (next != lastEmitted) {
            lastEmitted = next
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            latestOnChange(next)
        }
        return next
    }

    val emptyColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        val gestureModifier = if (interactive) {
            Modifier
                .defaultMinSize(minHeight = 48.dp)
                .onSizeChanged { barWidthPx = it.width.toFloat() }
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        val next = updateFromX(offset.x)
                        latestOnFinished?.invoke(next)
                    }
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            updateFromX(offset.x)
                        },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            updateFromX(change.position.x)
                        },
                        onDragEnd = {
                            latestOnFinished?.invoke(lastEmitted)
                        },
                        onDragCancel = {
                            latestOnFinished?.invoke(lastEmitted)
                        }
                    )
                }
        } else {
            Modifier
        }

        Row(
            modifier = gestureModifier
                .padding(vertical = 4.dp)
                .semantics {
                    contentDescription = "별점 ${BookRatingHelper.format(normalized)}점 (5점 만점)"
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(starSpacing)
        ) {
            for (index in 0 until 5) {
                val thresholdFull = (index + 1).toFloat()
                val thresholdHalf = index + 0.5f
                val (icon, tint) = when {
                    normalized >= thresholdFull -> Icons.Rounded.Star to StarFilledColor
                    normalized >= thresholdHalf -> Icons.AutoMirrored.Rounded.StarHalf to StarFilledColor
                    else -> Icons.Rounded.StarBorder to emptyColor
                }
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(starSize)
                )
            }
        }

        if (showValueLabel) {
            Text(
                text = if (normalized > 0f) "${BookRatingHelper.format(normalized)} / 5.0" else "0.0",
                style = MaterialTheme.typography.titleMedium.withTabularNumbers(),
                fontWeight = FontWeight.Bold,
                color = if (normalized > 0f) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
        }
    }
}

/**
 * Compact inline star rating indicator for library cards (hidden when rating == 0).
 */
@Composable
fun CompactStarRatingBadge(
    rating: Float,
    modifier: Modifier = Modifier
) {
    val normalized = BookRatingHelper.normalize(rating)
    if (normalized <= 0f) return
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Rounded.Star,
            contentDescription = null,
            tint = StarFilledColor,
            modifier = Modifier.size(14.dp)
        )
        Spacer(Modifier.width(2.dp))
        Text(
            text = BookRatingHelper.format(normalized),
            style = MaterialTheme.typography.labelSmall.withTabularNumbers(),
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}
