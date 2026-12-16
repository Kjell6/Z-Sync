package de.kjell.zencompanion.ui.sheets

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ExitToApp
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.kjell.zencompanion.R
import de.kjell.zencompanion.ui.components.appShortName
import de.kjell.zencompanion.data.BookmarksSource
import de.kjell.zencompanion.data.KeptPageLifetime
import de.kjell.zencompanion.data.EssentialsColumns
import de.kjell.zencompanion.data.BrowserControlsMode
import de.kjell.zencompanion.data.TabLayout
import de.kjell.zencompanion.data.ForceDarkSchedule
import de.kjell.zencompanion.data.LaunchDestination
import de.kjell.zencompanion.data.SaveKind
import de.kjell.zencompanion.data.SearchEngine
import de.kjell.zencompanion.data.SearchEngineValidation
import de.kjell.zencompanion.sync.ZenSpaces
import de.kjell.zencompanion.ui.PreferencesState
import de.kjell.zencompanion.ui.theme.LocalZenColors
import de.kjell.zencompanion.ui.theme.ZenListCardCorner
import de.kjell.zencompanion.ui.components.DefaultBrowser
import de.kjell.zencompanion.ui.components.rememberDefaultBrowserRequest
import de.kjell.zencompanion.ui.components.rememberIsDefaultBrowser
import de.kjell.zencompanion.ui.theme.ZenListGroup
import de.kjell.zencompanion.ui.theme.ZenSheetTopBar
import de.kjell.zencompanion.ui.theme.ZenListItem
import de.kjell.zencompanion.ui.theme.ZenListValue
import de.kjell.zencompanion.ui.theme.ZenMenu
import de.kjell.zencompanion.ui.theme.ZenMenuCheck
import de.kjell.zencompanion.ui.theme.ZenMenuGroup
import de.kjell.zencompanion.ui.theme.ZenSelectableMenuItem
import de.kjell.zencompanion.ui.theme.ZenSwitchListItem
import de.kjell.zencompanion.ui.theme.ZenType

/**
 * Settings rows that only make sense with a Mozilla account. Signed out they
 * are gone rather than disabled: they would have nothing to change.
 */
internal object AccountOnlySettings {
    /** Saves a shared link as pinned or normal: needs a space to save into. */
    fun showsSaveKind(signedIn: Boolean): Boolean = signedIn

    /** Essentials per row shapes the grid only an account fills. */
    fun showsEssentialsColumns(signedIn: Boolean): Boolean = signedIn

    /** The spaces open full screen: there are none signed out. */
    fun showsSpacesFullScreen(signedIn: Boolean): Boolean = signedIn
}

