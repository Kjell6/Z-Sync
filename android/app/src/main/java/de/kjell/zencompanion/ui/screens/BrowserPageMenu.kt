package de.kjell.zencompanion.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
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
import androidx.compose.material.icons.outlined.GppMaybe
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import de.kjell.zencompanion.ui.sheets.title
import de.kjell.zencompanion.ui.theme.LocalZenColors
import de.kjell.zencompanion.ui.theme.ZenListGroup
import de.kjell.zencompanion.ui.theme.ZenListItem
import de.kjell.zencompanion.ui.theme.ZenListSectionLabel
import de.kjell.zencompanion.ui.theme.ZenSwitchListItem
import de.kjell.zencompanion.ui.theme.ZenTile
import de.kjell.zencompanion.ui.theme.ZenTileRow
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
import de.kjell.zencompanion.data.certificateHostKey
import de.kjell.zencompanion.ui.browser.MiniBrowserViewModel
import de.kjell.zencompanion.ui.browser.MiniBrowserZoom
import de.kjell.zencompanion.ui.browser.translation.PageTranslationState
import de.kjell.zencompanion.ui.sheets.ZenSheet
import de.kjell.zencompanion.ui.theme.ZenMenu
import de.kjell.zencompanion.ui.theme.ZenMenuGroup
import de.kjell.zencompanion.ui.theme.ZenMenuItem
import de.kjell.zencompanion.ui.theme.rememberAnchoredMenuPositionProvider
import de.kjell.zencompanion.ui.theme.ZenLayout

/** How long Site Settings takes to push in or out, and the sheet to follow. */
private const val MenuPushMs = 280

private val MenuGroupGap = 16.dp

/** The two categories Site Settings' one "Block ads and trackers" switch drives. */
private val AdsAndTrackers = listOf(BlockCategory.ADS, BlockCategory.TRACKERS)

/**
 * The page menu: a Material 3 sheet that slides up out of the browser's bar
 * and rests on it. The bar's own buttons stay below, unchanged and usable; the
 * page above is dimmed (see the screen). Drag the handle down, tap the page or
 * press Back to close it. Site Settings pushes in from the side and the sheet
 * grows or shrinks to it.
 */
