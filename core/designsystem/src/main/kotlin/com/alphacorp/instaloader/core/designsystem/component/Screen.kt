package com.alphacorp.instaloader.core.designsystem.component

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.Surface
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Badge
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.material3.adaptive.navigationsuite.rememberNavigationSuiteScaffoldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import com.alphacorp.instaloader.core.designsystem.R
import com.alphacorp.instaloader.core.designsystem.icon.AppIcon
import com.alphacorp.instaloader.core.designsystem.icon.imageVector
import com.alphacorp.instaloader.core.designsystem.theme.Sizes
import com.alphacorp.instaloader.core.designsystem.theme.Spacing

/** Side margin of a screen: 16dp on a phone, 24dp on wider windows. Rows apply it themselves. */
@Composable
fun screenMargin(): Dp =
    if (LocalWindowInfo.current.containerDpSize.width < Sizes.mediumWidth) Spacing.md else Spacing.lg

/** Screen title bar. A pushed screen passes [onBack]; a close button replaces the arrow's icon. */
@Composable
fun AppTopBar(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    backIcon: AppIcon = AppIcon.ArrowBack,
    backLabel: String = stringResource(R.string.ds_back),
    scrollBehavior: TopAppBarScrollBehavior? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    TopAppBar(
        title = {
            Text(
                text = title,
                modifier = Modifier.semantics { heading() },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        modifier = modifier,
        navigationIcon = { if (onBack != null) AppIconButton(backIcon, backLabel, onBack) },
        actions = actions,
        scrollBehavior = scrollBehavior,
    )
}

/** Top bar of the first screen: the app's mark and name. */
@Composable
fun BrandTopBar(modifier: Modifier = Modifier) {
    TopAppBar(
        title = {
            Row(
                modifier = Modifier.semantics(mergeDescendants = true) { heading() },
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary) {
                    Icon(
                        painter = painterResource(R.drawable.ds_logo),
                        contentDescription = null,
                        modifier = Modifier.padding(Spacing.xs).size(Sizes.icon),
                    )
                }
                Text(text = stringResource(R.string.ds_brand), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        },
        modifier = modifier,
    )
}

/**
 * Content column centred at 600dp. Pass the scaffold's padding as [contentPadding]. Leave
 * [scrollState] null when the content scrolls itself, such as a lazy list.
 */
@Composable
fun ScreenColumn(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    scrollState: ScrollState? = null,
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            // On the outer box, so the empty sides of a wide window scroll too.
            .then(if (scrollState != null) Modifier.verticalScroll(scrollState) else Modifier)
            .padding(contentPadding)
            // What the scaffold already covers, such as a pinned button above the keyboard, is not added again.
            .consumeWindowInsets(contentPadding)
            .imePadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = Sizes.contentMaxWidth)
                .fillMaxWidth(),
            verticalArrangement = verticalArrangement,
            content = content,
        )
    }
}

/** Shown when a list has nothing in it: what this place is for, and at most one way forward. */
@Composable
fun EmptyState(
    icon: AppIcon,
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    action: UiAction? = null,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = screenMargin())
            .padding(top = Spacing.xxl, bottom = Spacing.lg),
    ) {
        Icon(
            imageVector = icon.imageVector,
            contentDescription = null,
            modifier = Modifier.size(Sizes.iconLarge),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = title,
            modifier = Modifier
                .padding(top = Spacing.md)
                .semantics { heading() },
            style = MaterialTheme.typography.headlineSmall,
        )
        Supporting(body, Modifier.padding(top = Spacing.xs))
        if (action != null) {
            SecondaryButton(action.label, action.onClick, Modifier.padding(top = Spacing.lg))
        }
    }
}

/** One main destination. A [badge] above 0 is the number of downloads in progress. */
@Immutable
data class AppNavItem(
    val label: String,
    val icon: AppIcon,
    val selectedIcon: AppIcon,
    val badge: Int = 0,
)

/**
 * App shell: a bottom bar on phones, a rail on wider windows and on phones held sideways. The bar
 * steps aside while the keyboard is open, so a pinned button can sit right above the keys.
 */
@Composable
fun AppNavigationSuite(
    selected: Int,
    items: List<AppNavItem>,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    /** False while a screen needs the whole window. */
    visible: Boolean = true,
    content: @Composable () -> Unit,
) {
    val window = LocalWindowInfo.current.containerDpSize
    val useRail = window.width >= Sizes.mediumWidth || window.height < Sizes.compactHeight
    val layoutType = when {
        !visible -> NavigationSuiteType.None
        useRail -> NavigationSuiteType.NavigationRail
        rememberKeyboardOpen() -> NavigationSuiteType.None
        else -> NavigationSuiteType.NavigationBar
    }
    // Looked up here because the item list below is not built in composition.
    val descriptions = items.map { item ->
        if (item.badge > 0) stringResource(R.string.ds_nav_in_progress, item.label, item.badge) else null
    }

    NavigationSuiteScaffold(
        navigationSuiteItems = {
            items.forEachIndexed { index, item ->
                val isSelected = index == selected
                val description = descriptions[index]
                item(
                    selected = isSelected,
                    onClick = { onSelect(index) },
                    icon = {
                        Icon(
                            imageVector = (if (isSelected) item.selectedIcon else item.icon).imageVector,
                            contentDescription = null,
                        )
                    },
                    modifier = Modifier.semantics {
                        if (description != null) contentDescription = description
                    },
                    label = { Text(item.label) },
                    badge = if (item.badge > 0) {
                        { Badge(Modifier.clearAndSetSemantics {}) { Text(item.badge.toString()) } }
                    } else {
                        null
                    },
                )
            }
        },
        modifier = modifier,
        layoutType = layoutType,
        navigationSuiteColors = NavigationSuiteDefaults.colors(
            navigationBarContainerColor = MaterialTheme.colorScheme.surfaceContainer,
            navigationRailContainerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        state = rememberNavigationSuiteScaffoldState(),
        content = content,
    )
}

@Composable
private fun rememberKeyboardOpen(): Boolean {
    val ime = WindowInsets.ime
    val density = LocalDensity.current
    // Derived, so the shell recomposes on open and close but not on every animation frame.
    val open by remember(ime, density) { derivedStateOf { ime.getBottom(density) > 0 } }
    return open
}
