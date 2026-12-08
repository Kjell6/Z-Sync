package de.kjell.zencompanion.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.AddBox
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.IndeterminateCheckBox
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Cookie
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FormatSize
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import de.kjell.zencompanion.ui.components.BookmarkDestinationPicker
import de.kjell.zencompanion.ui.theme.LocalZenColors
import de.kjell.zencompanion.util.Haptics
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.kjell.zencompanion.R
import de.kjell.zencompanion.data.BlockCategory
import de.kjell.zencompanion.data.ContentBlockingSettings
import de.kjell.zencompanion.data.SaveKind
import de.kjell.zencompanion.data.SitePermission
import de.kjell.zencompanion.data.SitePermissionChoice
import de.kjell.zencompanion.data.SitePermissionStore
import de.kjell.zencompanion.data.SiteTranslationRule
import de.kjell.zencompanion.data.SiteTranslationRules
import de.kjell.zencompanion.data.blockingSiteKey
import de.kjell.zencompanion.ui.components.LocalChromeGlass
import de.kjell.zencompanion.ui.browser.MiniBrowserViewModel
import de.kjell.zencompanion.ui.browser.MiniBrowserZoom
import de.kjell.zencompanion.ui.browser.translation.PageTranslationState
import de.kjell.zencompanion.ui.sheets.ZenSheet
import de.kjell.zencompanion.ui.theme.ZenMenu
import de.kjell.zencompanion.ui.theme.ZenMenuGroup
import de.kjell.zencompanion.ui.theme.ZenMenuGroupGap
import de.kjell.zencompanion.ui.theme.ZenMenuItem
import de.kjell.zencompanion.ui.theme.rememberAnchoredMenuPositionProvider
import de.kjell.zencompanion.ui.theme.ZenLayout

/** How long the menu's two pages take to cross-fade. */
private const val MenuPageFadeMs = 160

private val MenuTileMinHeight = 76.dp
private val MenuGroupGap = 16.dp

/** The two categories Site Settings' one "Block ads and trackers" switch drives. */
private val AdsAndTrackers = listOf(BlockCategory.ADS, BlockCategory.TRACKERS)

/**
 * The page menu, as a native Material 3 modal sheet: one surface with the
 * tools, and Site Settings as its second page. Every row is a Material
 * `ListItem`, every picker a `DropdownMenu`; the app's own theme colors and
 * shapes carry over, the custom glass menu chrome does not.
 */
