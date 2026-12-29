package com.alphacorp.instaloader.feature.login

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import com.alphacorp.instaloader.core.designsystem.component.AppTopBar
import com.alphacorp.instaloader.core.designsystem.component.EmptyState
import com.alphacorp.instaloader.core.designsystem.component.UiAction
import com.alphacorp.instaloader.core.designsystem.component.screenMargin
import com.alphacorp.instaloader.core.designsystem.icon.AppIcon
import com.alphacorp.instaloader.core.designsystem.theme.Spacing

private enum class WebProblem { LOAD_FAILED, BLOCKED, NO_WEB_VIEW }

/** Instagram's own login page. The app only looks at the cookies once the login is complete. */
@Composable
internal fun LoginWebPage(finishing: Boolean, onPageShown: (String) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val pageShown by rememberUpdatedState(onPageShown)
    var host by remember { mutableStateOf("instagram.com") }
    var progress by remember { mutableFloatStateOf(0f) }
    var problem by remember { mutableStateOf<WebProblem?>(null) }

    val webView = remember {
        createWebView(
            context = context,
            onCommitted = { url ->
                host = Uri.parse(url).host.orEmpty().removePrefix("www.")
                pageShown(url)
            },
            onProgress = { progress = it },
            onProblem = { problem = it },
        )
    }
    if (webView == null) problem = WebProblem.NO_WEB_VIEW
    DisposableEffect(webView) {
        onDispose { webView?.destroy() }
    }
    BackHandler {
        if (webView?.canGoBack() == true && problem == null) webView.goBack() else onClose()
    }

    Scaffold(
        topBar = {
            Column {
                AppTopBar(
                    title = stringResource(R.string.login_web_title),
                    onBack = onClose,
                    backIcon = AppIcon.Close,
                    backLabel = stringResource(R.string.login_web_close),
                )
                // The address of the page that is really showing, so it can be told from a fake.
                Text(
                    text = if (finishing) stringResource(R.string.login_finishing) else host,
                    modifier = Modifier.padding(horizontal = screenMargin()).padding(bottom = Spacing.xs),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (finishing) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else if (progress < 1f && problem == null) {
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                }
            }
        },
    ) { padding ->
        val modifier = Modifier.padding(padding).consumeWindowInsets(padding)
        val restart = {
            problem = null
            webView?.loadUrl(LOGIN_URL)
            Unit
        }
        when (problem) {
            WebProblem.LOAD_FAILED -> EmptyState(
                icon = AppIcon.WifiOff,
                title = stringResource(R.string.login_web_failed),
                body = stringResource(R.string.login_web_failed_body),
                modifier = modifier,
                action = UiAction(stringResource(R.string.login_web_retry), restart),
            )
            WebProblem.BLOCKED -> EmptyState(
                icon = AppIcon.Shield,
                title = stringResource(R.string.login_web_blocked),
                body = stringResource(R.string.login_web_blocked_body),
                modifier = modifier,
                action = UiAction(stringResource(R.string.login_web_back), restart),
            )
            WebProblem.NO_WEB_VIEW -> EmptyState(
                icon = AppIcon.Error,
                title = stringResource(R.string.login_web_missing),
                body = stringResource(R.string.login_web_missing_body),
                modifier = modifier,
                action = UiAction(stringResource(R.string.login_web_close), onClose),
            )
            null -> if (webView != null) {
                AndroidView(factory = { webView }, modifier = modifier.fillMaxSize().imePadding())
            }
        }
    }
}

/** Null when the phone has no working WebView. */
@SuppressLint("SetJavaScriptEnabled") // Instagram's login does not work without it; hosts are restricted.
private fun createWebView(
    context: Context,
    onCommitted: (String) -> Unit,
    onProgress: (Float) -> Unit,
    onProblem: (WebProblem) -> Unit,
): WebView? {
    val view = try {
        WebView(context)
    } catch (_: RuntimeException) {
        return null
    }
    view.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    view.settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        allowFileAccess = false
        allowContentAccess = false
        // Instagram and Facebook turn away browsers that say they are embedded.
        userAgentString = userAgentString.replace("; wv", "")
    }
    CookieManager.getInstance().setAcceptCookie(true)
    view.webChromeClient = object : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) = onProgress(newProgress / 100f)
    }
    view.webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (!request.isForMainFrame) return false
            return when (judgeLink(request.url.toString())) {
                LinkVerdict.ALLOW -> false
                LinkVerdict.IGNORE -> true
                LinkVerdict.BLOCK -> {
                    onProblem(WebProblem.BLOCKED)
                    true
                }
            }
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            // Covers navigations that never pass through shouldOverrideUrlLoading.
            if (url != BLANK && judgeLink(url) == LinkVerdict.BLOCK) {
                view.stopLoading()
                onProblem(WebProblem.BLOCKED)
            }
        }

        override fun onPageCommitVisible(view: WebView, url: String) = onCommitted(url)

        // Also called when Instagram moves on after a login without loading a new page.
        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) = onCommitted(url)

        // Cookies of a login that needs no new address are only there once the page is done.
        override fun onPageFinished(view: WebView, url: String) {
            if (judgeLink(url) == LinkVerdict.ALLOW) onCommitted(url)
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) onProblem(WebProblem.LOAD_FAILED)
        }
    }
    view.loadUrl(LOGIN_URL)
    return view
}

private const val BLANK = "about:blank"
