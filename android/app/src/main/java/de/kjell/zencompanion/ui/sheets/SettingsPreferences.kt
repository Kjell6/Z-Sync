package de.kjell.zencompanion.ui.sheets

import android.content.Context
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
import androidx.compose.material.icons.outlined.Bookmarks
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ToggleButton
import androidx.compose.material.icons.outlined.CallToAction
import androidx.compose.material.icons.outlined.TableRows
import androidx.compose.material.icons.outlined.ViewCarousel
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import de.kjell.zencompanion.ui.components.appShortName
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
import de.kjell.zencompanion.ui.browser.PrivateTabLock
import de.kjell.zencompanion.ui.browser.fragmentActivity
import de.kjell.zencompanion.ui.browser.translation.translationLanguageEnglishName
import de.kjell.zencompanion.ui.browser.translation.translationLanguageName
import de.kjell.zencompanion.ui.components.BookmarkSourceIcon
import de.kjell.zencompanion.ui.theme.LocalZenColors
import de.kjell.zencompanion.ui.theme.ZenListGroup
import de.kjell.zencompanion.ui.theme.ZenListItem
import de.kjell.zencompanion.ui.theme.ZenListValue
import de.kjell.zencompanion.ui.theme.ZenMenu
import de.kjell.zencompanion.ui.theme.ZenMenuCheck
import de.kjell.zencompanion.ui.theme.ZenMenuGroup
import de.kjell.zencompanion.ui.theme.ZenSelectableMenuItem
import de.kjell.zencompanion.ui.theme.ZenSwitchListItem
import de.kjell.zencompanion.ui.theme.ZenType
import de.kjell.zencompanion.ui.theme.rememberAnchoredMenuPositionProvider
import kotlinx.coroutines.launch

/** Small label above a card: 13.5 semibold rounded, iOS `SettingsSection`. */
@Composable
internal fun SettingsSectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 8.dp),
    )
}

/**
 * "Browsing": rows that each open their own sub-screen. No values on the
 * right: the choices are made on the page, not previewed here.
 */
@Composable
internal fun SettingsBrowserSection(
    onOpenSearch: () -> Unit,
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
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp),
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
                Column(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
                    ZenListItem(
                        headline = stringResource(R.string.settings_tab_layout),
                        supportingText = stringResource(R.string.settings_tab_layout_subtitle),
                        leadingContent = { Icon(Icons.Outlined.ViewAgenda, contentDescription = null) },
                    )
                    SettingsTabLayoutPicker(
                        selected = preferences.tabLayout,
                        onSelect = onSetTabLayout,
                    )
                }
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

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsSectionLabel(stringResource(R.string.settings_private_tabs_section))

            ZenListGroup {
                PrivateTabLockRow()
                // Only with the lock on: whether the prompt comes up by itself.
                val lock by PrivateTabLock.state.collectAsState()
                if (lock.enabled) {
                    val context = LocalContext.current
                    ZenSwitchListItem(
                        headline = stringResource(R.string.settings_unlock_private_tabs_manually),
                        supportingText = stringResource(R.string.settings_unlock_private_tabs_manually_subtitle),
                        icon = Icons.Outlined.TouchApp,
                        checked = lock.manual,
                        onCheckedChange = { PrivateTabLock.setUnlocksManually(context, it) },
                    )
                }
            }
        }
    }
}

/**
 * "Lock with biometrics". Off until turned on here, and the switch moves
 * only once the system prompt has passed; turning it off asks again.
 */