@Composable
internal fun BrowserPageMenu(
    state: MiniBrowserViewModel.State,
    viewModel: MiniBrowserViewModel,
    /** The page's host: null without a page, when Site Settings cannot open. */
    host: String?,
    blockingSettings: ContentBlockingSettings,
    /** Block ads and trackers together: one site switch, two overrides. */
    onAdsTrackersChange: (Boolean) -> Unit,
    onCookieBannersChange: (Boolean) -> Unit,
    permissions: SitePermissionStore,
    translationRules: SiteTranslationRules,
    canTranslatePage: Boolean,
    onTranslationRuleChange: (SiteTranslationRule) -> Unit,
    signedIn: Boolean,
    canSendToDevice: Boolean,
    onSendToDevice: () -> Unit,
    canPin: Boolean,
    /** Signed in with spaces: the Pin tile is there (enabled by [canPin]). */
    pinAvailable: Boolean = false,
    onCopyLink: () -> Unit,
    onFind: () -> Unit,
    onShare: () -> Unit,
    onOpenDownloads: () -> Unit,
    onPin: () -> Unit,
    /** "Add to Essentials": the row is on and shows the custom set. */
    canAddEssential: Boolean = false,
    isEssential: Boolean = false,
    essentialsFull: Boolean = false,
    onToggleEssential: () -> Unit = {},
    translation: PageTranslationState,
    onTranslateRow: () -> Unit,
    onDismiss: () -> Unit,
    onOpenSiteSettings: () -> Unit,
    onBackToMenu: () -> Unit,
    /** Minimal mode: the upper row's navigation, last and nearest the bar. */
    minimalNav: (@Composable () -> Unit)? = null,
) {
    ZenSheet(
        onDismiss = onDismiss,
        skipPartiallyExpanded = true,
        // On Site Settings, Back is the page's own: it returns to the menu
        // instead of dismissing the whole sheet. Drag-down and the scrim still
        // dismiss, as on every sheet.
        dismissOnBackPress = !(state.menuSiteSettings && host != null),
    ) {
        BackHandler(enabled = state.menuSiteSettings && host != null) {
            onBackToMenu()
        }
        // Inside the sheet there is no page to sample: the minimal-mode row is
        // lift on the sheet, never glass on glass.
        CompositionLocalProvider(
            LocalChromeGlass provides LocalChromeGlass.current?.copy(backdrop = null),
        ) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(
                modifier = Modifier
                    .widthIn(max = ZenLayout.MaxContentWidth + 32.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
            ) {
                Crossfade(
                    targetState = state.menuSiteSettings && host != null,
                    animationSpec = tween(MenuPageFadeMs),
                    label = "menuPage",
                ) { showSiteSettings ->
                    if (showSiteSettings && host != null) {
                        SiteSettingsPage(
                            host = host,
                            blockedCount = state.blockedCount,
                            settings = blockingSettings,
                            onAdsTrackersChange = onAdsTrackersChange,
                            onCookieBannersChange = onCookieBannersChange,
                            permissions = permissions,
                            translationRules = translationRules,
                            showsTranslation = canTranslatePage,
                            onTranslationRuleChange = onTranslationRuleChange,
                            onBack = onBackToMenu,
                        )
                    } else {
                        MenuPage(
                            state = state,
                            viewModel = viewModel,
                            signedIn = signedIn,
                            canSendToDevice = canSendToDevice,
                            onSendToDevice = onSendToDevice,
                            canPin = canPin,
                            pinAvailable = pinAvailable,
                            onCopyLink = onCopyLink,
                            onFind = onFind,
                            onShare = onShare,
                            onOpenDownloads = onOpenDownloads,
                            onOpenSiteSettings = onOpenSiteSettings,
                            canOpenSiteSettings = host != null,
                            onPin = onPin,
                            canAddEssential = canAddEssential,
                            isEssential = isEssential,
                            essentialsFull = essentialsFull,
                            onToggleEssential = onToggleEssential,
                            translation = translation,
                            canTranslatePage = canTranslatePage,
                            onTranslateRow = onTranslateRow,
                            onDismiss = onDismiss,
                            minimalNav = minimalNav,
                        )
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun MenuPage(
    state: MiniBrowserViewModel.State,
    viewModel: MiniBrowserViewModel,
    signedIn: Boolean,
    canSendToDevice: Boolean,
    onSendToDevice: () -> Unit,
    canPin: Boolean,
    /** Signed in with spaces: the Pin tile is there (enabled by [canPin]). */
    pinAvailable: Boolean = false,
    onCopyLink: () -> Unit,
    onFind: () -> Unit,
    onShare: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenSiteSettings: () -> Unit,
    canOpenSiteSettings: Boolean,
    onPin: () -> Unit,
    /** "Add to Essentials": the row is on and shows the custom set. */
    canAddEssential: Boolean = false,
    isEssential: Boolean = false,
    essentialsFull: Boolean = false,
    onToggleEssential: () -> Unit = {},
    translation: PageTranslationState,
    canTranslatePage: Boolean,
    onTranslateRow: () -> Unit,
    onDismiss: () -> Unit,
    minimalNav: (@Composable () -> Unit)?,
) {
    // Opening the menu re-reads the active source: the setting, or the Zen
    // tree, may have changed since the page loaded.
    LaunchedEffect(Unit) { viewModel.refreshBookmarkState() }
    Column(verticalArrangement = Arrangement.spacedBy(MenuGroupGap)) {
        // Destinations: the lists the sheet and its pages open.
        SheetGroup {
            MenuRow(
                icon = Icons.Outlined.Download,
                title = stringResource(R.string.downloads_title),
                trailing = chevron(),
                onClick = {
                    onDismiss()
                    onOpenDownloads()
                },
            )
            MenuDivider()
            MenuRow(
                icon = Icons.Outlined.Tune,
                title = stringResource(R.string.browser_site_settings),
                trailing = chevron(),
                enabled = canOpenSiteSettings,
                onClick = onOpenSiteSettings,
            )
        }

        if (canSendToDevice) {
            SheetGroup {
                MenuRow(
                    icon = Icons.Outlined.Devices,
                    title = stringResource(R.string.send_tab_title),
                    trailing = chevron(),
                    onClick = onSendToDevice,
                )
            }
        }

        // The page's tools.
        SheetGroup {
            MenuRow(
                icon = if (state.copyConfirmed) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                title = stringResource(
                    if (state.copyConfirmed) R.string.browser_copied else R.string.browser_copy_link,
                ),
                onClick = onCopyLink,
            )
            MenuDivider()
            ListItem(
                colors = transparentRow(),
                modifier = Modifier.toggleable(
                    value = state.requestsDesktopSite,
                    role = Role.Switch,
                    onValueChange = { viewModel.toggleDesktopSite() },
                ),
                leadingContent = { Icon(Icons.Outlined.DesktopWindows, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.browser_desktop_site)) },
                trailingContent = {
                    Switch(checked = state.requestsDesktopSite, onCheckedChange = null)
                },
            )
            MenuDivider()
            ListItem(
                colors = transparentRow(),
                leadingContent = { Icon(Icons.Outlined.FormatSize, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.browser_page_zoom)) },
                trailingContent = {
                    ZoomStepper(
                        zoom = state.pageZoom,
                        onZoomIn = viewModel::zoomIn,
                        onZoomOut = viewModel::zoomOut,
                        onReset = viewModel::resetPageZoom,
                    )
                },
            )
            MenuDivider()
            val readerTrailing: (@Composable () -> Unit)? = when {
                state.readerLoading -> { { Busy() } }
                state.readerArticle != null -> { { Icon(Icons.Outlined.Check, contentDescription = null) } }
                else -> null
            }
            MenuRow(
                icon = Icons.Outlined.Description,
                title = stringResource(R.string.browser_reader),
                trailing = readerTrailing,
                // Same as iOS: off while the article is being read or no page shows.
                enabled = !state.readerLoading && state.currentUrl.isNotEmpty(),
                onClick = viewModel::toggleReader,
            )
            if (canTranslatePage) {
                MenuDivider()
                val translateTrailing: (@Composable () -> Unit)? = when {
                    translation.isBusy -> { { Busy() } }
                    translation is PageTranslationState.Translated -> {
                        { Icon(Icons.Outlined.Check, contentDescription = null) }
                    }
                    else -> null
                }
                MenuRow(
                    icon = Icons.Outlined.Translate,
                    title = stringResource(
                        when {
                            translation is PageTranslationState.Translated -> R.string.browser_translate_original
                            translation.isBusy -> R.string.browser_translate_cancel
                            else -> R.string.browser_translate_page
                        },
                    ),
                    trailing = translateTrailing,
                    onClick = onTranslateRow,
                )
            }
        }

        // Equal tiles, one width each. Left to right: Find, Share, Save, Pin.
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MenuTile(
                icon = Icons.Outlined.Search,
                title = stringResource(R.string.browser_find_short),
                onClick = onFind,
            )
            MenuTile(
                icon = Icons.Outlined.Share,
                title = stringResource(R.string.browser_share),
                onClick = onShare,
            )
            SaveTile(
                state = state,
                viewModel = viewModel,
                canAddEssential = canAddEssential,
                isEssential = isEssential,
                essentialsFull = essentialsFull,
                onToggleEssential = onToggleEssential,
            )
            if (pinAvailable) {
                val effectiveKind = if (viewModel.allowsNormalTabs) state.saveKind else SaveKind.PINNED
                MenuTile(
                    icon = Icons.Outlined.PushPin,
                    title = stringResource(
                        if (effectiveKind == SaveKind.NORMAL) R.string.browser_save_short else R.string.browser_pin_short,
                    ),
                    enabled = canPin,
                    onClick = onPin,
                )
            }
        }

        // Where the bookmark went: the pin row's twin, under the tiles. The
        // sheet just grows by it; the menu stays open and the row goes alone.
        if (state.showBookmarkBanner) {
            BookmarkSavedRow(state = state, viewModel = viewModel)
        }

        minimalNav?.invoke()
    }
}

@Composable
private fun SiteSettingsPage(
    host: String,
    blockedCount: Int,
    settings: ContentBlockingSettings,
    onAdsTrackersChange: (Boolean) -> Unit,
    onCookieBannersChange: (Boolean) -> Unit,
    permissions: SitePermissionStore,
    translationRules: SiteTranslationRules,
    showsTranslation: Boolean,
    onTranslationRuleChange: (SiteTranslationRule) -> Unit,
    onBack: () -> Unit,
) {
    val site = blockingSiteKey(host)
    // The pair's one switch: usable when Settings leaves either category on.
    // Checked when any category that is on in Settings is still on for this
    // site, so a site that turned off only the ads it can turn off reads Off.
    val blockingEnabled = AdsAndTrackers.any { settings.isOn(it) }
    val blockingOn = AdsAndTrackers.any { category ->
        settings.isOn(category) && settings.isOn(category, host)
    }
    val cookieBannersOn = settings.isOn(BlockCategory.COOKIE_BANNERS, host)
    val cookieBannersEnabled = settings.isOn(BlockCategory.COOKIE_BANNERS)
    val choices by permissions.choices.collectAsState()
    // Collected so a newly asked kind shows up while the sheet is open.
    val asked by permissions.asked.collectAsState()
    val askedKinds = remember(asked, host) {
        SitePermission.entries.filter { it in permissions.askedKinds(host) }
    }

    Column(verticalArrangement = Arrangement.spacedBy(MenuGroupGap)) {
        // Header: back to the menu, the page's title, the site it is for.
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = stringResource(R.string.browser_back),
                )
            }
            Column(modifier = Modifier.padding(start = 4.dp)) {
                Text(
                    text = stringResource(R.string.browser_site_settings),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = site,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        SheetGroup {
            ListItem(
                colors = transparentRow(),
modifier = Modifier.toggleable(
                    value = blockingOn,
                    enabled = blockingEnabled,
                    role = Role.Switch,
                    onValueChange = onAdsTrackersChange,
                ),
                leadingContent = { Icon(Icons.Outlined.Shield, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.site_settings_block_ads_trackers)) },
                supportingContent = when {
                    !blockingEnabled -> {
                        { Text(stringResource(R.string.blocking_off_in_settings)) }
                    }
                    blockedCount > 0 -> {
                        { Text(stringResource(R.string.site_settings_blocked, blockedCount)) }
                    }
                    else -> null
                },
                trailingContent = {
                    Switch(
                        checked = blockingOn,
                        onCheckedChange = null,
                        enabled = blockingEnabled,
                    )
                },
            )
            MenuDivider()
            ChoiceRow(
                icon = Icons.Outlined.Cookie,
                title = stringResource(R.string.browser_cookie_banners),
                value = stringResource(
                    when {
                        !cookieBannersEnabled -> R.string.blocking_off_in_settings
                        cookieBannersOn -> R.string.browser_cookie_mode_decline
                        else -> R.string.browser_cookie_mode_off
                    },
                ),
                enabled = cookieBannersEnabled,
                options = listOf(true, false),
                optionTitle = {
                    stringResource(
                        if (it) R.string.browser_cookie_mode_decline else R.string.browser_cookie_mode_off,
                    )
                },
                selected = cookieBannersOn,
                onSelect = onCookieBannersChange,
            )
        }

        // This Site: the page's own translation rule, kept out of the menu.
        if (showsTranslation) {
            Column {
                SectionLabel(stringResource(R.string.site_settings_this_site))
                SheetGroup {
                    var rule by remember(host) { mutableStateOf(translationRules.rule(host)) }
                    ChoiceRow(
                        icon = Icons.Outlined.Translate,
                        title = stringResource(R.string.browser_translate_site),
                        value = stringResource(rule.title),
                        options = SiteTranslationRule.entries,
                        optionTitle = { stringResource(it.title) },
                        selected = rule,
                        onSelect = { option ->
                            rule = option
                            translationRules.set(host, option)
                            onTranslationRuleChange(option)
                        },
                    )
                }
            }
        }

        // Only what this site actually asked for.
        if (askedKinds.isNotEmpty()) {
            Column {
                SectionLabel(stringResource(R.string.site_settings_permissions))
                SheetGroup {
                    askedKinds.forEachIndexed { index, kind ->
                        // A remembered dropdown stays with its kind when the
                        // list gains a row while the sheet is open.
                        key(host, kind) {
                            if (index > 0) MenuDivider()
                            val current = choices.let { permissions.choice(kind, host) }
                            ChoiceRow(
                                icon = kind.icon,
                                title = stringResource(kind.title),
                                value = stringResource(choiceTitle(current)),
                                options = listOf(null, SitePermissionChoice.ALLOW, SitePermissionChoice.BLOCK),
                                optionTitle = { stringResource(choiceTitle(it)) },
                                selected = current,
                                onSelect = { choice -> permissions.set(choice, listOf(kind), host) },
                            )
                        }
                    }
                }
            }
        }

        // What these switches cover, and where the global ones live.
        Text(
            text = stringResource(R.string.site_settings_footer, site),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 4.dp),
        )
    }
}

/** One flat card of rows, in the app's Material shapes and colors. */
/**
 * A group's fill: the sheet's own color with a little ink over it, so the
 * group stands off the sheet in dark mode as well as in light.
 */
@Composable
private fun groupColor(): Color =
    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f).compositeOver(LocalZenColors.current.sheet)

