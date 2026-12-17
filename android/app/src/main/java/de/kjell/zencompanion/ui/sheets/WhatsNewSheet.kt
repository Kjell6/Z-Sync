package de.kjell.zencompanion.ui.sheets

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.kjell.zencompanion.R
import de.kjell.zencompanion.data.WhatsNewItem
import de.kjell.zencompanion.data.WhatsNewRelease
import de.kjell.zencompanion.ui.components.openURLExternally
import de.kjell.zencompanion.ui.onboarding.OnboardingPrimaryButton
import de.kjell.zencompanion.ui.theme.LocalZenColors

/**
 * The What's New sheet: the release's notes and a link to its full
 * changelog. Being the default browser is nothing new on Android, so unlike
 * iOS no "Make Tara your default" follows; the onboarding still asks.
 */
@Composable
fun WhatsNewSheet(onDismiss: () -> Unit) {
    ZenSheet(onDismiss = onDismiss, skipPartiallyExpanded = true) {
        Column(Modifier.fillMaxSize()) {
            Notes(Modifier.weight(1f).fillMaxWidth())
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .padding(top = 20.dp, bottom = 16.dp),
            ) {
                OnboardingPrimaryButton(stringResource(R.string.common_done), onClick = onDismiss)
            }
        }
    }
}

@Composable
private fun Notes(modifier: Modifier) {
    val zen = LocalZenColors.current
    val context = LocalContext.current
    Column(
        modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
            .padding(top = 16.dp),
    ) {
        Text(
            stringResource(R.string.whats_new_title),
            color = zen.ink,
            fontSize = 30.sp,
            lineHeight = 36.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            stringResource(R.string.whats_new_subtitle),
            color = zen.ink.copy(alpha = 0.62f),
            fontSize = 16.sp,
            lineHeight = 22.sp,
            modifier = Modifier.padding(top = 8.dp, bottom = 28.dp),
        )
        // One segmented list, like the onboarding's choices.
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val items = WhatsNewRelease.items
            items.forEachIndexed { index, item ->
                val top = if (index == 0) 24.dp else 6.dp
                val bottom = if (index == items.lastIndex) 24.dp else 6.dp
                NoteRow(item, RoundedCornerShape(top, top, bottom, bottom))
            }
        }
        TextButton(
            onClick = { openURLExternally(context, WhatsNewRelease.changelogURL) },
            colors = ButtonDefaults.textButtonColors(contentColor = zen.ink),
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 12.dp, bottom = 8.dp),
        ) {
            Text(stringResource(R.string.whats_new_changelog), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Icon(
                Icons.AutoMirrored.Rounded.OpenInNew,
                contentDescription = null,
                modifier = Modifier.padding(start = 6.dp).size(15.dp),
            )
        }
    }
}

@Composable
private fun NoteRow(item: WhatsNewItem, shape: RoundedCornerShape) {
    val zen = LocalZenColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .background(zen.cell, shape)
            .padding(horizontal = 18.dp, vertical = 16.dp)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Icon(item.icon, contentDescription = null, tint = zen.ink, modifier = Modifier.size(26.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(item.title), color = zen.ink, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
            Text(stringResource(item.detail), color = zen.ink.copy(alpha = 0.65f), fontSize = 15.sp, lineHeight = 20.sp)
        }
    }
}