@Composable
private fun PrivateTabLockRow() {
    val context = LocalContext.current
    val activity = remember(context) { context.fragmentActivity() }
    val lock by PrivateTabLock.state.collectAsState()
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<Boolean?>(null) }
    // Without a screen lock it cannot be turned on; turned on before the
    // screen lock was removed, it can still be turned off.
    val canCheck = PrivateTabLock.isAvailable(context)
    val available = lock.enabled || canCheck
    ZenSwitchListItem(
        headline = stringResource(R.string.settings_lock_private_tabs),
        supportingText = stringResource(
            if (canCheck) R.string.settings_lock_private_tabs_subtitle
            else R.string.settings_lock_private_tabs_unavailable,
        ),
        icon = Icons.Outlined.Lock,
        checked = pending ?: lock.enabled,
        enabled = available && activity != null,
        onCheckedChange = { on ->
            if (pending != null || activity == null) return@ZenSwitchListItem
            pending = on
            scope.launch {
                PrivateTabLock.setEnabled(activity, on)
                pending = null
            }
        },
    )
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

                // Applies to pages opened after the change.
                var passkeys by remember {
                    mutableStateOf(BrowserSettings.getBrowserPasskeys(context))
                }
                ZenSwitchListItem(
                    headline = stringResource(R.string.settings_passkeys),
                    supportingText = stringResource(R.string.settings_passkeys_subtitle),
                    icon = Icons.Outlined.Key,
                    checked = passkeys,
                    onCheckedChange = {
                        passkeys = it
                        BrowserSettings.setBrowserPasskeys(context, it)
                    },
                )

                ZenSwitchListItem(
                    headline = stringResource(R.string.settings_link_previews),
                    supportingText = stringResource(R.string.settings_link_previews_subtitle),
                    icon = Icons.Outlined.Visibility,
                    checked = preferences.linkPreviews,
                    onCheckedChange = onSetLinkPreviews,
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

/**
 * How long an unused page stays open, chosen from the lifetime options. Also
 * the archive's top row, so both places change the one stored value.
 */
@Composable
internal fun SettingsKeptLifetimeRow(
    lifetime: KeptPageLifetime,
    onSetKeptPageLifetime: (KeptPageLifetime) -> Unit,
) {
    var lifetimeExpanded by remember { mutableStateOf(false) }
    Box(modifier = Modifier.fillMaxWidth()) {
        SettingsMenuRow(
            title = stringResource(R.string.settings_archive_inactive),
            value = lifetime.shortLabel(),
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
 * The Privacy & blocking sub-screen: HTTPS-only mode and the blocking
 * switches for every site.
 * Website data lives on Global site settings.
 */
@Composable
internal fun SettingsPrivacyBody(onOpenRegionalFilters: () -> Unit) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsSectionLabel(stringResource(R.string.settings_blocking_section))
            SettingsContentBlockingBody(onOpenRegionalFilters)
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsSectionLabel(stringResource(R.string.settings_connection_section))

            ZenListGroup {
                // Read and written straight away: the browser asks it on every load.
                var httpsOnly by remember { mutableStateOf(BrowserSettings.httpsOnly(context)) }
                ZenSwitchListItem(
                    headline = stringResource(R.string.settings_https_only),
                    supportingText = stringResource(R.string.settings_https_only_subtitle),
                    icon = Icons.Outlined.Lock,
                    checked = httpsOnly,
                    onCheckedChange = {
                        httpsOnly = it
                        BrowserSettings.setHttpsOnly(context, it)
                    },
                )
            }
        }
    }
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
 * "Saved": what the app keeps for later. Each row opens its own page.
 */
@Composable
internal fun SettingsSavedSection(
    onOpenEssentials: () -> Unit,
    onOpenBookmarks: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsSectionLabel(stringResource(R.string.settings_saved_section))

        ZenListGroup {
            SettingsNavRow(
                title = stringResource(R.string.essentials_title),
                icon = Icons.Outlined.GridView,
                onClick = onOpenEssentials,
            )
            SettingsNavRow(
                title = stringResource(R.string.settings_bookmarks),
                icon = Icons.Outlined.BookmarkBorder,
                onClick = onOpenBookmarks,
            )
        }
    }
}

/**
 * The Bookmarks page: one switch per source. The first is the app's own list,
 * named after the app itself; Zen needs an account, so its switch is
 * off-limits signed out. Each source
 * that is on gets its own page before the first space.
 */
@Composable
internal fun SettingsBookmarksBody(
    preferences: PreferencesState,
    /** Signed in or in demo: Zen bookmarks can be read. */
    signedIn: Boolean,
    onSetEnabled: (BookmarksSource, Boolean) -> Unit,
    onSetZenToolbarOnly: (Boolean) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ZenListGroup {
            ZenSwitchListItem(
                headline = stringResource(R.string.bookmarks_app_title, stringResource(R.string.launcher_label)),
                supportingText = stringResource(R.string.settings_bookmarks_custom_detail),
                icon = Icons.Outlined.BookmarkBorder,
                checked = preferences.bookmarksCustomEnabled,
                onCheckedChange = { onSetEnabled(BookmarksSource.LOCAL, it) },
            )
            ZenSwitchListItem(
                headline = stringResource(R.string.settings_bookmarks_zen),
                supportingText = stringResource(R.string.settings_bookmarks_zen_detail),
                leadingContent = {
                    // A 24dp slot like the Material icon above, so both
                    // headlines start at the same x.
                    Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                        BookmarkSourceIcon(source = BookmarksSource.ZEN, size = 22.dp)
                    }
                },
                checked = preferences.bookmarksZenEnabled && signedIn,
                enabled = signedIn,
                onCheckedChange = { onSetEnabled(BookmarksSource.ZEN, it) },
            )
            // Only while Zen's bookmarks are actually in use.
            if (signedIn && preferences.bookmarksZenEnabled) {
                ZenSwitchListItem(
                    headline = stringResource(R.string.settings_bookmarks_toolbar_only),
                    supportingText = stringResource(R.string.settings_bookmarks_toolbar_only_detail),
                    icon = Icons.Outlined.Bookmarks,
                    checked = preferences.bookmarksZenToolbarOnly,
                    onCheckedChange = onSetZenToolbarOnly,
                )
            }
        }
        // Only while Zen's bookmarks are actually in use.
        if (signedIn && preferences.bookmarksZenEnabled) {
            SettingsFootnote(stringResource(R.string.affiliation_disclaimer, appShortName()))
        }
    }
}

