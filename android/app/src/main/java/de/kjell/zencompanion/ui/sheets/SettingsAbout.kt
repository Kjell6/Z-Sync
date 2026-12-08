package de.kjell.zencompanion.ui.sheets

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import de.kjell.zencompanion.BuildConfig
import de.kjell.zencompanion.R
import de.kjell.zencompanion.ui.screens.Legal
import de.kjell.zencompanion.ui.theme.LocalZenColors
import de.kjell.zencompanion.ui.theme.ZenListGroup
import de.kjell.zencompanion.ui.theme.ZenListItem

/** "Feedback": the two links that leave the app. */
@Composable
internal fun SettingsFeedbackSection() {
    val context = LocalContext.current

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsSectionLabel(stringResource(R.string.settings_feedback_section))

        ZenListGroup {
            LinkRow(
                label = stringResource(R.string.legal_feedback),
                onClick = {
                    runCatching {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(Legal.feedbackURL)),
                        )
                    }
                },
            )

            LinkRow(
                label = stringResource(R.string.legal_write_review),
                onClick = {
                    runCatching {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(Legal.writeReviewURL)),
                        )
                    }
                },
            )
        }
    }
}

/**
 * "About": release notes, the onboarding again, the privacy policy and the
 * open-source licences.
 */
@Composable
internal fun SettingsAboutSection(
    onOpenWhatsNew: () -> Unit,
    onOpenOnboarding: () -> Unit,
    onOpenLicenses: () -> Unit,
) {
    val context = LocalContext.current

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsSectionLabel(stringResource(R.string.settings_about_section))

        ZenListGroup {
            // What's New — reopens the release notes for the current version.
            ZenListItem(
                headline = stringResource(R.string.settings_whats_new),
                onClick = onOpenWhatsNew,
                trailingContent = {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
            )

            // Onboarding — the first-run screens again, as a reminder. It
            // changes nothing: no account, pages, spaces or seen flag.
            ZenListItem(
                headline = stringResource(R.string.settings_onboarding),
                onClick = onOpenOnboarding,
                leadingContent = {
                    Icon(
                        imageVector = Icons.Outlined.Map,
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                    )
                },
                trailingContent = {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
            )

            LinkRow(
                label = stringResource(R.string.legal_privacy),
                onClick = {
                    runCatching {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(Legal.publicPolicyURL)),
                        )
                    }
                },
            )

            ZenListItem(
                headline = stringResource(R.string.settings_licenses),
                onClick = onOpenLicenses,
                trailingContent = {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
            )
        }
    }
}

/**
 * Licenses: the open-source components the app ships with, one card each. A
 * row opens the licence or project page in the browser.
 */
@Composable
internal fun SettingsLicensesBody() {
    val context = LocalContext.current

    Text(
        text = stringResource(R.string.licenses_intro),
        style = MaterialTheme.typography.bodySmall,
        color = LocalZenColors.current.ink.copy(alpha = 0.55f),
        modifier = Modifier.padding(start = 4.dp),
    )

    LicenseCard(
        label = stringResource(R.string.licenses_zen_icons),
        detail = stringResource(R.string.licenses_zen_icons_detail),
        onClick = {
            runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(Legal.mplLicenseURL)),
                )
            }
        },
    )

    LicenseCard(
        label = stringResource(R.string.licenses_filter_lists),
        detail = stringResource(R.string.licenses_filter_lists_detail),
        onClick = {
            runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(Legal.easylistLicenseURL)),
                )
            }
        },
    )

    LicenseCard(
        label = stringResource(R.string.licenses_autoconsent),
        detail = stringResource(R.string.licenses_autoconsent_detail),
        onClick = {
            runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(Legal.autoconsentURL)),
                )
            }
        },
    )
}

@Composable
private fun LicenseCard(label: String, detail: String, onClick: () -> Unit) {
    ZenListGroup {
        ZenListItem(
            headline = label,
            supportingText = detail,
            onClick = onClick,
            trailingContent = {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            },
        )
    }
}

/** The quiet credit under the sheet: version, author and the not-affiliated line. */
@Composable
internal fun SettingsFooter() {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
    ) {
        Text(
            text = stringResource(
                R.string.settings_version_footer,
                BuildConfig.VERSION_NAME,
                BuildConfig.VERSION_CODE,
            ),
            style = MaterialTheme.typography.labelSmall,
            color = LocalZenColors.current.ink.copy(alpha = 0.4f),
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(R.string.settings_made_by),
            style = MaterialTheme.typography.labelSmall,
            color = LocalZenColors.current.ink.copy(alpha = 0.4f),
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(R.string.home_disclaimer),
            style = MaterialTheme.typography.labelSmall,
            color = LocalZenColors.current.ink.copy(alpha = 0.4f),
            textAlign = TextAlign.Center,
        )
    }
}

/** A row that opens a link outside the app. */
@Composable
private fun LinkRow(label: String, onClick: () -> Unit) {
    ZenListItem(
        headline = label,
        onClick = onClick,
        trailingContent = {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
        },
    )
}