/** Rows draw on their group's fill, not a surface of their own. */
@Composable
private fun transparentRow() = ListItemDefaults.colors(containerColor = Color.Transparent)

@Composable
private fun SheetGroup(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = MaterialTheme.shapes.extraLarge
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = groupColor(),
    ) {
        // The rows' presses run edge to edge: the group clips them to its own
        // corner, so the first and last row never square off its rounded ends.
        Column(modifier = Modifier.clip(shape), content = content)
    }
}

@Composable
private fun MenuDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 56.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
    )
}

@Composable
private fun MenuRow(
    icon: ImageVector,
    title: String,
    onClick: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
) {
    ListItem(
        colors = transparentRow(),
modifier = Modifier.clickable(enabled = enabled, onClick = onClick),
        leadingContent = { Icon(imageVector = icon, contentDescription = null) },
        headlineContent = { Text(title) },
        trailingContent = trailing,
    )
}

@Composable
private fun chevron(): @Composable () -> Unit = {
    Icon(
        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
        contentDescription = null,
        modifier = Modifier.size(20.dp),
    )
}

@Composable
private fun Busy() {
    CircularProgressIndicator(
        modifier = Modifier.size(16.dp),
        strokeWidth = 2.dp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 12.dp, bottom = 6.dp),
    )
}