/**
 * Native Material 3 Settings Bottom Sheet.
 *
 * Rows are grouped (default browser, account, save kind, browser, layout,
 * feedback, about) and
 * change in place, except the Browser group: its three rows (Search, Pages &
 * tabs, Privacy & blocking) each open a sub-screen, so the browser's many
 * options stay one tap away without crowding the main sheet.
 *
 * @param onDone dismisses the whole sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(
    /** Signed out the account card offers sign-in instead of email and sign-out. */
    signedIn: Boolean,
    email: String?,
    isDemo: Boolean,
    preferences: PreferencesState,
    normalTabsCapability: ZenSpaces.NormalTabsCapability,
    /** The synced spaces, for the Essentials page's Zen preview and its containers. */
    snapshot: ZenSpaces.ZenSnapshot,
    onSignIn: () -> Unit,
    onSetSearchEngine: (SearchEngine) -> Unit,
    onAddSearchEngine: (String, String) -> SearchEngineValidation?,
    onDeleteSearchEngine: (String) -> Unit,
    onSetOpenSpaceLinksExternally: (Boolean) -> Unit,
    onClearWebsiteData: () -> Unit,
    onSetEssentialsColumns: (EssentialsColumns) -> Unit,
    onSetSaveKind: (SaveKind) -> Unit,
    onSetBookmarkSourceEnabled: (BookmarksSource, Boolean) -> Unit,
    onSetBookmarksZenToolbarOnly: (Boolean) -> Unit,
    onSetLaunchDestination: (LaunchDestination) -> Unit,
    onSetSpacesFullScreen: (Boolean) -> Unit,
    onSetPeekSpaceTabs: (Boolean) -> Unit,
    onSetKeptPageLifetime: (KeptPageLifetime) -> Unit,
    onSetForceDark: (Boolean) -> Unit,
    onSetForceDarkSchedule: (ForceDarkSchedule) -> Unit,
    onSetControlsMode: (BrowserControlsMode) -> Unit,
    onSetTabLayout: (TabLayout) -> Unit,
    onSetPageZoom: (Int) -> Unit,
    onSetRequestDesktopSite: (Boolean) -> Unit,
    onSetLinkPreviews: (Boolean) -> Unit,
    onSignOut: () -> Unit,
    onOpenOnboarding: () -> Unit,
    onDone: () -> Unit,
) {
    var showSignOutDialog by remember { mutableStateOf(false) }
    // Saved: a theme flip or a rotation recreates the activity, and the sheet
    // must come back on the page it was showing, not at its root.
    var page by rememberSaveable(stateSaver = SettingsPageSaver) {
        mutableStateOf(SettingsPage.MAIN)
    }
    // Kept here, not inside each page: a page leaves the composition when
    // another opens, and Back must find it where it was left.
    val scrollStates = SettingsPage.entries.associateWith { rememberScrollState() }

    if (showSignOutDialog) {
        AlertDialog(
            onDismissRequest = { showSignOutDialog = false },
            title = {
                Text(
                    text = stringResource(
                        if (isDemo) R.string.demo_exit else R.string.settings_sign_out_dialog_title,
                    ),
                    style = MaterialTheme.typography.headlineSmall,
                )
            },
            text = if (isDemo) {
                null
            } else {
                {
                    Text(
                        text = stringResource(R.string.settings_sign_out_dialog_message),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showSignOutDialog = false
                        onSignOut()
                    },
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(
                        text = stringResource(
                            if (isDemo) R.string.demo_exit else R.string.settings_sign_out_confirm,
                        ),
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showSignOutDialog = false }, shapes = ButtonDefaults.shapes()) {
                    Text(text = stringResource(R.string.common_cancel))
                }
            },
        )
    }

    ZenSheet(
        onDismiss = onDone,
        skipPartiallyExpanded = true,
        // The settings pages sit on the grouped fill; their cards are cells.
        containerColor = LocalZenColors.current.grouped,
    ) {
        // Inside the sheet's content: the modal sheet's dialog owns Back at the
        // window level, so a handler composed outside it never sees the press
        // and Back closed the whole sheet instead of returning to the parent.
        // On the root page the handler is off and the sheet's own dismiss runs.
        BackHandler(enabled = page != SettingsPage.MAIN) {
            page = page.parent
        }

        when (page) {
            SettingsPage.MAIN -> Unit
            SettingsPage.SEARCH -> {
                SettingsSubpage(
                    scrollState = scrollStates.getValue(page),
                    title = stringResource(R.string.settings_search_engine),
                    onBack = { page = page.parent },
                    onDone = onDone,
                ) {
                    SettingsSearchBody(
                        preferences = preferences,
                        onSetSearchEngine = onSetSearchEngine,
                        onDeleteSearchEngine = onDeleteSearchEngine,
                        onOpenAddSearchEngine = { page = SettingsPage.ADD_ENGINE },
                    )
                }
                return@ZenSheet
            }
            SettingsPage.ESSENTIALS, SettingsPage.ZEN_ESSENTIALS -> {
                SettingsSubpage(
                    scrollState = scrollStates.getValue(page),
                    title = stringResource(R.string.essentials_title),
                    onBack = { page = page.parent },
                    onDone = onDone,
                ) {
                    SettingsEssentialsBody(snapshot = snapshot, signedIn = signedIn)
                }
                return@ZenSheet
            }
            SettingsPage.BOOKMARKS -> {
                SettingsSubpage(
                    scrollState = scrollStates.getValue(page),
                    title = stringResource(R.string.settings_bookmarks),
                    onBack = { page = page.parent },
                    onDone = onDone,
                ) {
                    SettingsBookmarksBody(
                        preferences = preferences,
                        signedIn = signedIn || isDemo,
                        onSetEnabled = onSetBookmarkSourceEnabled,
                        onSetZenToolbarOnly = onSetBookmarksZenToolbarOnly,
                    )
                }
                return@ZenSheet
            }
            SettingsPage.TABS -> {
                SettingsSubpage(
                    scrollState = scrollStates.getValue(page),
                    title = stringResource(R.string.settings_tabs),
                    onBack = { page = page.parent },
                    onDone = onDone,
                ) {
                    SettingsTabsBody(
                        preferences = preferences,
                        onSetTabLayout = onSetTabLayout,
                        onSetKeptPageLifetime = onSetKeptPageLifetime,
                    )
                }
                return@ZenSheet
            }
            SettingsPage.GLOBAL -> {
                SettingsSubpage(
                    scrollState = scrollStates.getValue(page),
                    title = stringResource(R.string.settings_global_site_settings),
                    onBack = { page = page.parent },
                    onDone = onDone,
                ) {
                    SettingsGlobalBody(
                        preferences = preferences,
                        onClearWebsiteData = onClearWebsiteData,
                        onSetForceDark = onSetForceDark,
                        onSetForceDarkSchedule = onSetForceDarkSchedule,
                        onSetRequestDesktopSite = onSetRequestDesktopSite,
                        onSetPageZoom = onSetPageZoom,
                        onSetLinkPreviews = onSetLinkPreviews,
                    )
                }
                return@ZenSheet
            }
            SettingsPage.PRIVACY -> {
                SettingsSubpage(
                    scrollState = scrollStates.getValue(page),
                    title = stringResource(R.string.settings_privacy_blocking),
                    onBack = { page = page.parent },
                    onDone = onDone,
                ) {
                    SettingsPrivacyBody(onOpenRegionalFilters = { page = SettingsPage.REGIONAL_FILTERS })
                }
                return@ZenSheet
            }
            SettingsPage.REGIONAL_FILTERS -> {
                SettingsSubpage(
                    scrollState = scrollStates.getValue(page),
                    title = stringResource(R.string.blocking_regional),
                    onBack = { page = page.parent },
                    onDone = onDone,
                ) {
                    SettingsRegionalFiltersBody()
                }
                return@ZenSheet
            }
            SettingsPage.ADD_ENGINE -> {
                // On success the screen calls onBack, which leads to Search.
                SettingsAddSearchEngineScreen(
                    onSubmit = onAddSearchEngine,
                    onBack = { page = page.parent },
                    onDone = onDone,
                )
                return@ZenSheet
            }
            SettingsPage.ZEN_SYNC -> {
                SettingsSubpage(
                    scrollState = scrollStates.getValue(page),
                    title = stringResource(R.string.settings_zen_sync),
                    onBack = { page = page.parent },
                    onDone = onDone,
                ) {
                    SettingsZenSyncBody(
                        signedIn = signedIn,
                        email = email,
                        isDemo = isDemo,
                        preferences = preferences,
                        normalTabsCapability = normalTabsCapability,
                        onSignIn = onSignIn,
                        onSignOut = { showSignOutDialog = true },
                        onSetSaveKind = onSetSaveKind,
                        onSetBookmarkSourceEnabled = onSetBookmarkSourceEnabled,
                        onOpenEssentials = { page = SettingsPage.ZEN_ESSENTIALS },
                        onSetSpacesFullScreen = onSetSpacesFullScreen,
                        onSetPeekSpaceTabs = onSetPeekSpaceTabs,
                        onSetEssentialsColumns = onSetEssentialsColumns,
                        onSetOpenSpaceLinksExternally = onSetOpenSpaceLinksExternally,
                    )
                }
                return@ZenSheet
            }
            SettingsPage.LICENSES -> {
                SettingsSubpage(
                    scrollState = scrollStates.getValue(page),
                    title = stringResource(R.string.settings_licenses),
                    onBack = { page = page.parent },
                    onDone = onDone,
                ) {
                    SettingsLicensesBody()
                }
                return@ZenSheet
            }
        }

        Column(Modifier.settingsSheetPage()) {
            SettingsTopBar(
                title = stringResource(R.string.settings_title),
                onBack = null,
                onDone = onDone,
            )
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(scrollStates.getValue(SettingsPage.MAIN))
                .padding(horizontal = 16.dp)
                .padding(
                    top = SheetContentTopSpacing,
                    bottom = SheetContentBottomSpacing,
                ),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {

            SettingsDefaultBrowserCard()

            SettingsZenSyncEntry(onOpen = { page = SettingsPage.ZEN_SYNC })

            ZenListGroup(modifier = Modifier.fillMaxWidth()) {
                SettingsControlsPicker(
                    selected = preferences.controlsMode,
                    onSelect = onSetControlsMode,
                )

                SettingsLaunchDestinationRow(
                    launchDestination = preferences.launchDestination,
                    signedIn = signedIn,
                    onSetLaunchDestination = onSetLaunchDestination,
                )

                SettingsNavRow(
                    title = stringResource(R.string.settings_tabs),
                    icon = Icons.Outlined.BookmarkBorder,
                    onClick = { page = SettingsPage.TABS },
                )
            }

            SettingsSavedSection(
                onOpenEssentials = { page = SettingsPage.ESSENTIALS },
                onOpenBookmarks = { page = SettingsPage.BOOKMARKS },
            )

            SettingsBrowserSection(
                onOpenSearch = { page = SettingsPage.SEARCH },
                onOpenPrivacy = { page = SettingsPage.PRIVACY },
                onOpenGlobal = { page = SettingsPage.GLOBAL },
            )

            SettingsFeedbackSection()

            SettingsAboutSection(
                onOpenOnboarding = onOpenOnboarding,
                onOpenLicenses = { page = SettingsPage.LICENSES },
            )

            SettingsFooter()
        }
        }
    }
}