@Composable
private fun SettingsFootnote(text: String) {
    Text(
        text = text,
        style = ZenType.rounded(12, FontWeight.Normal),
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
        modifier = Modifier.padding(horizontal = 4.dp),
    )
}

/**
 * Controls: one segment with the row's title and a connected Material 3
 * Expressive button group underneath, one toggle per mode.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SettingsControlsPicker(
    selected: BrowserControlsMode,
    onSelect: (BrowserControlsMode) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
        ZenListItem(
            headline = stringResource(R.string.settings_controls),
            leadingContent = { Icon(Icons.Outlined.TableRows, contentDescription = null) },
        )
        SettingsConnectedChoice(
            options = BrowserControlsMode.entries,
            selected = selected,
            onSelect = onSelect,
            label = { mode ->
                stringResource(
                    if (mode == BrowserControlsMode.STANDARD) {
                        R.string.settings_controls_standard
                    } else {
                        R.string.settings_controls_minimal
                    },
                )
            },
            icon = { mode ->
                if (mode == BrowserControlsMode.STANDARD) Icons.Outlined.ViewAgenda else Icons.Outlined.CallToAction
            },
        )
    }
}

/** Tab layout: the same connected button group as Controls. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SettingsTabLayoutPicker(
    selected: TabLayout,
    onSelect: (TabLayout) -> Unit,
) {
    SettingsConnectedChoice(
        options = TabLayout.entries,
        selected = selected,
        onSelect = onSelect,
        label = { layout ->
            stringResource(
                if (layout == TabLayout.APP_SWITCHER) {
                    R.string.settings_tab_layout_app_switcher
                } else {
                    R.string.settings_tab_layout_grid
                },
            )
        },
        icon = { layout ->
            if (layout == TabLayout.APP_SWITCHER) Icons.Outlined.ViewCarousel else Icons.Outlined.GridView
        },
    )
}

/**
 * A single choice as a connected Expressive button group: the selected toggle
 * fills with the secondary container and rounds off fully, the rest stay
 * tonal. One toggle per option, sharing the row's width.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun <T> SettingsConnectedChoice(
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    label: @Composable (T) -> String,
    icon: (T) -> ImageVector,
) {
    // The choice is stored and read back before `selected` changes; the
    // buttons switch on the tap itself, and follow the stored value after.
    var shown by remember { mutableStateOf(selected) }
    LaunchedEffect(selected) { shown = selected }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        options.forEachIndexed { index, option ->
            ToggleButton(
                checked = option == shown,
                onCheckedChange = {
                    shown = option
                    onSelect(option)
                },
                modifier = Modifier
                    .weight(1f)
                    .semantics { role = Role.RadioButton },
                shapes = when (index) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    options.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
            ) {
                Icon(icon(option), contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(label(option), maxLines = 1)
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
            )
        },
    )
}

/** The lifetime as the menu offers it: "After 24 hours", "Never". */
@Composable
private fun KeptPageLifetime.label(): String = stringResource(
    when (this) {
        KeptPageLifetime.TWELVE_HOURS -> R.string.settings_kept_lifetime_twelve_hours
        KeptPageLifetime.DAY -> R.string.settings_kept_lifetime_twenty_four_hours
        KeptPageLifetime.THREE_DAYS -> R.string.settings_kept_lifetime_three_days
        KeptPageLifetime.NEVER -> R.string.settings_kept_lifetime_never
        KeptPageLifetime.WEEK -> R.string.settings_kept_lifetime_week
        KeptPageLifetime.MONTH -> R.string.settings_kept_lifetime_month
    },
)

/** The row's value: the choice without "After", so the row keeps one line. */
@Composable
private fun KeptPageLifetime.shortLabel(): String = stringResource(
    when (this) {
        KeptPageLifetime.TWELVE_HOURS -> R.string.settings_kept_lifetime_short_twelve_hours
        KeptPageLifetime.DAY -> R.string.settings_kept_lifetime_short_twenty_four_hours
        KeptPageLifetime.THREE_DAYS -> R.string.settings_kept_lifetime_short_three_days
        KeptPageLifetime.NEVER -> R.string.settings_kept_lifetime_never
        KeptPageLifetime.WEEK -> R.string.settings_kept_lifetime_short_week
        KeptPageLifetime.MONTH -> R.string.settings_kept_lifetime_short_month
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

