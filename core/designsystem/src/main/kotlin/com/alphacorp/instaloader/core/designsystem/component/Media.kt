package com.alphacorp.instaloader.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import coil3.compose.AsyncImage
import com.alphacorp.instaloader.core.designsystem.icon.AppIcon
import com.alphacorp.instaloader.core.designsystem.icon.imageVector
import com.alphacorp.instaloader.core.designsystem.theme.Sizes
import com.alphacorp.instaloader.core.model.DownloadJob
import com.alphacorp.instaloader.core.model.ErrorCode
import com.alphacorp.instaloader.core.model.JobStatus
import com.alphacorp.instaloader.core.model.TargetType

/** Accounts are circles, everything else a rounded square. */
enum class ThumbShape { CIRCLE, ROUNDED }

/**
 * An image with a quiet placeholder that stays visible while loading and when there is nothing to
 * load. [model] is anything Coil accepts: a file, path, URI or URL. Decorative for screen readers.
 */
@Composable
fun MediaThumb(
    model: Any?,
    modifier: Modifier = Modifier,
    shape: ThumbShape = ThumbShape.ROUNDED,
    placeholder: AppIcon = AppIcon.Image,
    size: Dp = Sizes.thumb,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(if (shape == ThumbShape.CIRCLE) CircleShape else MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = placeholder.imageVector,
            contentDescription = null,
            modifier = Modifier.size(Sizes.icon),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (model != null) {
            AsyncImage(
                model = model,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
    }
}

/** How strongly a status speaks. Colour only supports the words next to it. */
enum class StatusTone { NEUTRAL, ACTIVE, ERROR }

@Immutable
data class StatusVisual(val icon: AppIcon?, val tone: StatusTone)

@Composable
internal fun StatusTone.color(): Color = when (this) {
    StatusTone.NEUTRAL -> MaterialTheme.colorScheme.onSurfaceVariant
    StatusTone.ACTIVE -> MaterialTheme.colorScheme.primary
    StatusTone.ERROR -> MaterialTheme.colorScheme.error
}

/** Small icon that accompanies a status text. Pass a description only when it stands alone. */
@Composable
fun StatusIcon(
    icon: AppIcon,
    tone: StatusTone,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
) {
    Icon(
        imageVector = icon.imageVector,
        contentDescription = contentDescription,
        modifier = modifier.size(Sizes.iconInButton),
        tint = tone.color(),
    )
}

/** Icon and tone for the status of a job. A running job has no icon: its progress bar says it. */
fun DownloadJob.statusVisual(): StatusVisual = when (status) {
    JobStatus.QUEUED -> StatusVisual(
        if (errorCode == ErrorCode.NETWORK) AppIcon.WifiOff else AppIcon.Schedule,
        StatusTone.NEUTRAL,
    )
    JobStatus.RUNNING, JobStatus.SAVING, JobStatus.STOPPING -> StatusVisual(null, StatusTone.NEUTRAL)
    JobStatus.FINISHED -> StatusVisual(AppIcon.CheckCircle, StatusTone.NEUTRAL)
    JobStatus.FINISHED_WITH_PROBLEMS -> StatusVisual(AppIcon.Warning, StatusTone.NEUTRAL)
    // Not the pause icon: it would promise a pause control the app does not have.
    JobStatus.INTERRUPTED -> StatusVisual(AppIcon.Warning, StatusTone.NEUTRAL)
    JobStatus.CANCELLED -> StatusVisual(AppIcon.Close, StatusTone.NEUTRAL)
    JobStatus.FAILED -> StatusVisual(AppIcon.Error, StatusTone.ERROR)
}

/** Icon that stands for a kind of content when there is no picture. */
fun TargetType.icon(): AppIcon = when (this) {
    TargetType.PROFILE -> AppIcon.Person
    TargetType.POST -> AppIcon.Image
    TargetType.REEL -> AppIcon.Movie
    TargetType.STORY -> AppIcon.Story
    TargetType.HIGHLIGHT -> AppIcon.Highlight
    TargetType.HASHTAG -> AppIcon.Tag
    TargetType.LINK -> AppIcon.Link
}

fun TargetType.thumbShape(): ThumbShape =
    if (this == TargetType.PROFILE) ThumbShape.CIRCLE else ThumbShape.ROUNDED