/**
 * The sheet's native top app bar: back on a sub-page, the title, and close.
 * Transparent on the sheet, with no insets of its own (the sheet has them).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsTopBar(
    title: String,
    onBack: (() -> Unit)?,
    onDone: () -> Unit,
) {
    ZenSheetTopBar(title = title, onClose = onDone, onBack = onBack)
}

/**
 * Email on the left, the destructive action as a compact icon button beside it.
 * Signed out, one row that starts the sign-in flow in their place.
 */
@Composable
private fun SettingsAccountCard(
    signedIn: Boolean,
    email: String?,
    isDemo: Boolean,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
) {
    if (!signedIn) {
        ZenListGroup(modifier = Modifier.fillMaxWidth()) {
            ZenListItem(
                headline = stringResource(R.string.home_sign_in),
                onClick = onSignIn,
                leadingContent = {
                    Icon(
                        imageVector = Icons.Outlined.Person,
                        contentDescription = null,
                    )
                },
                trailingContent = {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                        contentDescription = null,
                    )
                },
            )
        }
        return
    }

    // The button takes the card's height, whatever the card's lines make it.
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ZenListGroup(modifier = Modifier.weight(1f)) {
            ZenListItem(
                headline = if (isDemo) {
                    stringResource(R.string.demo_account_name)
                } else {
                    email.orEmpty()
                },
                supportingText = if (isDemo) {
                    stringResource(R.string.demo_account_caption)
                } else {
                    null
                },
                leadingContent = {
                    Icon(
                        imageVector = Icons.Outlined.Person,
                        contentDescription = null,
                    )
                },
            )
        }

        FilledTonalIconButton(
            onClick = onSignOut,
            // Same corner as the account card beside it.
            shapes = IconButtonDefaults.shapes(),
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
            ),
            modifier = Modifier
                .width(56.dp)
                .fillMaxHeight(),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.ExitToApp,
                contentDescription = stringResource(
                    if (isDemo) R.string.demo_exit else R.string.home_sign_out,
                ),
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

