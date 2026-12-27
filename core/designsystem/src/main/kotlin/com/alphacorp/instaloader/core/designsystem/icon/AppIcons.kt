package com.alphacorp.instaloader.core.designsystem.icon

import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import com.alphacorp.instaloader.core.designsystem.R

/**
 * Every icon in the app: Material Symbols Rounded, 24dp, weight 400. Use an entry where an icon
 * has to travel through state built outside composition (row models, notifications via [resId]);
 * use [AppIcons] when calling a component directly.
 */
enum class AppIcon(@DrawableRes val resId: Int) {
    Home(R.drawable.ds_ic_home),
    HomeFilled(R.drawable.ds_ic_home_filled),
    Download(R.drawable.ds_ic_download),
    DownloadFilled(R.drawable.ds_ic_download_filled),
    Settings(R.drawable.ds_ic_settings),
    SettingsFilled(R.drawable.ds_ic_settings_filled),
    ContentPaste(R.drawable.ds_ic_content_paste),
    Link(R.drawable.ds_ic_link),
    Close(R.drawable.ds_ic_close),
    Person(R.drawable.ds_ic_person),
    Image(R.drawable.ds_ic_image),
    Movie(R.drawable.ds_ic_movie),
    Story(R.drawable.ds_ic_auto_stories),
    Highlight(R.drawable.ds_ic_star),
    Tag(R.drawable.ds_ic_tag),
    FolderOpen(R.drawable.ds_ic_folder_open),
    MoreVert(R.drawable.ds_ic_more_vert),
    Refresh(R.drawable.ds_ic_refresh),
    Error(R.drawable.ds_ic_error),
    WifiOff(R.drawable.ds_ic_wifi_off),
    Lock(R.drawable.ds_ic_lock),
    CheckCircle(R.drawable.ds_ic_check_circle),
    Schedule(R.drawable.ds_ic_schedule),
    PauseCircle(R.drawable.ds_ic_pause_circle),
    ArrowBack(R.drawable.ds_ic_arrow_back),
    ChevronRight(R.drawable.ds_ic_chevron_right),
    Warning(R.drawable.ds_ic_warning),
    Shield(R.drawable.ds_ic_shield),
    Delete(R.drawable.ds_ic_delete),
    ContentCopy(R.drawable.ds_ic_content_copy),
    Info(R.drawable.ds_ic_info),
}

/** The drawable as an [ImageVector]; tint comes from the `Icon` that draws it. */
val AppIcon.imageVector: ImageVector
    @Composable get() = ImageVector.vectorResource(resId)

/** Icons by name, for use inside composition: `Icon(AppIcons.Link, contentDescription = null)`. */
object AppIcons {
    val Home: ImageVector @Composable get() = AppIcon.Home.imageVector
    val HomeFilled: ImageVector @Composable get() = AppIcon.HomeFilled.imageVector
    val Download: ImageVector @Composable get() = AppIcon.Download.imageVector
    val DownloadFilled: ImageVector @Composable get() = AppIcon.DownloadFilled.imageVector
    val Settings: ImageVector @Composable get() = AppIcon.Settings.imageVector
    val SettingsFilled: ImageVector @Composable get() = AppIcon.SettingsFilled.imageVector
    val ContentPaste: ImageVector @Composable get() = AppIcon.ContentPaste.imageVector
    val Link: ImageVector @Composable get() = AppIcon.Link.imageVector
    val Close: ImageVector @Composable get() = AppIcon.Close.imageVector
    val Person: ImageVector @Composable get() = AppIcon.Person.imageVector
    val Image: ImageVector @Composable get() = AppIcon.Image.imageVector
    val Movie: ImageVector @Composable get() = AppIcon.Movie.imageVector
    val Story: ImageVector @Composable get() = AppIcon.Story.imageVector
    val Highlight: ImageVector @Composable get() = AppIcon.Highlight.imageVector
    val Tag: ImageVector @Composable get() = AppIcon.Tag.imageVector
    val FolderOpen: ImageVector @Composable get() = AppIcon.FolderOpen.imageVector
    val MoreVert: ImageVector @Composable get() = AppIcon.MoreVert.imageVector
    val Refresh: ImageVector @Composable get() = AppIcon.Refresh.imageVector
    val Error: ImageVector @Composable get() = AppIcon.Error.imageVector
    val WifiOff: ImageVector @Composable get() = AppIcon.WifiOff.imageVector
    val Lock: ImageVector @Composable get() = AppIcon.Lock.imageVector
    val CheckCircle: ImageVector @Composable get() = AppIcon.CheckCircle.imageVector
    val Schedule: ImageVector @Composable get() = AppIcon.Schedule.imageVector
    val PauseCircle: ImageVector @Composable get() = AppIcon.PauseCircle.imageVector
    val ArrowBack: ImageVector @Composable get() = AppIcon.ArrowBack.imageVector
    val ChevronRight: ImageVector @Composable get() = AppIcon.ChevronRight.imageVector
    val Warning: ImageVector @Composable get() = AppIcon.Warning.imageVector
    val Shield: ImageVector @Composable get() = AppIcon.Shield.imageVector
    val Delete: ImageVector @Composable get() = AppIcon.Delete.imageVector
    val ContentCopy: ImageVector @Composable get() = AppIcon.ContentCopy.imageVector
    val Info: ImageVector @Composable get() = AppIcon.Info.imageVector
}
