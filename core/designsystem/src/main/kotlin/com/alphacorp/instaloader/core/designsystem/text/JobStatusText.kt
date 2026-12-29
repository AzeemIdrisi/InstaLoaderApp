package com.alphacorp.instaloader.core.designsystem.text

import android.content.Context
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.core.text.BidiFormatter
import androidx.core.text.TextDirectionHeuristicsCompat
import com.alphacorp.instaloader.core.designsystem.R
import com.alphacorp.instaloader.core.model.Counts
import com.alphacorp.instaloader.core.model.DownloadJob
import com.alphacorp.instaloader.core.model.DownloadTarget
import com.alphacorp.instaloader.core.model.ErrorCode
import com.alphacorp.instaloader.core.model.JobStatus

/** What the user can do about an error. */
enum class Recovery { LOG_IN, CHANGE_ENGINE, RETRY, ALLOW_ACCESS, OPEN_SETTINGS, NONE }

/**
 * The single source of the words that describe a download. Rows, the running card and
 * notifications all call this, so their copy never drifts apart.
 */
object JobStatusText {

    /** One status sentence, for example "12 of 50 files" or "The connection was lost." */
    fun line(context: Context, job: DownloadJob): String = when (job.status) {
        // The service puts a job back in the queue when the network goes away.
        JobStatus.QUEUED -> context.getString(
            if (job.errorCode == ErrorCode.NETWORK) R.string.ds_status_waiting_connection
            else R.string.ds_status_up_next,
        )
        JobStatus.RUNNING -> running(context, job.counts)
        JobStatus.SAVING -> context.getString(R.string.ds_status_saving)
        JobStatus.STOPPING -> context.getString(R.string.ds_status_stopping)
        JobStatus.FINISHED -> finished(context, job.counts)
        JobStatus.FINISHED_WITH_PROBLEMS -> finishedWithProblems(context, job.counts)
        JobStatus.INTERRUPTED -> interrupted(context, job.counts)
        JobStatus.CANCELLED ->
            if (job.counts.saved > 0) {
                context.plural(R.plurals.ds_status_cancelled_kept, job.counts.saved)
            } else {
                context.getString(R.string.ds_status_cancelled)
            }
        JobStatus.FAILED -> failed(context, job)
    }

    /** Status of a waiting job when its place in the queue is known; 0 [ahead] means it is next. */
    fun waitingLine(context: Context, ahead: Int): String =
        if (ahead <= 0) context.getString(R.string.ds_status_up_next)
        else context.plural(R.plurals.ds_status_waiting_ahead, ahead)

    /** What the job downloads, for example "Reel by @nasa". */
    fun name(context: Context, job: DownloadJob): String =
        name(context, job.target, job.owner, job.title)

    /** Same as above for a target without a job; [owner] and [title] fill in what the link lacks. */
    fun name(
        context: Context,
        target: DownloadTarget,
        owner: String? = null,
        title: String? = null,
    ): String {
        val foundOwner = owner?.trim()?.removePrefix("@")?.takeIf { it.isNotEmpty() }
        return when (target) {
            is DownloadTarget.Profile -> handle(context, target.username)
            is DownloadTarget.Post -> byOwner(
                context, target.owner ?: foundOwner, R.string.ds_name_post_by, R.string.ds_name_post,
            )
            is DownloadTarget.Reel -> byOwner(
                context, target.owner ?: foundOwner, R.string.ds_name_reel_by, R.string.ds_name_reel,
            )
            is DownloadTarget.Story ->
                context.getString(R.string.ds_name_story_by, handle(context, target.username))
            is DownloadTarget.Highlight -> when {
                foundOwner != null ->
                    context.getString(R.string.ds_name_highlight_by, handle(context, foundOwner))
                !title.isNullOrBlank() ->
                    context.getString(R.string.ds_name_highlight_titled, title.trim())
                else -> context.getString(R.string.ds_name_highlight)
            }
            is DownloadTarget.Hashtag -> context.getString(R.string.ds_name_hashtag, target.tag)
            is DownloadTarget.Link -> byOwner(
                context, foundOwner, R.string.ds_name_link_by, R.string.ds_name_link,
            )
        }
    }

