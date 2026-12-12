package de.kjell.zencompanion.ui.sheets

import de.kjell.zencompanion.ui.theme.ZenLayout
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Cookie
import androidx.compose.material.icons.outlined.HideImage
import androidx.compose.material.icons.outlined.PanTool
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.kjell.zencompanion.R
import de.kjell.zencompanion.data.BlockCategory
import de.kjell.zencompanion.data.ContentBlocking
import de.kjell.zencompanion.data.ContentBlockingSettings
import de.kjell.zencompanion.data.CookieBannerMode
import de.kjell.zencompanion.ui.theme.LocalZenColors
import de.kjell.zencompanion.ui.theme.ZenListGroup
import de.kjell.zencompanion.ui.theme.ZenListItem
import de.kjell.zencompanion.ui.theme.ZenSwitchListItem

internal val BlockCategory.icon: ImageVector
    get() = when (this) {
        BlockCategory.ADS -> Icons.Outlined.PanTool
        BlockCategory.TRACKERS -> Icons.Outlined.VisibilityOff
        BlockCategory.COOKIE_BANNERS -> Icons.Outlined.Cookie
    }

internal val CookieBannerMode.title: Int
    get() = when (this) {
        CookieBannerMode.DECLINE -> R.string.browser_cookie_mode_decline
        CookieBannerMode.ACCEPT -> R.string.browser_cookie_mode_accept
        CookieBannerMode.OFF -> R.string.browser_cookie_mode_off
    }

private val CookieBannerMode.detail: Int
    get() = when (this) {
        CookieBannerMode.DECLINE -> R.string.blocking_cookie_mode_decline_detail
        CookieBannerMode.ACCEPT -> R.string.blocking_cookie_mode_accept_detail
        CookieBannerMode.OFF -> R.string.blocking_cookie_mode_off_detail
    }

internal val BlockCategory.title: Int
    get() = when (this) {
        BlockCategory.ADS -> R.string.blocking_ads
        BlockCategory.TRACKERS -> R.string.blocking_trackers
        BlockCategory.COOKIE_BANNERS -> R.string.blocking_cookie_banners
    }

/**
 * The switches for ads and trackers and the three-way cookie banner choice, in
 * the grouped list style of the settings sheet.
 */
@Composable
private fun BlockingSwitches(
    isOn: (BlockCategory) -> Boolean,
    onChange: (BlockCategory, Boolean) -> Unit,
    cookieMode: CookieBannerMode,
    onCookieModeChange: (CookieBannerMode) -> Unit,
    /** The "Hide ad spaces" switch, in Settings only, under the three. */
    showCosmetic: Boolean = false,
    cosmeticOn: Boolean = true,
    cosmeticEnabled: Boolean = true,
    onCosmeticChange: (Boolean) -> Unit = {},
) {
    ZenListGroup {
        for (category in listOf(BlockCategory.ADS, BlockCategory.TRACKERS)) {
            ZenSwitchListItem(
                headline = stringResource(category.title),
                icon = category.icon,
                checked = isOn(category),
                onCheckedChange = { onChange(category, it) },
            )
        }
        CookieModeRow(cookieMode, onCookieModeChange)
        if (showCosmetic) {
            ZenSwitchListItem(
                headline = stringResource(R.string.blocking_cosmetic),
                supportingText = if (cosmeticEnabled) {
                    stringResource(R.string.blocking_cosmetic_detail)
                } else {
                    stringResource(R.string.blocking_off_in_settings)
                },
                icon = Icons.Outlined.HideImage,
                checked = cosmeticOn,
                onCheckedChange = onCosmeticChange,
                enabled = cosmeticEnabled,
            )
        }
    }
}

/** The banner choice: the row names it and says what it does, a menu changes it. */
@Composable
private fun CookieModeRow(mode: CookieBannerMode, onChange: (CookieBannerMode) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        ZenListItem(
            headline = stringResource(R.string.blocking_cookie_banners),
            supportingText = stringResource(mode.detail),
            onClick = { expanded = true },
            leadingContent = { Icon(BlockCategory.COOKIE_BANNERS.icon, contentDescription = null) },
            trailingContent = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(mode.title))
                    Icon(Icons.Outlined.ArrowDropDown, contentDescription = null, modifier = Modifier.size(20.dp))
                }
            },
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            CookieBannerMode.entries.forEach { option ->
                DropdownMenuItem(
                    text = { Text(stringResource(option.title)) },
                    onClick = {
                        expanded = false
                        onChange(option)
                    },
                    trailingIcon = if (option == mode) {
                        { Icon(Icons.Outlined.Check, contentDescription = null) }
                    } else {
                        null
                    },
                )
            }
        }
    }
}

/** "Content blocking" in Settings: the switches for every site. */
@Composable
internal fun SettingsContentBlockingBody() {
    val settings by ContentBlocking.settings.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BlockingSwitches(
            isOn = settings::isOn,
            onChange = { category, on -> ContentBlocking.update(settings.with(category, on)) },
            cookieMode = settings.cookieBannerMode,
            onCookieModeChange = { ContentBlocking.update(settings.copy(cookieBannerMode = it)) },
            showCosmetic = true,
            cosmeticOn = settings.cosmetic,
            cosmeticEnabled = settings.ads,
            onCosmeticChange = { ContentBlocking.update(settings.copy(cosmetic = it)) },
        )
    }
}

/**
 * The setup question: asked once, in front of the first browser the reader
 * opens. Every switch starts on; Continue saves them.
 */
@Composable
internal fun ContentBlockingSetupScreen() {
    var choice by remember { mutableStateOf(ContentBlockingSettings()) }
    val zen = LocalZenColors.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(zen.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            // The same centred column as the home screen on a wide screen.
            .wrapContentWidth()
            .widthIn(max = ZenLayout.MaxContentWidth + 48.dp)
            .padding(horizontal = 24.dp, vertical = 24.dp),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
        ) {
            Spacer(Modifier.height(28.dp))
            // No badge at the top: the title carries the screen.
            Text(
                text = stringResource(R.string.blocking_setup_title),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = stringResource(R.string.blocking_setup_body),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(24.dp))
            BlockingSwitches(
                isOn = choice::isOn,
                onChange = { category, on -> choice = choice.with(category, on) },
                cookieMode = choice.cookieBannerMode,
                onCookieModeChange = { choice = choice.copy(cookieBannerMode = it) },
            )
        }
        Button(
            onClick = { ContentBlocking.answerSetup(choice) },
            shapes = ButtonDefaults.shapes(shape = RoundedCornerShape(16.dp)),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(top = 16.dp),
        ) {
            Text(
                text = stringResource(R.string.blocking_setup_continue),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Text(
            text = stringResource(R.string.blocking_setup_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 14.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}
