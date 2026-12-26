package com.bookledger.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.bookledger.domain.model.SessionStatus
import java.io.File

@Composable
fun BookCoverImage(
    coverUrl: String?,
    coverLocalPath: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    previewBytes: ByteArray? = null
) {
    val context = LocalContext.current
    val localFile = coverLocalPath?.takeIf { it.isNotBlank() }?.let {
        File(context.filesDir, it).takeIf { file -> file.exists() && file.isFile }
    }
    val model: Any? = previewBytes ?: localFile ?: coverUrl?.takeIf { it.isNotBlank() }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Outlined.MenuBook,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
            modifier = Modifier.size(28.dp)
        )
        if (model != null) {
            AsyncImage(
                model = model,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
fun StatusBadge(status: SessionStatus, modifier: Modifier = Modifier) {
    val (label, container, content) = when (status) {
        SessionStatus.WISH -> Triple(
            "읽고 싶음",
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer
        )
        SessionStatus.READING -> Triple(
            "읽는 중",
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer
        )
        SessionStatus.DONE -> Triple(
            "완독",
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.onTertiaryContainer
        )
        SessionStatus.DROPPED -> Triple(
            "중단",
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer
        )
    }
    Surface(
        color = container,
        contentColor = content,
        shape = RoundedCornerShape(6.dp),
        modifier = modifier
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

fun SessionStatus.displayLabel(): String = when (this) {
    SessionStatus.WISH -> "읽고 싶음"
    SessionStatus.READING -> "읽는 중"
    SessionStatus.DONE -> "완독"
    SessionStatus.DROPPED -> "중단"
}