    /** One sentence for an error. [line] adds the engine or folder name where it knows them. */
    fun error(context: Context, code: ErrorCode): String = context.getString(
        when (code) {
            ErrorCode.LOGIN_REQUIRED -> R.string.ds_error_login_required
            ErrorCode.LOGIN_EXPIRED -> R.string.ds_error_login_expired
            ErrorCode.CHECKPOINT -> R.string.ds_error_checkpoint
            ErrorCode.PRIVATE -> R.string.ds_error_private
            ErrorCode.RATE_LIMITED -> R.string.ds_error_rate_limited
            ErrorCode.NETWORK -> R.string.ds_error_network
            ErrorCode.NOT_FOUND -> R.string.ds_error_not_found
            ErrorCode.UNSUPPORTED -> R.string.ds_error_unsupported
            ErrorCode.INVALID_FILTER -> R.string.ds_error_invalid_filter
            ErrorCode.CANCELLED -> R.string.ds_status_cancelled
            ErrorCode.ENGINE_START_FAILED -> R.string.ds_error_engine_start_failed
            ErrorCode.STORAGE_FULL -> R.string.ds_error_storage_full
            ErrorCode.FOLDER_UNAVAILABLE -> R.string.ds_error_folder_unavailable
            ErrorCode.INTERRUPTED -> R.string.ds_status_interrupted
            ErrorCode.UNKNOWN -> R.string.ds_error_unknown
        },
    )

    /**
     * The action an error offers. For [ErrorCode.PRIVATE] this is [Recovery.LOG_IN], which only
     * helps a logged-out user; hide it when someone is already logged in.
     */
    fun recovery(code: ErrorCode): Recovery = when (code) {
        ErrorCode.LOGIN_REQUIRED,
        ErrorCode.LOGIN_EXPIRED,
        ErrorCode.CHECKPOINT,
        ErrorCode.PRIVATE -> Recovery.LOG_IN
        ErrorCode.UNSUPPORTED -> Recovery.CHANGE_ENGINE
        ErrorCode.RATE_LIMITED,
        ErrorCode.NETWORK,
        ErrorCode.ENGINE_START_FAILED,
        ErrorCode.STORAGE_FULL,
        ErrorCode.INTERRUPTED,
        ErrorCode.UNKNOWN -> Recovery.RETRY
        ErrorCode.FOLDER_UNAVAILABLE -> Recovery.ALLOW_ACCESS
        ErrorCode.INVALID_FILTER -> Recovery.OPEN_SETTINGS
        ErrorCode.NOT_FOUND,
        ErrorCode.CANCELLED -> Recovery.NONE
    }

    /** Button label for [recovery], or null when the error offers nothing. */
    fun recoveryLabel(context: Context, code: ErrorCode): String? {
        val label = when (recovery(code)) {
            Recovery.LOG_IN -> when (code) {
                ErrorCode.LOGIN_EXPIRED -> R.string.ds_action_log_in_again
                ErrorCode.CHECKPOINT -> R.string.ds_action_open_login
                else -> R.string.ds_action_log_in
            }
            Recovery.CHANGE_ENGINE -> R.string.ds_action_change_engine
            Recovery.RETRY ->
                if (code == ErrorCode.INTERRUPTED) R.string.ds_action_resume else R.string.ds_action_retry
            Recovery.ALLOW_ACCESS -> R.string.ds_action_allow_access
            Recovery.OPEN_SETTINGS -> R.string.ds_action_open_settings
            Recovery.NONE -> return null
        }
        return context.getString(label)
    }