/**
 * The first group on the root: make Tara Browser the system's browser (see
 * [rememberDefaultBrowserRequest] for how a tap works across Android versions
 * and makers). Once Tara Browser is the default the group is gone, as if the
 * setting did not exist; it comes back if another browser takes the role.
 */
@Composable
private fun SettingsDefaultBrowserCard() {
    var isDefault by rememberIsDefaultBrowser()
    val context = LocalContext.current
    val request = rememberDefaultBrowserRequest(
        onChanged = { isDefault = DefaultBrowser.isDefault(context) },
    )
    if (isDefault) return
    ZenListGroup(modifier = Modifier.fillMaxWidth()) {
        ZenListItem(
            headline = stringResource(R.string.settings_set_default_browser),
            supportingText = stringResource(R.string.settings_default_browser_subtitle),
            onClick = request,
            leadingContent = {
                Icon(
                    imageVector = Icons.Outlined.Public,
                    contentDescription = null,
                )
            },
            trailingContent = {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                    contentDescription = null,
                )
            },
        )
    }
}

/**
 * Zen Sync on the root: one row into the account page, with the line that
 * explains what it syncs. Signed out the page adds the sign-in entry.
 */
@Composable
private fun SettingsZenSyncEntry(onOpen: () -> Unit) {
    ZenListGroup(modifier = Modifier.fillMaxWidth()) {
        ZenListItem(
            headline = stringResource(R.string.settings_zen_sync),
            supportingText = stringResource(R.string.settings_zen_sync_subtitle),
            onClick = onOpen,
            leadingContent = {
                Icon(
                    imageVector = Icons.Outlined.Person,
                    contentDescription = null,
                )
            },
            trailingContent = {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    contentDescription = null,
                )
            },
        )
    }
}

