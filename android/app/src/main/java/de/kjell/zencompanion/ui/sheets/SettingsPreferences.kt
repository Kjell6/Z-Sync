package de.kjell.zencompanion.ui.sheets

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.webkit.WebViewFeature
import com.google.mlkit.nl.translate.TranslateLanguage
import de.kjell.zencompanion.R
import de.kjell.zencompanion.data.BrowserSettings
import de.kjell.zencompanion.data.BookmarksSource
import de.kjell.zencompanion.data.BrowserControlsMode
import de.kjell.zencompanion.data.EssentialsColumns
import de.kjell.zencompanion.data.ForceDarkSchedule
import de.kjell.zencompanion.data.KeptPageLifetime
import de.kjell.zencompanion.data.SearchEngine
import de.kjell.zencompanion.data.SearchEngines
import de.kjell.zencompanion.data.TabLayout
import de.kjell.zencompanion.data.TranslationSettings
import de.kjell.zencompanion.ui.PreferencesState
import de.kjell.zencompanion.ui.browser.BrowserDefaults
import de.kjell.zencompanion.ui.browser.translation.translationLanguageEnglishName
import de.kjell.zencompanion.ui.browser.translation.translationLanguageName
import de.kjell.zencompanion.ui.components.DefaultBrowser
import de.kjell.zencompanion.ui.components.rememberIsDefaultBrowser
import de.kjell.zencompanion.ui.theme.LocalZenColors
import de.kjell.zencompanion.ui.theme.ZenListGroup
import de.kjell.zencompanion.ui.theme.ZenListItem
import de.kjell.zencompanion.ui.theme.ZenListValue
import de.kjell.zencompanion.ui.theme.ZenMenu
import de.kjell.zencompanion.ui.theme.ZenMenuCheck
import de.kjell.zencompanion.ui.theme.ZenMenuGroup
import de.kjell.zencompanion.ui.theme.ZenSelectableMenuItem
import de.kjell.zencompanion.ui.theme.ZenSwitchListItem
import de.kjell.zencompanion.ui.theme.rememberAnchoredMenuPositionProvider
import de.kjell.zencompanion.ui.theme.ZenType

/** Small label above a card: 13.5 semibold rounded, iOS `SettingsSection`. */
@Composable
internal fun SettingsSectionLabel(text: String) {
    Text(
        text = text,
        style = ZenType.rounded(13.5f, FontWeight.SemiBold),
        color = LocalZenColors.current.ink.copy(alpha = 0.62f),
        modifier = Modifier.padding(start = 4.dp),
    )
}

/**
 * "Browsing": rows that each open their own sub-screen. No values on the
 * right: the choices are made on the page, not previewed here.
 */
@Composable
internal fun SettingsBrowserSection(
    onOpenSearch: () -> Unit,
    onOpenEssentials: () -> Unit,
    onOpenPrivacy: () -> Unit,
    onOpenGlobal: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsSectionLabel(stringResource(R.string.settings_browsing_section))

        ZenListGroup {
            SettingsNavRow(
                title = stringResource(R.string.settings_privacy_blocking),
                icon = Icons.Outlined.Shield,
                onClick = onOpenPrivacy,
            )
            SettingsNavRow(
                title = stringResource(R.string.settings_search_engine),
                icon = Icons.Outlined.Search,
                onClick = onOpenSearch,
            )
            SettingsNavRow(
                title = stringResource(R.string.essentials_title),
                icon = Icons.Outlined.GridView,
                onClick = onOpenEssentials,
            )
            SettingsNavRow(
                title = stringResource(R.string.settings_global_site_settings),
                icon = Icons.Outlined.Public,
                onClick = onOpenGlobal,
            )
        }
    }
}

/**
 * The Translation sub-screen: the language pages are translated into, and
 * whether a page is translated as soon as it loads. Both live in
 * [TranslationSettings] and are read when a page next needs them.
 */
