package de.kjell.zencompanion.ui.sheets

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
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
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import de.kjell.zencompanion.ui.components.DefaultBrowser
import de.kjell.zencompanion.ui.components.rememberDefaultBrowserRequest
import de.kjell.zencompanion.ui.components.rememberIsDefaultBrowser
import de.kjell.zencompanion.ui.onboarding.DefaultBrowserDemo
import de.kjell.zencompanion.ui.onboarding.OnboardingPage
import de.kjell.zencompanion.ui.onboarding.OnboardingPrimaryButton
import de.kjell.zencompanion.ui.onboarding.OnboardingSecondaryButton
import de.kjell.zencompanion.ui.theme.LocalZenColors

/**
 * The What's New sheet: the release's notes, and for readers whose default
 * browser is another one, the onboarding's "Make Tara your default" after
 * them.
 */
@Composable
fun WhatsNewSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var onDefaultPage by rememberSaveable { mutableStateOf(false) }
    // Read again on every return to the app, so a choice made in the Settings
    // app counts too.
    var isDefaultBrowser by rememberIsDefaultBrowser()
    val requestDefaultBrowser = rememberDefaultBrowserRequest(
        onChanged = { isDefaultBrowser = DefaultBrowser.isDefault(context) },
    )
    LaunchedEffect(isDefaultBrowser) {
        if (isDefaultBrowser && onDefaultPage) onDismiss()
    }

    ZenSheet(
        onDismiss = onDismiss,
        skipPartiallyExpanded = true,
        dismissOnBackPress = !onDefaultPage,
    ) {
        BackHandler(enabled = onDefaultPage) { onDefaultPage = false }
        Column(Modifier.fillMaxSize()) {
            AnimatedContent(
                targetState = onDefaultPage,
                transitionSpec = {
                    // The onboarding's shared X axis.
                    val dir = if (targetState) 1 else -1
                    (slideInHorizontally(tween(420, delayMillis = 60)) { it / 6 * dir } + fadeIn(tween(260, delayMillis = 110)))
                        .togetherWith(slideOutHorizontally(tween(420)) { -it / 6 * dir } + fadeOut(tween(110)))
                        .using(null)
                },
                modifier = Modifier.weight(1f).fillMaxWidth(),
                label = "whatsNew",
            ) { defaultPage ->
                if (defaultPage) {
                    OnboardingPage(
                        title = stringResource(R.string.onboarding_default_title),
                        subtitle = stringResource(R.string.onboarding_default_subtitle),
                        art = { DefaultBrowserDemo() },
                    )
                } else {
                    Notes()
                }
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .padding(top = 20.dp, bottom = if (onDefaultPage) 4.dp else 16.dp),
            ) {
                if (onDefaultPage) {
                    OnboardingPrimaryButton(stringResource(R.string.onboarding_default_set), onClick = requestDefaultBrowser)
                    OnboardingSecondaryButton(stringResource(R.string.onboarding_default_not_now), onClick = onDismiss)
                } else {
                    OnboardingPrimaryButton(
                        stringResource(if (isDefaultBrowser) R.string.common_done else R.string.onboarding_continue),
                        onClick = { if (isDefaultBrowser) onDismiss() else onDefaultPage = true },
                    )
                }
            }
        }
    }
}

@Composable
private fun Notes() {
    val zen = LocalZenColors.current
    Column(
        Modifier
            .fillMaxSize()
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