/**
 * The Zen Sync page: the account (or sign-in when signed out), the disclaimer
 * straight under it, then the sync and spaces choices that need an account.
 */
@Composable
private fun SettingsZenSyncBody(
    signedIn: Boolean,
    email: String?,
    isDemo: Boolean,
    preferences: PreferencesState,
    normalTabsCapability: ZenSpaces.NormalTabsCapability,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onSetSaveKind: (SaveKind) -> Unit,
    onSetBookmarkSourceEnabled: (BookmarksSource, Boolean) -> Unit,
    onOpenEssentials: () -> Unit,
    onSetSpacesFullScreen: (Boolean) -> Unit,
    onSetPeekSpaceTabs: (Boolean) -> Unit,
    onSetEssentialsColumns: (EssentialsColumns) -> Unit,
    onSetOpenSpaceLinksExternally: (Boolean) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SettingsAccountCard(
            signedIn = signedIn,
            email = email,
            isDemo = isDemo,
            onSignIn = onSignIn,
            onSignOut = onSignOut,
        )
        // The not-affiliated note as a segment of its own under the account,
        // so it reads as part of the page rather than as fine print.
        ZenListGroup(modifier = Modifier.padding(top = 2.dp)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics(mergeDescendants = true) {}
                    .padding(horizontal = 16.dp, vertical = 16.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(24.dp),
                )
                // One line on purpose: a touch smaller and heavier than body
                // text, and it shrinks a little rather than wrap.
                Text(
                    text = stringResource(R.string.affiliation_disclaimer, appShortName()),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    autoSize = TextAutoSize.StepBased(minFontSize = 11.sp, maxFontSize = 13.sp),
                )
            }
        }
    }

    if (AccountOnlySettings.showsSaveKind(signedIn) &&
        normalTabsCapability != ZenSpaces.NormalTabsCapability.ABSENT
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsSectionLabel(stringResource(R.string.settings_sync_section))
            SettingsSaveKindCard(
                saveKind = preferences.saveKind,
                normalTabsCapability = normalTabsCapability,
                onSetSaveKind = onSetSaveKind,
            )
        }
    }

    if (signedIn) {
        // The Bookmarks page's Zen switch, and the Essentials page one tap
        // away; Back from there returns here.
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsSectionLabel(stringResource(R.string.settings_from_zen_section))

            ZenListGroup {
                ZenSwitchListItem(
                    headline = stringResource(R.string.settings_bookmarks_zen),
                    supportingText = stringResource(R.string.settings_from_zen_bookmarks_subtitle),
                    icon = Icons.Outlined.BookmarkBorder,
                    checked = preferences.bookmarksZenEnabled,
                    onCheckedChange = { onSetBookmarkSourceEnabled(BookmarksSource.ZEN, it) },
                )
                SettingsNavRow(
                    title = stringResource(R.string.essentials_title),
                    icon = Icons.Outlined.GridView,
                    onClick = onOpenEssentials,
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsSectionLabel(stringResource(R.string.settings_spaces_section))

            ZenListGroup {
                ZenSwitchListItem(
                    headline = stringResource(R.string.settings_spaces_full_screen),
                    icon = Icons.Outlined.Fullscreen,
                    checked = preferences.spacesFullScreen,
                    onCheckedChange = onSetSpacesFullScreen,
                )
                ZenSwitchListItem(
                    headline = stringResource(R.string.settings_peek_space_tabs),
                    supportingText = stringResource(R.string.settings_peek_space_tabs_subtitle),
                    icon = Icons.Outlined.Layers,
                    checked = preferences.peekSpaceTabs,
                    onCheckedChange = onSetPeekSpaceTabs,
                )
                SettingsEssentialsColumnsRow(
                    preferences = preferences,
                    onSetEssentialsColumns = onSetEssentialsColumns,
                )
                ZenSwitchListItem(
                    headline = stringResource(R.string.settings_open_space_links_externally),
                    supportingText = stringResource(
                        R.string.settings_open_space_links_externally_subtitle,
                    ),
                    icon = Icons.AutoMirrored.Outlined.OpenInNew,
                    checked = preferences.openSpaceLinksExternally,
                    onCheckedChange = onSetOpenSpaceLinksExternally,
                )
            }
        }
    }
}


