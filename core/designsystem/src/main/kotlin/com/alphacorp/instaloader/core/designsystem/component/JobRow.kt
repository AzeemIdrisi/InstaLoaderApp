package com.alphacorp.instaloader.core.designsystem.component

import android.text.format.DateUtils
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.alphacorp.instaloader.core.designsystem.R
import com.alphacorp.instaloader.core.designsystem.text.JobStatusText
import com.alphacorp.instaloader.core.designsystem.text.Recovery
import com.alphacorp.instaloader.core.designsystem.text.jobName
import com.alphacorp.instaloader.core.designsystem.text.jobStatusLine
import com.alphacorp.instaloader.core.model.DownloadJob
import com.alphacorp.instaloader.core.model.EngineId
import com.alphacorp.instaloader.core.model.ErrorCode
import com.alphacorp.instaloader.core.model.JobStatus
import java.io.File

/** What a row needs to know to offer the right next step for a stopped job. */
@Immutable
data class JobRowContext(val loggedIn: Boolean, val engine: EngineId)

/** What the inline button of a row does. */
enum class JobStep { RESUME, RETRY, RETRY_FAILED, LOG_IN, CHANGE_ENGINE, OPEN_STORAGE, OPEN_ADVANCED }

/**
 * The one step a stopped job offers, or null. Once the cause is fixed (logged in, engine
 * changed) the step becomes a plain retry.
 */
fun DownloadJob.nextStep(context: JobRowContext): JobStep? = when (status) {
    JobStatus.INTERRUPTED, JobStatus.CANCELLED -> JobStep.RESUME
    JobStatus.FINISHED_WITH_PROBLEMS -> JobStep.RETRY_FAILED
    JobStatus.FAILED -> when (JobStatusText.recovery(errorCode ?: ErrorCode.UNKNOWN)) {
        Recovery.LOG_IN -> if (context.loggedIn) JobStep.RETRY else JobStep.LOG_IN
        Recovery.CHANGE_ENGINE -> if (context.engine == engine) JobStep.CHANGE_ENGINE else JobStep.RETRY
        Recovery.RETRY -> JobStep.RETRY
        Recovery.ALLOW_ACCESS -> JobStep.OPEN_STORAGE
        Recovery.OPEN_SETTINGS -> JobStep.OPEN_ADVANCED
        Recovery.NONE -> null
    }
    else -> null
}

@Composable
fun jobStepLabel(step: JobStep): String = stringResource(
    when (step) {
        JobStep.RESUME -> R.string.ds_action_resume
        JobStep.RETRY -> R.string.ds_action_retry
        JobStep.RETRY_FAILED -> R.string.ds_action_retry_failed
        JobStep.LOG_IN -> R.string.ds_action_log_in
        JobStep.CHANGE_ENGINE -> R.string.ds_action_change_engine
        JobStep.OPEN_STORAGE, JobStep.OPEN_ADVANCED -> R.string.ds_action_open_settings
    },
)

/** A job in Recent, Queue or History. */
@Composable
fun JobRow(
    job: DownloadJob,
    context: JobRowContext,
    onClick: () -> Unit,
    onStep: (JobStep) -> Unit,
    modifier: Modifier = Modifier,
    onCancel: (() -> Unit)? = null,
    menu: List<MenuAction> = emptyList(),
) {
    val visual = job.statusVisual()
    val running = job.status == JobStatus.RUNNING || job.status == JobStatus.SAVING
    val step = job.nextStep(context)
    val line = jobStatusLine(job)
    val finishedAt = job.finishedAt
    val time = if (finishedAt != null && job.status == JobStatus.FINISHED) shortTime(finishedAt) else null
    DownloadRow(
        model = DownloadRowModel(
            headline = jobName(job),
            statusLine = if (time != null) stringResource(R.string.ds_line_with_time, line, time) else line,
            thumb = job.thumbPath?.let(::File),
            shape = job.target.type.thumbShape(),
            placeholder = job.target.type.icon(),
            statusIcon = visual.icon,
            tone = visual.tone,
            showProgress = running,
            fraction = if (job.status == JobStatus.SAVING) null else job.counts.fraction,
        ),
        onClick = onClick,
        modifier = modifier,
        onClickLabel = stringResource(R.string.ds_open_details),
        action = step?.let { UiAction(jobStepLabel(it)) { onStep(it) } },
        dismiss = onCancel?.let {
            UiAction(
                stringResource(
                    if (running) R.string.ds_cancel_download else R.string.ds_remove_from_queue,
                ),
                it,
            )
        },
        menu = menu,
    )
}

/** Clock time for today, otherwise a short date. */
@Composable
fun shortTime(millis: Long): String {
    val context = LocalContext.current
    val flags = if (DateUtils.isToday(millis)) DateUtils.FORMAT_SHOW_TIME else {
        DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH
    }
    return DateUtils.formatDateTime(context, millis, flags)
}