@Composable
internal fun SettingsTranslationBody() {
    val context = LocalContext.current
    var language by remember { mutableStateOf(TranslationSettings.targetLanguage(context)) }
    var auto by remember { mutableStateOf(TranslationSettings.autoEnabled(context)) }
    var choosingLanguage by remember { mutableStateOf(false) }
    // The phone's own language, read observably so a locale change recomposes.
    val phoneLanguage = LocalConfiguration.current.locales[0].language
    // Every model ML Kit has, named the same way on every phone.
    val languages = remember {
        TranslateLanguage.getAllLanguages().sortedBy(::translationLanguageEnglishName)
    }

    ZenListGroup {
        Box(modifier = Modifier.fillMaxWidth()) {
            SettingsMenuRow(
                title = stringResource(R.string.settings_translation_target),
                value = if (language.isEmpty()) {
                    stringResource(
                        R.string.settings_translation_phone_language,
                        translationLanguageName(phoneLanguage),
                    )
                } else {
                    translationLanguageName(language)
                },
                icon = Icons.Outlined.Translate,
                onClick = { choosingLanguage = true },
            )
            Box(modifier = Modifier.align(Alignment.BottomEnd)) {
                ZenMenu(
                    expanded = choosingLanguage,
                    onDismissRequest = { choosingLanguage = false },
                ) {
                    ZenMenuGroup(index = 0, count = 1) {
                        // Empty is the phone's own language, always first.
                        ZenSelectableMenuItem(
                            selected = language.isEmpty(),
                            onClick = {
                                choosingLanguage = false
                                language = ""
                                TranslationSettings.setTargetLanguage(context, "")
                            },
                            text = {
                                Text(
                                    stringResource(
                                        R.string.settings_translation_phone_language,
                                        translationLanguageName(phoneLanguage),
                                    ),
                                )
                            },
                            index = 0,
                            count = languages.size + 1,
                            selectedLeadingIcon = { ZenMenuCheck() },
                        )
                        languages.forEachIndexed { index, code ->
                            ZenSelectableMenuItem(
                                selected = language == code,
                                onClick = {
                                    choosingLanguage = false
                                    language = code
                                    TranslationSettings.setTargetLanguage(context, code)
                                },
                                text = { Text(translationLanguageEnglishName(code)) },
                                index = index + 1,
                                count = languages.size + 1,
                                selectedLeadingIcon = { ZenMenuCheck() },
                            )
                        }
                    }
                }
            }
        }

        ZenSwitchListItem(
            headline = stringResource(R.string.settings_translation_auto),
            icon = Icons.Outlined.Translate,
            checked = auto,
            onCheckedChange = { wanted ->
                auto = wanted
                TranslationSettings.setAutoEnabled(context, wanted)
            },
        )
    }

    Text(
        text = stringResource(R.string.settings_translation_footer),
        style = ZenType.rounded(13, FontWeight.Normal),
        color = LocalZenColors.current.ink.copy(alpha = 0.6f),
        modifier = Modifier.padding(start = 4.dp),
    )
}

/**
 * The Search sub-screen: every engine in one list (custom ones with a delete
 * button) and adding a new one.
 */
