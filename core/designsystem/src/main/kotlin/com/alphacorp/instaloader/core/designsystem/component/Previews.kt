package com.alphacorp.instaloader.core.designsystem.component

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.alphacorp.instaloader.core.designsystem.icon.AppIcon
import com.alphacorp.instaloader.core.designsystem.theme.AppTheme
import com.alphacorp.instaloader.core.designsystem.theme.Spacing

@Preview(name = "Light", widthDp = 360)
@Preview(name = "Dark", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Font 200%", widthDp = 360, fontScale = 2f)
private annotation class ComponentPreviews

@Composable
private fun PreviewSurface(content: @Composable () -> Unit) {
    AppTheme(dynamicColor = false) { Surface { content() } }
}

@ComponentPreviews
@Composable
private fun ButtonsPreview() = PreviewSurface {
    Column(Modifier.padding(Spacing.md), Arrangement.spacedBy(Spacing.xs)) {
        PrimaryButton("Download", onClick = {}, icon = AppIcon.Download)
        PrimaryButton("Download", onClick = {}, enabled = false)
        PrimaryButton("Checking", onClick = {}, loading = true)
        SecondaryButton("Open folder", onClick = {}, icon = AppIcon.FolderOpen)
        TextAction("Retry", onClick = {})
    }
}

@ComponentPreviews
@Composable
private fun HomePreview() = PreviewSurface {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        val margin = Modifier.padding(horizontal = Spacing.md)
        AppTopBar("Download from Instagram")
        LinkField("", {}, {}, {}, "Link, username or #hashtag", margin)
        LinkField("example.com/a", {}, {}, {}, "", margin, error = "This link isn't from Instagram.")
        TargetRow(TargetLeading.Avatar(null), "@natgeo", supporting = "Profile · 1,204 posts")
        TargetRow(TargetLeading.TypeIcon(AppIcon.Link), "Instagram link", loading = true)
        ChoicesRow("Posts, Reels · Newest 50", "Change", onClick = {})
        MessageBlock(
            icon = AppIcon.Lock,
            title = "Stories need a login.",
            body = "Instagram only shows these to logged-in accounts.",
            modifier = margin,
        )
        NowCard("@nasa", "12 of 50 files", 0.24f, {}, {}, margin, note = "2 more waiting")
    }
}

@ComponentPreviews
@Composable
private fun DownloadRowsPreview() = PreviewSurface {
    Column {
        SectionHeader("Recent", action = UiAction("See all") {})
        DownloadRow(
            model = DownloadRowModel(
                headline = "@natgeo",
                statusLine = "12 of 50 files",
                shape = ThumbShape.CIRCLE,
                placeholder = AppIcon.Person,
                showProgress = true,
                fraction = 0.24f,
            ),
            onClick = {},
            dismiss = UiAction("Cancel download") {},
        )
        DownloadRow(
            model = DownloadRowModel(
                headline = "Reel by @nasa",
                statusLine = "Saved 1 file",
                placeholder = AppIcon.Movie,
                statusIcon = AppIcon.CheckCircle,
            ),
            onClick = {},
            menu = listOf(MenuAction("Open folder") {}),
        )
        DownloadRow(
            model = DownloadRowModel(
                headline = "#sunset",
                statusLine = "The connection was lost.",
                placeholder = AppIcon.Tag,
                statusIcon = AppIcon.Error,
                tone = StatusTone.ERROR,
            ),
            onClick = {},
            action = UiAction("Retry") {},
        )
    }
}

@ComponentPreviews
@Composable
private fun SettingsPreview() = PreviewSurface {
    Column {
        AppTopBar("Settings", onBack = {})
        SettingsRow("Download engine", {}, value = "Instaloader", leadingIcon = AppIcon.Download)
        SettingsRow("Account", {}, value = "Login expired", leadingIcon = AppIcon.Person, valueIsError = true)
        SwitchRow("Captions", true, {}, supporting = "Save each caption as a text file.")
        SwitchRow("Comments", false, {}, supporting = "Not available with yt-dlp", enabled = false)
        CheckRow("Stories", false, {}, trailingLabel = "Needs login", enabled = false)
        RadioRow("Instaloader", true, {}, supporting = "Version 4.14.2", trailingLabel = "Works with this link")
        NoticeRow(AppIcon.Warning, "Instagram can restrict accounts used for downloading.", tone = StatusTone.ERROR)
    }
}

@ComponentPreviews
@Composable
private fun EmptyStatePreview() = PreviewSurface {
    EmptyState(
        icon = AppIcon.Download,
        title = "Nothing downloading",
        body = "Start a download from Home.",
        action = UiAction("See history") {},
    )
}

@ComponentPreviews
@Composable
private fun ConfirmDialogPreview() = PreviewSurface {
    ConfirmDialog("Clear history?", "Your files are not deleted.", "Clear", {}, {}, destructive = true)
}

@ComponentPreviews
@Composable
private fun ValueDialogPreview() = PreviewSurface {
    ValueDialog("Retries", "30", {}, {}, validate = { "Enter a number from 1 to 10." })
}