/** A row whose value opens a native dropdown with the alternatives. */
@Composable
private fun <T> ChoiceRow(
    icon: ImageVector,
    title: String,
    value: String,
    options: List<T>,
    optionTitle: @Composable (T) -> String,
    selected: T?,
    onSelect: (T) -> Unit,
    enabled: Boolean = true,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        MenuRow(
            icon = icon,
            title = title,
            enabled = enabled,
            trailing = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(value)
                    Icon(
                        imageVector = Icons.Outlined.ArrowDropDown,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                }
            },
            onClick = { expanded = true },
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(optionTitle(option)) },
                    onClick = {
                        expanded = false
                        onSelect(option)
                    },
                    trailingIcon = if (option == selected) {
                        { Icon(Icons.Outlined.Check, contentDescription = null) }
                    } else {
                        null
                    },
                )
            }
        }
    }
}

/** One of the menu's quick actions: icon over label, an equal share of the row. */
@Composable
private fun RowScope.MenuTile(
    icon: ImageVector,
    title: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier.weight(1f),
) {
    val shape = MaterialTheme.shapes.extraLarge
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .heightIn(min = MenuTileMinHeight)
            // The ripple follows the tile's own corner, not its rectangle.
            .clip(shape),
        shape = shape,
        color = groupColor(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                // A tile that cannot act yet (no page to pin) reads dimmed.
                .graphicsLayer { alpha = if (enabled) 1f else 0.38f }
                .padding(vertical = 12.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(22.dp))
            Spacer(Modifier.height(6.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * The Save tile: bookmarks and the custom essentials. It only saves: its icon
 * never shows whether the page is saved already, and a second tap on a saved
 * page shows where it is instead of removing it. With one thing to save to, a
 * tap saves; with both, a menu offers each.
 * Hidden when there is neither.
 */
@Composable
private fun RowScope.SaveTile(
    state: MiniBrowserViewModel.State,
    viewModel: MiniBrowserViewModel,
    canAddEssential: Boolean,
    isEssential: Boolean,
    essentialsFull: Boolean,
    onToggleEssential: () -> Unit,
) {
    val canBookmark = viewModel.canBookmark
    if (!canBookmark && !canAddEssential) return
    val hasPage = state.pageError == null &&
        (state.currentUrl.startsWith("http://") || state.currentUrl.startsWith("https://"))
    var menuOpen by remember { mutableStateOf(false) }
    // Inside the Box the Row's own scope is no longer the receiver.
    val row = this
    Box(Modifier.weight(1f)) {
        row.MenuTile(
            icon = Icons.Outlined.BookmarkBorder,
            title = stringResource(R.string.browser_save_short),
            enabled = hasPage && !(canBookmark && !canAddEssential && state.bookmarkBusy),
            onClick = {
                when {
                    canBookmark && canAddEssential -> menuOpen = true
                    canBookmark -> viewModel.addBookmark()
                    isEssential || !essentialsFull -> onToggleEssential()
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        ZenMenu(
            expanded = menuOpen,
            onDismissRequest = { menuOpen = false },
            positionProvider = rememberAnchoredMenuPositionProvider(),
        ) {
            ZenMenuGroup(index = 0, count = 1) {
                ZenMenuItem(
                    text = {
                        Text(stringResource(R.string.bookmark_add_to))
                    },
                    onClick = {
                        menuOpen = false
                        viewModel.addBookmark()
                    },
                    index = 0,
                    count = 2,
                    leadingIcon = { Icon(Icons.Outlined.BookmarkBorder, contentDescription = null) },
                    enabled = !state.bookmarkBusy,
                )
                ZenMenuItem(
                    text = {
                        Text(
                            stringResource(
                                if (isEssential) R.string.essentials_remove else R.string.essentials_add_page,
                            ),
                        )
                    },
                    onClick = {
                        menuOpen = false
                        onToggleEssential()
                    },
                    index = 1,
                    count = 2,
                    leadingIcon = {
                        Icon(
                            if (isEssential) Icons.Outlined.IndeterminateCheckBox else Icons.Outlined.AddBox,
                            contentDescription = null,
                        )
                    },
                    enabled = isEssential || !essentialsFull,
                )
            }
        }
    }
}

/**
 * The pin banner's twin for a bookmark: the filled bookmark, "Saved to
 * Bookmarks", and on the trailing side where it went, as a menu that moves it.
 * A row of the sheet, not a floating card: it sits under the tiles and the
 * sheet grows by it, as on iOS (`bookmarkSavedSection`).
 */
@Composable
private fun BookmarkSavedRow(
    state: MiniBrowserViewModel.State,
    viewModel: MiniBrowserViewModel,
) {
    val context = LocalContext.current
    // A full menu already runs off the screen: reveal the row it just grew by.
    val bringIntoView = remember { BringIntoViewRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        bringIntoView.bringIntoView()
    }
    SheetGroup(modifier = Modifier.bringIntoViewRequester(bringIntoView)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                // The pin row's own height, so the two rows read alike.
                .heightIn(min = 44.dp)
                .padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.Bookmark,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = stringResource(
                    R.string.bookmark_saved_banner,
                ),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                // The place wins the width: the label shrinks first.
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            BookmarkDestinationPicker(
                destination = state.bookmarkDestination,
                sources = state.bookmarkSources,
                trees = state.bookmarkTrees,
                onSelect = { destination ->
                    Haptics.perform(context, Haptics.Kind.SELECTION)
                    viewModel.changeBookmarkDestination(destination)
                },
                compact = true,
                enabled = !state.bookmarkBusy,
                onMenuWillOpen = viewModel::onBookmarkMenuWillOpen,
                onMenuDidDismiss = viewModel::onBookmarkMenuDidDismiss,
            )
        }
    }
}

/** Minus, the readout that resets, plus: the site's own zoom. */
@Composable
private fun ZoomStepper(
    zoom: Float,
    onZoomOut: () -> Unit,
    onZoomIn: () -> Unit,
    onReset: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        IconButton(onClick = onZoomOut, enabled = MiniBrowserZoom.canZoomOut(zoom)) {
            Icon(
                imageVector = Icons.Outlined.Remove,
                contentDescription = stringResource(R.string.browser_zoom_out),
            )
        }
        TextButton(
            onClick = onReset,
            enabled = MiniBrowserZoom.canReset(zoom),
        ) {
            Text(
                text = MiniBrowserZoom.percentLabel(zoom),
                style = MaterialTheme.typography.labelLarge,
                softWrap = false,
            )
        }
        IconButton(onClick = onZoomIn, enabled = MiniBrowserZoom.canZoomIn(zoom)) {
            Icon(
                imageVector = Icons.Outlined.Add,
                contentDescription = stringResource(R.string.browser_zoom_in),
            )
        }
    }
}

private fun choiceTitle(choice: SitePermissionChoice?): Int = when (choice) {
    SitePermissionChoice.ALLOW -> R.string.site_permission_allow
    SitePermissionChoice.BLOCK -> R.string.site_permission_block
    null -> R.string.site_permission_ask
}

private val SiteTranslationRule.title: Int
    get() = when (this) {
        SiteTranslationRule.DEFAULT -> R.string.browser_translate_site_default
        SiteTranslationRule.ALWAYS -> R.string.browser_translate_site_always
        SiteTranslationRule.NEVER -> R.string.browser_translate_site_never
    }

private val SitePermission.title: Int
    get() = when (this) {
        SitePermission.CAMERA -> R.string.site_permission_camera
        SitePermission.MICROPHONE -> R.string.site_permission_microphone
        SitePermission.LOCATION -> R.string.site_permission_location
    }

private val SitePermission.icon: ImageVector
    get() = when (this) {
        SitePermission.CAMERA -> Icons.Outlined.PhotoCamera
        SitePermission.MICROPHONE -> Icons.Outlined.Mic
        SitePermission.LOCATION -> Icons.Outlined.LocationOn
    }