@Composable
internal fun SettingsSearchBody(
    preferences: PreferencesState,
    onSetSearchEngine: (SearchEngine) -> Unit,
    onDeleteSearchEngine: (String) -> Unit,
    onOpenAddSearchEngine: () -> Unit,
) {
    val customIds = preferences.customSearchEngines.map { it.id }.toSet()
    val engines = SearchEngines.builtIn + preferences.customSearchEngines

    // No heading: the page's own title already says "Search Engine".
    ZenListGroup {
        engines.forEach { engine ->
            val isSelected = engine.id == preferences.searchEngine.id
            ZenListItem(
                headline = engine.displayName,
                onClick = { onSetSearchEngine(engine) },
                modifier = Modifier.semantics { selected = isSelected },
                leadingContent = {
                    Box(modifier = Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Outlined.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                },
                trailingContent = if (engine.id in customIds) {
                    {
                        IconButton(
                            onClick = { onDeleteSearchEngine(engine.id) },
                            shapes = IconButtonDefaults.shapes(),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Delete,
                                contentDescription = stringResource(R.string.settings_search_engine_delete),
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                } else {
                    null
                },
            )
        }

        ZenListItem(
            headline = stringResource(R.string.settings_search_engine_add_action),
            onClick = onOpenAddSearchEngine,
            leadingContent = {
                Icon(
                    imageVector = Icons.Outlined.Add,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
            },
        )
    }
}

/** Tabs: how the switcher lays tabs out, and how long unused pages stay. */
@Composable
internal fun SettingsTabsBody(
    preferences: PreferencesState,
    onSetTabLayout: (TabLayout) -> Unit,
    onSetKeptPageLifetime: (KeptPageLifetime) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsSectionLabel(stringResource(R.string.settings_layout_section))

            ZenListGroup {
                ZenListItem(
                    headline = stringResource(R.string.settings_tab_layout),
                    supportingText = stringResource(R.string.settings_tab_layout_subtitle),
                    leadingContent = {
                        Icon(
                            imageVector = Icons.Outlined.ViewAgenda,
                            contentDescription = null,
                            modifier = Modifier.size(22.dp),
                        )
                    },
                )
                SettingsTabLayoutPicker(
                    selected = preferences.tabLayout,
                    onSelect = onSetTabLayout,
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsSectionLabel(stringResource(R.string.settings_archive_section))

            ZenListGroup {
                SettingsKeptLifetimeRow(
                    lifetime = preferences.keptPageLifetime,
                    onSetKeptPageLifetime = onSetKeptPageLifetime,
                )
            }
        }
    }
}

/**
 * Global site settings: the display, translation, link and website-data
 * choices that apply to every site.
 */
@Composable
internal fun SettingsGlobalBody(
    preferences: PreferencesState,
    onClearWebsiteData: () -> Unit,
    onSetForceDark: (Boolean) -> Unit,
    onSetForceDarkSchedule: (ForceDarkSchedule) -> Unit,
    onSetRequestDesktopSite: (Boolean) -> Unit,
    onSetPageZoom: (Int) -> Unit,
    onSetLinkPreviews: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    var confirmClearData by remember { mutableStateOf(false) }
    // A WebView that cannot hear the page script has nothing to translate.
    val canTranslate = remember {
        WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
    }
    if (confirmClearData) {
        AlertDialog(
            onDismissRequest = { confirmClearData = false },
            title = { Text(stringResource(R.string.settings_clear_website_data)) },
            text = { Text(stringResource(R.string.settings_clear_website_data_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClearData = false
                        onClearWebsiteData()
                    },
                    shapes = ButtonDefaults.shapes(),
                ) { Text(stringResource(R.string.settings_clear_website_data)) }
            },
            dismissButton = {
                TextButton(
                    onClick = { confirmClearData = false },
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    // Asked in the role dialog or in the Settings app, so the rows update as
    // soon as the screen comes back.
    var isDefaultBrowser by rememberIsDefaultBrowser()
    val browserRoleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        // The system granted or kept the role; read it back once it is gone.
        isDefaultBrowser = DefaultBrowser.isDefault(context)
    }

    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsSectionLabel(stringResource(R.string.settings_display_section))

            ZenListGroup {
                ZenSwitchListItem(
                    headline = stringResource(R.string.settings_force_dark),
                    supportingText = stringResource(R.string.settings_force_dark_subtitle),
                    icon = Icons.Outlined.DarkMode,
                    checked = preferences.forceDark,
                    onCheckedChange = onSetForceDark,
                )

                // The schedule only means something while the forcing is on.
                if (preferences.forceDark) {
                    SettingsForceDarkScheduleRow(
                        schedule = preferences.forceDarkSchedule,
                        onSetForceDarkSchedule = onSetForceDarkSchedule,
                    )
                }

                ZenSwitchListItem(
                    headline = stringResource(R.string.settings_request_desktop_site),
                    supportingText = stringResource(R.string.settings_request_desktop_site_subtitle),
                    icon = Icons.Outlined.DesktopWindows,
                    checked = preferences.requestDesktopSite,
                    onCheckedChange = onSetRequestDesktopSite,
                )

                SettingsPageZoomRow(
                    zoom = preferences.pageZoom,
                    onSetPageZoom = onSetPageZoom,
                )
            }
        }

        // Offered only where the page script can be heard; elsewhere the rows
        // would name a thing no page can do.
        if (canTranslate) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingsSectionLabel(stringResource(R.string.settings_translation))
                SettingsTranslationBody()
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsSectionLabel(stringResource(R.string.settings_links_section))

            ZenListGroup {
                // Read and written straight away: the browser asks it on every tap.
                var askBeforeApps by remember {
                    mutableStateOf(BrowserSettings.askBeforeOpeningApps(context))
                }
                ZenSwitchListItem(
                    headline = stringResource(R.string.settings_ask_before_apps),
                    supportingText = stringResource(R.string.settings_ask_before_apps_subtitle),
                    icon = Icons.Outlined.Apps,
                    checked = askBeforeApps,
                    onCheckedChange = {
                        askBeforeApps = it
                        BrowserSettings.setAskBeforeOpeningApps(context, it)
                    },
                )

                ZenSwitchListItem(
                    headline = stringResource(R.string.settings_link_previews),
                    supportingText = stringResource(R.string.settings_link_previews_subtitle),
                    icon = Icons.Outlined.Visibility,
                    checked = preferences.linkPreviews,
                    onCheckedChange = onSetLinkPreviews,
                )

                DefaultBrowserRow(
                    isDefault = isDefaultBrowser,
                    onRequestDefault = {
                        browserRoleLauncher.launch(DefaultBrowser.requestIntent(context))
                    },
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsSectionLabel(stringResource(R.string.settings_website_data_section))

            ZenListGroup {
                SettingsActionRow(
                    title = stringResource(R.string.settings_clear_website_data),
                    icon = Icons.Outlined.DeleteOutline,
                    onClick = { confirmClearData = true },
                )
            }
        }
    }
}

/** "When" the forced dark mode applies: always, or only on a dark device. */
@Composable
private fun SettingsForceDarkScheduleRow(
    schedule: ForceDarkSchedule,
    onSetForceDarkSchedule: (ForceDarkSchedule) -> Unit,
) {
    var scheduleExpanded by remember { mutableStateOf(false) }
    Box(modifier = Modifier.fillMaxWidth()) {
        SettingsMenuRow(
            title = stringResource(R.string.settings_force_dark_when),
            value = schedule.label(),
            icon = Icons.Outlined.Contrast,
            onClick = { scheduleExpanded = true },
        )
        Box(modifier = Modifier.align(Alignment.BottomEnd)) {
            ZenMenu(
                expanded = scheduleExpanded,
                onDismissRequest = { scheduleExpanded = false },
            ) {
                val options = ForceDarkSchedule.entries
                ZenMenuGroup(index = 0, count = 1) {
                    options.forEachIndexed { index, option ->
                        ZenSelectableMenuItem(
                            selected = option == schedule,
                            onClick = {
                                onSetForceDarkSchedule(option)
                                scheduleExpanded = false
                            },
                            text = { Text(option.label()) },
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

/** The global page zoom in percent, picked from the fixed steps. */
@Composable
private fun SettingsPageZoomRow(
    zoom: Int,
    onSetPageZoom: (Int) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val options = BrowserDefaults.zoomLevels
    // Its nine steps make it taller than the space under the row: it needs a
    // provider that keeps it at the row instead of centring it on the screen.
    val positionProvider = rememberAnchoredMenuPositionProvider()
    Box(
        modifier = Modifier
            .fillMaxWidth()
    ) {
        SettingsMenuRow(
            title = stringResource(R.string.settings_page_zoom),
            value = stringResource(R.string.settings_page_zoom_value, zoom),
            icon = Icons.Outlined.ZoomIn,
            onClick = { expanded = true },
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
        ) {
            ZenMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                positionProvider = positionProvider,
            ) {
                ZenMenuGroup(index = 0, count = 1) {
                    options.forEachIndexed { index, option ->
                        ZenSelectableMenuItem(
                            selected = option == zoom,
                            onClick = {
                                onSetPageZoom(option)
                                expanded = false
                            },
                            text = { Text(stringResource(R.string.settings_page_zoom_value, option)) },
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

/** How long an unused page stays open, chosen from the lifetime options. */
@Composable
private fun SettingsKeptLifetimeRow(
    lifetime: KeptPageLifetime,
    onSetKeptPageLifetime: (KeptPageLifetime) -> Unit,
) {
    var lifetimeExpanded by remember { mutableStateOf(false) }
    Box(modifier = Modifier.fillMaxWidth()) {
        SettingsMenuRow(
            title = stringResource(R.string.settings_archive_inactive),
            value = lifetime.label(),
            icon = Icons.Outlined.Schedule,
            onClick = { lifetimeExpanded = true },
        )
        Box(modifier = Modifier.align(Alignment.BottomEnd)) {
            ZenMenu(
                expanded = lifetimeExpanded,
                onDismissRequest = { lifetimeExpanded = false },
            ) {
                val options = KeptPageLifetime.entries
                ZenMenuGroup(index = 0, count = 1) {
                    options.forEachIndexed { index, option ->
                        ZenSelectableMenuItem(
                            selected = option == lifetime,
                            onClick = {
                                onSetKeptPageLifetime(option)
                                lifetimeExpanded = false
                            },
                            text = { Text(option.label()) },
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

/**
 * The Privacy & blocking sub-screen: the blocking switches for every site.
 * Website data lives on Global site settings.
 */
@Composable
internal fun SettingsPrivacyBody() {
    SettingsContentBlockingBody()
}

/** Row that opens a sub-screen: icon, title, chevron. */
@Composable
internal fun SettingsNavRow(
    title: String,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    ZenListItem(
        headline = title,
        onClick = onClick,
        leadingContent = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
            )
        },
        trailingContent = {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
        },
    )
}

/** "Essentials per row": adaptive, or a fixed 1-5; a row inside a group. */
@Composable
internal fun SettingsEssentialsColumnsRow(
    preferences: PreferencesState,
    onSetEssentialsColumns: (EssentialsColumns) -> Unit,
) {
    var columnsExpanded by remember { mutableStateOf(false) }
    val columns = preferences.essentialsColumns

    Box(modifier = Modifier.fillMaxWidth()) {
        SettingsMenuRow(
            title = stringResource(R.string.settings_essentials_columns),
            value = columns.label(),
            icon = Icons.Outlined.GridView,
            onClick = { columnsExpanded = true },
        )
        Box(modifier = Modifier.align(Alignment.BottomEnd)) {
            ZenMenu(
                expanded = columnsExpanded,
                onDismissRequest = { columnsExpanded = false },
            ) {
                val options = EssentialsColumns.entries
                ZenMenuGroup(index = 0, count = 1) {
                    options.forEachIndexed { index, option ->
                        ZenSelectableMenuItem(
                            selected = option == columns,
                            onClick = {
                                onSetEssentialsColumns(option)
                                columnsExpanded = false
                            },
                            text = { Text(option.label()) },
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

/**
 * "Bookmarks": where the list comes from. The app's own bookmarks are always
 * there; Zen needs an account, so that choice is disabled signed out.
 *
 * The footer belongs to the block, not to the sheet around it: the menu is
 * anchored under it, so opening the picker never hides the explanation.
 */
@Composable
internal fun SettingsBookmarksSourceRow(
    source: BookmarksSource,
    signedIn: Boolean,
    footer: String,
    onSetBookmarksSource: (BookmarksSource) -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    // Signed out the stored choice is ignored: the list shown is this app's.
    val displayed = BookmarksSource.effective(source, isSignedIn = signedIn, isDemo = false)
    // A short list, but it still keeps the row as its anchor instead of
    // centring itself in the window.
    val positionProvider = rememberAnchoredMenuPositionProvider()

    Box(modifier = Modifier.fillMaxWidth()) {
        Column {
            // The card, then its explanation outside it — the Settings page's
            // own footer look, not a line on the white block.
            ZenListGroup(modifier = Modifier.fillMaxWidth()) {
                SettingsMenuRow(
                    title = stringResource(R.string.settings_bookmarks),
                    value = stringResource(displayed.labelRes()),
                    icon = Icons.Outlined.BookmarkBorder,
                    onClick = { menuExpanded = true },
                )
            }
            Text(
                text = footer,
                style = ZenType.rounded(12, FontWeight.Normal),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 6.dp),
            )
        }
        Box(modifier = Modifier.align(Alignment.BottomEnd)) {
            ZenMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
                positionProvider = positionProvider,
            ) {
                ZenMenuGroup(index = 0, count = 1) {
                    BookmarksSource.entries.forEachIndexed { index, option ->
                        ZenSelectableMenuItem(
                            selected = option == displayed,
                            onClick = {
                                onSetBookmarksSource(option)
                                menuExpanded = false
                            },
                            text = { Text(stringResource(option.labelRes())) },
                            index = index,
                            count = BookmarksSource.entries.size,
                            enabled = option == BookmarksSource.LOCAL || signedIn,
                            selectedLeadingIcon = { ZenMenuCheck() },
                        )
                    }
                }
            }
        }
    }
}

private fun BookmarksSource.labelRes(): Int = when (this) {
    BookmarksSource.LOCAL -> R.string.settings_bookmarks_local
    BookmarksSource.ZEN -> R.string.settings_bookmarks_zen
}

/**
 * Controls: the title in row type, then two phone silhouettes. Standard shows
 * two bars at the bottom; Minimal keeps only the lower dock. The choice is a
 * radio: a check dot under the selected phone.
 */
@Composable
internal fun SettingsControlsPicker(
    selected: BrowserControlsMode,
    onSelect: (BrowserControlsMode) -> Unit,
) {
    Text(
        text = stringResource(R.string.settings_controls),
        style = ZenType.rounded(16, FontWeight.Medium),
        color = MaterialTheme.colorScheme.onSurface,
        // The same left edge the row labels use, without an icon.
        modifier = Modifier.padding(start = 16.dp, top = 11.dp),
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        BrowserControlsMode.entries.forEach { mode ->
            SettingsChoice(
                label = stringResource(
                    if (mode == BrowserControlsMode.STANDARD) {
                        R.string.settings_controls_standard
                    } else {
                        R.string.settings_controls_minimal
                    },
                ),
                selected = mode == selected,
                onClick = { onSelect(mode) },
                modifier = Modifier.weight(1f),
            ) {
                PhoneSilhouette(standard = mode == BrowserControlsMode.STANDARD, selected = mode == selected)
            }
        }
    }
}

/** Tab layout: the same choice style as Controls, with tab-switcher previews. */
@Composable
internal fun SettingsTabLayoutPicker(
    selected: TabLayout,
    onSelect: (TabLayout) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        TabLayout.entries.forEach { layout ->
            SettingsChoice(
                label = stringResource(
                    if (layout == TabLayout.APP_SWITCHER) {
                        R.string.settings_tab_layout_app_switcher
                    } else {
                        R.string.settings_tab_layout_grid
                    },
                ),
                selected = layout == selected,
                onClick = { onSelect(layout) },
                modifier = Modifier.weight(1f),
            ) {
                TabLayoutPreview(layout = layout, selected = layout == selected)
            }
        }
    }
}

/** One option: an illustration, its label and the check dot underneath. */
@Composable
private fun SettingsChoice(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    illustration: @Composable () -> Unit,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .semantics { this.selected = selected }
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        illustration()
        Text(
            text = label,
            style = ZenType.rounded(11, FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurface,
        )
        SelectionDot(selected = selected)
    }
}

/** The 16 dp radio dot: a ring, filled with a check when chosen. */
@Composable
private fun SelectionDot(selected: Boolean) {
    val zen = LocalZenColors.current
    val accent = MaterialTheme.colorScheme.primary
    Box(
        modifier = Modifier
            .size(16.dp)
            .clip(CircleShape)
            .background(if (selected) accent else Color.Transparent)
            .border(
                width = 1.4.dp,
                color = if (selected) accent else zen.ink.copy(alpha = 0.3f),
                shape = CircleShape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Icon(
                imageVector = Icons.Outlined.Check,
                contentDescription = null,
                tint = zen.cell,
                modifier = Modifier.size(10.dp),
            )
        }
    }
}

/** A phone outline with two bottom bars (Standard) or one dock (Minimal). */
@Composable
private fun PhoneSilhouette(standard: Boolean, selected: Boolean) {
    val accent = MaterialTheme.colorScheme.primary
    val ink = if (selected) accent else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f)
    Box(
        modifier = Modifier
            .width(46.dp)
            .height(72.dp)
            .border(1.4.dp, ink, RoundedCornerShape(11.dp)),
    ) {
        if (standard) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(start = 6.dp, end = 6.dp, bottom = 22.dp)
                    .fillMaxWidth()
                    .height(10.dp)
                    .background(ink.copy(alpha = if (selected) 1f else 0.32f), RoundedCornerShape(2.5.dp)),
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(start = 6.dp, end = 6.dp, bottom = 7.dp)
                .fillMaxWidth()
                .height(11.dp)
                .background(ink.copy(alpha = if (selected) 1f else 0.32f), RoundedCornerShape(2.5.dp)),
        )
    }
}

/** The tab switcher's two arrangements, drawn small inside the choice. */
@Composable
private fun TabLayoutPreview(layout: TabLayout, selected: Boolean) {
    val zen = LocalZenColors.current
    val accent = MaterialTheme.colorScheme.primary
    val cardColor = zen.cell
    val borderColor = if (selected) accent else zen.ink.copy(alpha = 0.12f)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(62.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(zen.grouped)
            .border(0.8.dp, borderColor, RoundedCornerShape(9.dp)),
        contentAlignment = Alignment.Center,
    ) {
        when (layout) {
            TabLayout.APP_SWITCHER -> Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (index in 0..2) {
                    val center = index == 1
                    Box(
                        modifier = Modifier
                            .width(if (center) 30.dp else 26.dp)
                            .height(if (center) 46.dp else 40.dp)
                            .background(cardColor, RoundedCornerShape(6.dp))
                            .border(0.6.dp, zen.ink.copy(alpha = 0.08f), RoundedCornerShape(6.dp)),
                    )
                }
            }
            TabLayout.GRID -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (row in 0..1) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (column in 0..1) {
                            Box(
                                modifier = Modifier
                                    .width(30.dp)
                                    .height(17.dp)
                                    .background(cardColor, RoundedCornerShape(4.dp))
                                    .border(0.6.dp, zen.ink.copy(alpha = 0.08f), RoundedCornerShape(4.dp)),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Row that opens a menu: icon, title, current value, drop-down caret. */
@Composable
private fun SettingsMenuRow(
    title: String,
    value: String,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    ZenListItem(
        headline = title,
        onClick = onClick,
        leadingContent = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
            )
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ZenListValue(value)
                // Breathing room before the caret: the value must not touch it,
                // at a larger font size or with a longer source name.
                Spacer(Modifier.width(8.dp))
                Icon(
                    imageVector = Icons.Outlined.ArrowDropDown,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
            }
        },
    )
}

/** "Default browser": the system's browser role, or the way to ask for it. */
@Composable
private fun DefaultBrowserRow(isDefault: Boolean, onRequestDefault: () -> Unit) {
    ZenListItem(
        headline = stringResource(R.string.settings_default_browser),
        supportingText = stringResource(R.string.settings_default_browser_subtitle),
        // Once held, the system decides; the row is a statement, not a button.
        onClick = if (isDefault) null else onRequestDefault,
        leadingContent = {
            Icon(
                imageVector = Icons.Outlined.Public,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
            )
        },
        trailingContent = {
            if (isDefault) {
                ZenListValue(stringResource(R.string.settings_default_browser_value))
            } else {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
            }
        },
    )
}

/** Row that acts at once: icon, title, no value. */
@Composable
private fun SettingsActionRow(
    title: String,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    ZenListItem(
        headline = title,
        onClick = onClick,
        leadingContent = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
            )
        },
    )
}

/** "Automatic", or the bare number of essentials per row. */
@Composable
private fun KeptPageLifetime.label(): String = stringResource(
    when (this) {
        KeptPageLifetime.NEVER -> R.string.settings_kept_lifetime_never
        KeptPageLifetime.DAY -> R.string.settings_kept_lifetime_day
        KeptPageLifetime.WEEK -> R.string.settings_kept_lifetime_week
        KeptPageLifetime.MONTH -> R.string.settings_kept_lifetime_month
    },
)

@Composable
private fun ForceDarkSchedule.label(): String = stringResource(
    when (this) {
        ForceDarkSchedule.ALWAYS -> R.string.settings_force_dark_always
        ForceDarkSchedule.WHEN_DEVICE_DARK -> R.string.settings_force_dark_device_dark
    },
)

@Composable
private fun EssentialsColumns.label(): String = when (this) {
    EssentialsColumns.AUTOMATIC -> stringResource(R.string.settings_essentials_columns_automatic)
    else -> storageValue
}

