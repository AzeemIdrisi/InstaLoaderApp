package com.alphacorp.instaloader.feature.home

import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.view.textclassifier.TextClassifier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

/**
 * The clipboard, read only when the user taps Paste. [hasLink] comes from the clip's description,
 * which Android lets apps look at without telling the user that their clipboard was read.
 */
class CopiedLink(private val context: Context, usedBefore: Long = 0L) {
    var hasLink by mutableStateOf(false)
        private set

    /** The clip that was pasted last, so it is not offered again right after its download. */
    var usedAt = usedBefore
        private set

    private val manager get() = context.getSystemService(ClipboardManager::class.java)

    fun refresh() {
        hasLink = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && describesNewLink()
    }

    fun read(): String? {
        val clip = manager?.primaryClip ?: return null
        if (clip.itemCount == 0) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) usedAt = clip.description.timestamp
        hasLink = false
        return clip.getItemAt(0).coerceToText(context)?.toString()
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.S)
    private fun describesNewLink(): Boolean {
        val description = manager?.primaryClipDescription ?: return false
        if (description.timestamp == usedAt) return false
        // Asking for a score before classification is complete throws.
        if (description.classificationStatus != android.content.ClipDescription.CLASSIFICATION_COMPLETE) return false
        return description.getConfidenceScore(TextClassifier.TYPE_URL) > MIN_CONFIDENCE
    }

    private companion object {
        const val MIN_CONFIDENCE = 0.5f
    }
}

@Composable
fun rememberCopiedLink(): CopiedLink {
    val context = LocalContext.current
    // Survives tab changes and rotation, or the same link would be offered again.
    return rememberSaveable(saver = Saver({ it.usedAt }, { CopiedLink(context, it) })) { CopiedLink(context) }
}