@OptIn(ExperimentalMaterial3Api::class)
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
    /**
     * Minimal mode: the hidden upper row's address and navigation, last and
     * nearest the dock.
     */
    addressRow: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val dismissDistance = with(density) { 96.dp.toPx() }
    val showsSiteSettings = state.menuSiteSettings && host != null
    Surface(
        shape = MaterialTheme.shapes.extraLarge.copy(
            bottomStart = CornerSize(0.dp),
            bottomEnd = CornerSize(0.dp),
        ),
        color = LocalZenColors.current.grouped,
        modifier = modifier
            .widthIn(max = BottomSheetDefaults.SheetMaxWidth)
            .fillMaxWidth()
            .graphicsLayer { translationY = dragOffset }
            .draggable(
                orientation = Orientation.Vertical,
                state = rememberDraggableState { delta ->
                    dragOffset = (dragOffset + delta).coerceAtLeast(0f)
                },
                onDragStopped = {
                    if (dragOffset > dismissDistance) onDismiss() else dragOffset = 0f
                },
            ),
    ) {
        Column {
            BottomSheetDefaults.DragHandle(Modifier.align(Alignment.CenterHorizontally))
            AnimatedContent(
                targetState = showsSiteSettings,
                transitionSpec = {
                    // Forward pushes in from the end, back returns from the start.
                    val dir = if (targetState) 1 else -1
                    (slideInHorizontally(tween(MenuPushMs)) { it * dir } + fadeIn(tween(MenuPushMs)))
                        .togetherWith(
                            slideOutHorizontally(tween(MenuPushMs)) { -it * dir / 3 } +
                                fadeOut(tween(MenuPushMs / 2)),
                        )
                        .using(SizeTransform(clip = true) { _, _ -> tween(MenuPushMs) })
                },
                contentAlignment = Alignment.BottomCenter,
                label = "menuPage",
            ) { siteSettings ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                ) {
                    if (siteSettings && host != null) {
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
                            addressRow = addressRow,
                        )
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
    addressRow: (@Composable () -> Unit)?,
) {
    // Opening the menu re-reads the active source: the setting, or the Zen
    // tree, may have changed since the page loaded.
    LaunchedEffect(Unit) { viewModel.refreshBookmarkState() }
    Column(verticalArrangement = Arrangement.spacedBy(MenuGroupGap)) {
        // Destinations: the lists the sheet and its pages open.
        ZenListGroup {
            MenuRow(
                icon = Icons.Outlined.Download,
                title = stringResource(R.string.downloads_title),
                trailing = chevron(),
                onClick = {
                    onDismiss()
                    onOpenDownloads()
                },
            )
            MenuRow(
                icon = Icons.Outlined.Tune,
                title = stringResource(R.string.browser_site_settings),
                trailing = chevron(),
                enabled = canOpenSiteSettings,
                onClick = onOpenSiteSettings,
            )
        }

        if (canSendToDevice) {
            ZenListGroup {
                MenuRow(
                    icon = Icons.Outlined.Devices,
                    title = stringResource(R.string.send_tab_title),
                    trailing = chevron(),
                    onClick = onSendToDevice,
                )
            }
        }

        // The page's tools.
        ZenListGroup {
            MenuRow(
                icon = if (state.copyConfirmed) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                title = stringResource(
                    if (state.copyConfirmed) R.string.browser_copied else R.string.browser_copy_link,
                ),
                onClick = onCopyLink,
            )
            ZenSwitchListItem(
                headline = stringResource(R.string.browser_desktop_site),
                checked = state.requestsDesktopSite,
                onCheckedChange = { viewModel.toggleDesktopSite() },
                icon = Icons.Outlined.DesktopWindows,
            )
            ZenListItem(
                headline = stringResource(R.string.browser_page_zoom),
                leadingContent = { Icon(Icons.Outlined.FormatSize, contentDescription = null) },
                trailingContent = {
                    ZoomStepper(
                        zoom = state.pageZoom,
                        onZoomIn = viewModel::zoomIn,
                        onZoomOut = viewModel::zoomOut,
                        onReset = viewModel::resetPageZoom,
                    )
                },
            )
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

        // The quick actions: one connected row of equal tiles. Left to right:
        // Find, Share, Save, Pin.
        val saveTile = rememberSaveTile(
            state = state,
            viewModel = viewModel,
            canAddEssential = canAddEssential,
            isEssential = isEssential,
            essentialsFull = essentialsFull,
            onToggleEssential = onToggleEssential,
        )
        val tiles = buildList {
            add(ZenTile(Icons.Outlined.Search, stringResource(R.string.browser_find_short), onFind))
            add(ZenTile(Icons.Outlined.Share, stringResource(R.string.browser_share), onShare))
            saveTile?.let(::add)
            if (pinAvailable) {
                val effectiveKind = if (viewModel.allowsNormalTabs) state.saveKind else SaveKind.PINNED
                add(
                    ZenTile(
                        icon = Icons.Outlined.PushPin,
                        label = stringResource(
                            if (effectiveKind == SaveKind.NORMAL) R.string.browser_save_short else R.string.browser_pin_short,
                        ),
                        onClick = onPin,
                        enabled = canPin,
                    ),
                )
            }
        }
        ZenTileRow(tiles)

        addressRow?.invoke()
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
    // A certificate the reader went past, collected so taking it back hides
    // the row while the sheet is open.
    val certificates by permissions.certificateExceptions.collectAsState()
    val certificateTrusted = certificateHostKey(host) in certificates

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

        ZenListGroup {
            ZenSwitchListItem(
                headline = stringResource(R.string.site_settings_block_ads_trackers),
                checked = blockingOn,
                onCheckedChange = onAdsTrackersChange,
                enabled = blockingEnabled,
                icon = Icons.Outlined.Shield,
                supportingText = when {
                    !blockingEnabled -> stringResource(R.string.blocking_off_in_settings)
                    blockedCount > 0 -> stringResource(R.string.site_settings_blocked, blockedCount)
                    else -> null
                },
            )
            ChoiceRow(
                icon = Icons.Outlined.Cookie,
                title = stringResource(R.string.browser_cookie_banners),
                value = stringResource(
                    when {
                        !cookieBannersEnabled -> R.string.blocking_off_in_settings
                        cookieBannersOn -> settings.cookieBannerMode.title
                        else -> R.string.browser_cookie_mode_off
                    },
                ),
                enabled = cookieBannersEnabled,
                options = listOf(true, false),
                optionTitle = {
                    stringResource(
                        if (it) settings.cookieBannerMode.title else R.string.browser_cookie_mode_off,
                    )
                },
                selected = cookieBannersOn,
                onSelect = onCookieBannersChange,
            )
        }

        // This Site: the page's own translation rule, kept out of the menu.
        if (showsTranslation) {
            Column {
                ZenListSectionLabel(stringResource(R.string.site_settings_this_site))
                ZenListGroup {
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
                ZenListSectionLabel(stringResource(R.string.site_settings_permissions))
                ZenListGroup {
                    askedKinds.forEachIndexed { index, kind ->
                        // A remembered dropdown stays with its kind when the
                        // list gains a row while the sheet is open.
                        key(host, kind) {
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

        // The certificate exception the reader gave this site, and the way
        // back: the next visit stops at the error again.
        if (certificateTrusted) {
            Column {
                ZenListSectionLabel(stringResource(R.string.site_settings_security))
                ZenListGroup {
                    MenuRow(
                        icon = Icons.Outlined.GppMaybe,
                        title = stringResource(R.string.site_settings_certificate_exception),
                        trailing = { Text(stringResource(R.string.site_settings_certificate_forget)) },
                        onClick = { permissions.forgetCertificate(host) },
                    )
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

@Composable
private fun MenuRow(
    icon: ImageVector,
    title: String,
    onClick: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
) {
    ZenListItem(
        headline = title,
        onClick = onClick,
        enabled = enabled,
        leadingContent = { Icon(imageVector = icon, contentDescription = null) },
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

/**
 * The Save tile: bookmarks and the custom essentials. It only saves: its icon
 * never shows whether the page is saved already, and tapping it on a saved
 * page opens the sheet at the place the page is already in instead of
 * removing it. With both things to save to, a menu offers each.
 * Null when there is neither.
 */
@Composable
private fun rememberSaveTile(
    state: MiniBrowserViewModel.State,
    viewModel: MiniBrowserViewModel,
    canAddEssential: Boolean,
    isEssential: Boolean,
    essentialsFull: Boolean,
    onToggleEssential: () -> Unit,
): ZenTile? {
    val canBookmark = viewModel.canBookmark
    var menuOpen by remember { mutableStateOf(false) }
    if (!canBookmark && !canAddEssential) return null
    val hasPage = state.pageError == null &&
        (state.currentUrl.startsWith("http://") || state.currentUrl.startsWith("https://"))
    // The save sheet replaces the menu; the browser screen hosts it.
    val openSheet = { viewModel.beginBookmark() }
    val addTo = stringResource(R.string.bookmark_add_to)
    val essentialLabel = stringResource(
        if (isEssential) R.string.essentials_remove else R.string.essentials_add_page,
    )
    return ZenTile(
        icon = Icons.Outlined.BookmarkBorder,
        label = stringResource(R.string.browser_save_short),
        enabled = hasPage && !(canBookmark && !canAddEssential && state.bookmarkBusy),
        onClick = {
            when {
                canBookmark && canAddEssential -> menuOpen = true
                canBookmark -> openSheet()
                isEssential || !essentialsFull -> onToggleEssential()
            }
        },
        anchored = {
            ZenMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
                positionProvider = rememberAnchoredMenuPositionProvider(),
            ) {
                ZenMenuGroup(index = 0, count = 1) {
                    ZenMenuItem(
                        text = { Text(addTo) },
                        onClick = {
                            menuOpen = false
                            openSheet()
                        },
                        index = 0,
                        count = 2,
                        leadingIcon = { Icon(Icons.Outlined.BookmarkBorder, contentDescription = null) },
                        enabled = !state.bookmarkBusy,
                    )
                    ZenMenuItem(
                        text = { Text(essentialLabel) },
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
        },
    )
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