    private fun running(context: Context, counts: Counts): String {
        val total = counts.knownTotal()
        return when {
            total != null -> context.resources.getQuantityString(
                R.plurals.ds_status_progress_of, total, counts.done, total,
            )
            counts.done > 0 -> context.plural(R.plurals.ds_status_progress, counts.done)
            else -> context.getString(R.string.ds_status_starting)
        }
    }

    private fun finished(context: Context, counts: Counts): String = when {
        counts.saved > 0 -> context.plural(R.plurals.ds_status_saved, counts.saved)
        counts.skipped > 0 -> context.plural(R.plurals.ds_status_all_skipped, counts.skipped)
        else -> context.getString(R.string.ds_status_nothing_new)
    }

    private fun finishedWithProblems(context: Context, counts: Counts): String {
        if (counts.failed == 0) {
            return context.plural(R.plurals.ds_status_saved_with_problems, counts.saved)
        }
        // Skipped files are on the device already, so to the user they count as saved.
        val present = counts.saved + counts.skipped
        val total = counts.knownTotal() ?: counts.done
        return context.getString(R.string.ds_status_partly_saved, present, total, counts.failed)
    }

    private fun interrupted(context: Context, counts: Counts): String {
        val total = counts.knownTotal()
        return when {
            counts.done == 0 -> context.getString(R.string.ds_status_interrupted)
            total != null -> context.getString(R.string.ds_status_interrupted_at, counts.done, total)
            else -> context.plural(R.plurals.ds_status_interrupted_after, counts.done)
        }
    }

    private fun failed(context: Context, job: DownloadJob): String {
        val code = job.errorCode ?: ErrorCode.UNKNOWN
        val folder = job.displayFolder
        return when {
            code == ErrorCode.UNSUPPORTED ->
                context.getString(R.string.ds_error_unsupported_by, job.engine.displayName)
            code == ErrorCode.FOLDER_UNAVAILABLE && !folder.isNullOrBlank() ->
                context.getString(R.string.ds_error_folder_unavailable_at, ltr(folder))
            else -> error(context, code)
        }
    }

    /** Engines can find more items than first announced; never show "12 of 10". */
    private fun Counts.knownTotal(): Int? = total?.takeIf { it > 0 }?.coerceAtLeast(done)

    private fun byOwner(
        context: Context,
        owner: String?,
        @StringRes withOwner: Int,
        @StringRes withoutOwner: Int,
    ): String =
        if (owner.isNullOrBlank()) context.getString(withoutOwner)
        else context.getString(withOwner, handle(context, owner))

    private fun handle(context: Context, username: String): String =
        ltr(context.getString(R.string.ds_name_user, username))

    /** Usernames and paths read left to right even inside right-to-left text. */
    private fun ltr(text: String): String =
        BidiFormatter.getInstance().unicodeWrap(text, TextDirectionHeuristicsCompat.LTR)

    private fun Context.plural(@PluralsRes id: Int, count: Int): String =
        resources.getQuantityString(id, count, count)
}

/** [JobStatusText.line] for use in composition. */
@Composable
fun jobStatusLine(job: DownloadJob): String = JobStatusText.line(localizedContext(), job)

/** [JobStatusText.name] for use in composition. */
@Composable
fun jobName(job: DownloadJob): String = JobStatusText.name(localizedContext(), job)

/** [JobStatusText.name] for a target that has no job yet. */
@Composable
fun targetName(target: DownloadTarget, owner: String? = null, title: String? = null): String =
    JobStatusText.name(localizedContext(), target, owner, title)

/** [JobStatusText.error] for use in composition. */
@Composable
fun errorSentence(code: ErrorCode): String = JobStatusText.error(localizedContext(), code)

/** [JobStatusText.recoveryLabel] for use in composition. */
@Composable
fun recoveryLabel(code: ErrorCode): String? = JobStatusText.recoveryLabel(localizedContext(), code)

@Composable
private fun localizedContext(): Context {
    // Read so that callers recompose when the language changes without an activity restart.
    LocalConfiguration.current
    return LocalContext.current
}