@Composable
private fun SettingsSaveKindCard(
    saveKind: SaveKind,
    normalTabsCapability: ZenSpaces.NormalTabsCapability,
    onSetSaveKind: (SaveKind) -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val displayed = if (normalTabsCapability == ZenSpaces.NormalTabsCapability.ENABLED) {
        saveKind
    } else {
        SaveKind.PINNED
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ZenListGroup {
            Box(modifier = Modifier.fillMaxWidth()) {
                ZenListItem(
                    headline = stringResource(R.string.settings_save_kind),
                    onClick = { menuExpanded = true },
                    leadingContent = {
                        Icon(
                            imageVector = Icons.Outlined.PushPin,
                            contentDescription = null,
                        )
                    },
                    trailingContent = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ZenListValue(stringResource(displayed.labelRes()))
                            Icon(
                                imageVector = Icons.Outlined.ArrowDropDown,
                                contentDescription = null,
                            )
                        }
                    },
                )

                // The value and its arrow sit at the row's end: the menu opens there.
                Box(modifier = Modifier.align(Alignment.BottomEnd)) {
                    ZenMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                    ) {
                        ZenMenuGroup(index = 0, count = 1) {
                            SaveKind.entries.forEachIndexed { index, kind ->
                                val enabled = kind != SaveKind.NORMAL ||
                                    normalTabsCapability == ZenSpaces.NormalTabsCapability.ENABLED
                                ZenSelectableMenuItem(
                                    selected = kind == displayed,
                                    onClick = {
                                        onSetSaveKind(kind)
                                        menuExpanded = false
                                    },
                                    text = { Text(stringResource(kind.labelRes())) },
                                    index = index,
                                    count = SaveKind.entries.size,
                                    enabled = enabled,
                                    selectedLeadingIcon = { ZenMenuCheck() },
                                )
                            }
                        }
                    }
                }
            }
        }

        if (normalTabsCapability == ZenSpaces.NormalTabsCapability.DISABLED) {
            Text(
                text = stringResource(R.string.settings_save_kind_normal_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }
}

/**
 * What the app opens on a cold start: a new search tab, the tab switcher, the
 * page that was on screen last, or the spaces. Its own card below the save
 * kind choice.
 */
@Composable
private fun SettingsLaunchDestinationRow(
    launchDestination: LaunchDestination,
    signedIn: Boolean,
    onSetLaunchDestination: (LaunchDestination) -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    // Spaces need an account: signed out the choice is the tab switcher.
    val displayed = if (!signedIn && launchDestination == LaunchDestination.SPACES) {
        LaunchDestination.TABS
    } else {
        launchDestination
    }
    val options = LaunchDestination.entries.filter { signedIn || it != LaunchDestination.SPACES }

    Box(modifier = Modifier.fillMaxWidth()) {
        ZenListItem(
            headline = stringResource(R.string.settings_launch_destination),
            onClick = { menuExpanded = true },
            leadingContent = {
                Icon(
                    imageVector = Icons.Outlined.Home,
                    contentDescription = null,
                )
            },
            trailingContent = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ZenListValue(stringResource(displayed.labelRes()))
                    Icon(
                        imageVector = Icons.Outlined.ArrowDropDown,
                        contentDescription = null,
                    )
                }
            },
        )

        // The value and its arrow sit at the row's end: the menu opens there.
        Box(modifier = Modifier.align(Alignment.BottomEnd)) {
            ZenMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
            ) {
                ZenMenuGroup(index = 0, count = 1) {
                    options.forEachIndexed { index, destination ->
                        ZenSelectableMenuItem(
                            selected = destination == displayed,
                            onClick = {
                                onSetLaunchDestination(destination)
                                menuExpanded = false
                            },
                            text = { Text(stringResource(destination.labelRes())) },
                            index = index,
                            count = options.size,
                            selectedLeadingIcon = { ZenMenuCheck() },
                        )
                    }
                }
            }
        }
    }
}

/** Which screen the sheet shows; [parent] is where Back leads. */
private enum class SettingsPage {
    MAIN, SEARCH, ESSENTIALS, BOOKMARKS, TABS, GLOBAL, PRIVACY, REGIONAL_FILTERS, ADD_ENGINE, ZEN_SYNC, LICENSES,

    /** The Essentials page opened from Zen Sync. */
    ZEN_ESSENTIALS;

    val parent: SettingsPage
        get() = when (this) {
            ADD_ENGINE -> SEARCH
            REGIONAL_FILTERS -> PRIVACY
            ZEN_ESSENTIALS -> ZEN_SYNC
            else -> MAIN
        }
}

/** The current route survives a configuration change as its name. */
private val SettingsPageSaver: Saver<SettingsPage, String> = Saver(
    save = { it.name },
    restore = { name -> SettingsPage.entries.firstOrNull { it.name == name } ?: SettingsPage.MAIN },
)

/**
 * The frame of a Browser sub-screen: back, title, done, then the page's own
 * groups in one scroll.
 */
@Composable
private fun SettingsSubpage(
    title: String,
    onBack: () -> Unit,
    onDone: () -> Unit,
    scrollState: ScrollState,
    content: @Composable () -> Unit,
) {
    Column(Modifier.settingsSheetPage()) {
        SettingsTopBar(title = title, onBack = onBack, onDone = onDone)
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(scrollState)
                .padding(horizontal = 16.dp)
                .padding(
                    top = SheetContentTopSpacing,
                    bottom = SheetContentBottomSpacing,
                ),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            content()
        }
    }
}

private fun SaveKind.labelRes(): Int = when (this) {
    SaveKind.PINNED -> R.string.settings_save_kind_pinned
    SaveKind.NORMAL -> R.string.settings_save_kind_normal
}

private fun LaunchDestination.labelRes(): Int = when (this) {
    LaunchDestination.SEARCH -> R.string.settings_launch_destination_search
    LaunchDestination.TABS -> R.string.settings_launch_destination_tabs
    LaunchDestination.LAST_TAB -> R.string.settings_launch_destination_last_tab
    LaunchDestination.SPACES -> R.string.settings_launch_destination_spaces
}
