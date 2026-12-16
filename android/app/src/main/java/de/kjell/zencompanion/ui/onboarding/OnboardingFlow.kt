package de.kjell.zencompanion.ui.onboarding

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.kjell.zencompanion.R
import de.kjell.zencompanion.data.CookieBannerMode
import de.kjell.zencompanion.data.KeptPageLifetime
import de.kjell.zencompanion.data.LaunchDestination
import de.kjell.zencompanion.data.OnboardingChoices
import de.kjell.zencompanion.data.OnboardingOpening
import de.kjell.zencompanion.data.SearchEngine
import de.kjell.zencompanion.ui.components.DefaultBrowser
import de.kjell.zencompanion.ui.components.rememberDefaultBrowserRequest
import de.kjell.zencompanion.ui.components.rememberIsDefaultBrowser
import de.kjell.zencompanion.ui.theme.LocalZenColors
import de.kjell.zencompanion.ui.theme.ZenLayout

internal enum class OnboardingStep { WELCOME, SEARCH, PRIVACY, ARCHIVE, FORK, SPACES, DEFAULT_BROWSER, START, MORE }

/**
 * The pages in order. The default browser comes late: its button can leave
 * the app, and by then the rest is chosen.
 */
internal fun onboardingPath(usesZen: Boolean, offersDefaultBrowser: Boolean): List<OnboardingStep> = buildList {
    addAll(listOf(OnboardingStep.WELCOME, OnboardingStep.SEARCH, OnboardingStep.PRIVACY, OnboardingStep.ARCHIVE, OnboardingStep.FORK))
    if (usesZen) add(OnboardingStep.SPACES)
    if (offersDefaultBrowser) add(OnboardingStep.DEFAULT_BROWSER)
    add(OnboardingStep.START)
    add(OnboardingStep.MORE)
}

/**
 * The onboarding, the Android way: the same pages and pictures as iOS, but
 * Material 3 Expressive where iOS has Liquid Glass. Choices are connected
 * button groups and segmented lists on plain tonal surfaces, the picked one
 * turning solid and rounder; pages move on the shared X axis.
 *
 * The choices start from what is saved and come back in [onFinish]; the
 * caller writes them.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun OnboardingFlow(
    /** The first page: a welcome, or what changed for an earlier reader. */
    opening: OnboardingOpening,
    initial: OnboardingChoices,
    /** The reader's own engines; the one in use is offered beside the built-in ones. */
    customEngines: List<SearchEngine>,
    isSignedIn: Boolean,
    onSignIn: () -> Unit,
    onSignInHelp: () -> Unit,
    onOpenChangelog: () -> Unit,
    onFinish: (OnboardingChoices) -> Unit,
) {
    val zen = LocalZenColors.current
    val haptics = LocalHapticFeedback.current
    // Survives the system ending the app while the reader is away, like `step`.
    var choices by rememberSaveable(stateSaver = OnboardingChoicesSaver) { mutableStateOf(initial) }
    val ownEngine = customEngines.firstOrNull { it.id == initial.searchEngineId }
    var step by rememberSaveable { mutableStateOf(OnboardingStep.WELCOME) }
    var forward by remember { mutableStateOf(true) }
    var welcomeReady by rememberSaveable { mutableStateOf(false) }
    var usesZen by rememberSaveable { mutableStateOf(false) }
    var signInTried by rememberSaveable { mutableStateOf(false) }
    var feature by rememberSaveable { mutableStateOf(OnboardingFeature.PEEK) }

    // Read again on every return to the app, so a choice made in the Settings
    // app counts too. The page itself stays in the path until it is left.
    val context = LocalContext.current
    var isDefaultBrowser by rememberIsDefaultBrowser()
    val requestDefaultBrowser = rememberDefaultBrowserRequest(
        onChanged = { isDefaultBrowser = DefaultBrowser.isDefault(context) },
    )

    val path = onboardingPath(
        usesZen = usesZen,
        offersDefaultBrowser = !isDefaultBrowser || step == OnboardingStep.DEFAULT_BROWSER,
    )
    val index = path.indexOf(step).coerceAtLeast(0)

    fun go(target: OnboardingStep) {
        forward = path.indexOf(target) >= index
        haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
        step = target
    }
    fun next() {
        if (index + 1 < path.size) go(path[index + 1]) else onFinish(choices)
    }
    fun back() { if (index > 0) go(path[index - 1]) }
    fun skip() {
        val fork = path.indexOf(OnboardingStep.FORK)
        when {
            index < fork -> go(OnboardingStep.FORK)
            step == OnboardingStep.SPACES -> next()
            else -> go(OnboardingStep.MORE)
        }
    }

    // The sign-in went through on the Zen page: on to the start page. Being
    // signed in already moves nothing.
    var wasSignedIn by rememberSaveable { mutableStateOf(isSignedIn) }
    LaunchedEffect(isSignedIn) {
        if (isSignedIn && !wasSignedIn && step == OnboardingStep.SPACES) next()
        wasSignedIn = isSignedIn
    }

    // The choice was made, in the prompt or in the Settings app: on to the
    // start page.
    LaunchedEffect(isDefaultBrowser) {
        if (isDefaultBrowser && step == OnboardingStep.DEFAULT_BROWSER) next()
    }

    BackHandler(enabled = index > 0) { back() }

    val onWelcome = step == OnboardingStep.WELCOME
    val chromeShown = !onWelcome || welcomeReady
    val chromeAlpha by animateFloatAsState(if (chromeShown) 1f else 0f, tween(700), label = "chrome")
    val welcomeAlpha by animateFloatAsState(if (onWelcome) 1f else 0f, tween(800), label = "welcome")

    // Beyond this the choices no longer stand side by side with their names.
    val density = LocalDensity.current
    val capped = if (density.fontScale > MAX_FONT_SCALE) Density(density.density, MAX_FONT_SCALE) else density
    CompositionLocalProvider(LocalDensity provides capped) {
        Box(
            Modifier
                .fillMaxSize()
                // Nothing below takes a touch while the onboarding is up. Not a
                // clickable: that would read the whole page as one element.
                .pointerInput(Unit) {},
        ) {
            OnboardingBackdrop()
            if (welcomeAlpha > 0f) {
                WelcomeBackdrop(Modifier.fillMaxSize().graphicsLayer { alpha = welcomeAlpha }, flowing = onWelcome)
            }
            Column(
                Modifier
                    .align(Alignment.TopCenter)
                    // Before the size: after it the cap would do nothing.
                    .widthIn(max = ZenLayout.MaxContentWidth)
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
                // Top: back, how far along, skip.
                Box(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp)) {
                    if (index > 0) {
                        IconButton(onClick = ::back, modifier = Modifier.align(Alignment.CenterStart)) {
                            Icon(
                                Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = stringResource(R.string.onboarding_back),
                                tint = zen.ink.copy(alpha = 0.7f),
                            )
                        }
                    }
                    val label = stringResource(R.string.onboarding_progress, index + 1, path.size)
                    val dotInk by animateColorAsState(if (onWelcome) WelcomeInk else zen.ink, tween(800), label = "dots")
                    // How far along: one dot per page, the current one a short bar.
                    Row(
                        Modifier
                            .align(Alignment.Center)
                            .alpha(chromeAlpha)
                            .semantics { contentDescription = label },
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        path.indices.forEach { i ->
                            val current = i == index
                            val width by animateDpAsState(if (current) 18.dp else 6.dp, tween(250), label = "dot")
                            val alpha by animateFloatAsState(if (current) 1f else 0.22f, tween(250), label = "dotAlpha")
                            Box(Modifier.width(width).height(6.dp).background(dotInk.copy(alpha = alpha), CircleShape))
                        }
                    }
                    if (step !in listOf(OnboardingStep.WELCOME, OnboardingStep.FORK, OnboardingStep.SPACES, OnboardingStep.DEFAULT_BROWSER, OnboardingStep.MORE)) {
                        TextButton(onClick = ::skip, modifier = Modifier.align(Alignment.CenterEnd)) {
                            Text(
                                stringResource(R.string.onboarding_skip),
                                color = zen.ink.copy(alpha = 0.7f),
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }

                AnimatedContent(
                    targetState = step,
                    transitionSpec = {
                        // Material's shared X axis: a short slide with a crossfade.
                        val dir = if (forward) 1 else -1
                        (slideInHorizontally(tween(420, delayMillis = 60)) { it / 6 * dir } + fadeIn(tween(260, delayMillis = 110)))
                            .togetherWith(slideOutHorizontally(tween(420)) { -it / 6 * dir } + fadeOut(tween(110)))
                    },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    label = "step",
                ) { shown ->
                    StepContent(
                        step = shown,
                        choices = choices,
                        onChoices = { new ->
                            if (new != choices) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                            choices = new
                        },
                        feature = feature,
                        onFeature = {
                            if (it != feature) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                            feature = it
                        },
                        animatedWelcome = forward,
                        onWelcomeReady = { welcomeReady = true },
                        showsSpaces = isSignedIn,
                        opening = opening,
                        ownEngine = ownEngine,
                        onOpenChangelog = onOpenChangelog,
                    )
                }

                // Bottom: one button, sometimes a second choice under it.
                val primary = when (step) {
                    OnboardingStep.WELCOME ->
                        if (opening == OnboardingOpening.UPDATE) R.string.onboarding_update_start else R.string.onboarding_welcome_start
                    OnboardingStep.MORE -> R.string.onboarding_more_finish
                    OnboardingStep.FORK -> R.string.onboarding_zen_yes
                    // Signed in already, it simply goes on.
                    OnboardingStep.SPACES -> if (isSignedIn) R.string.onboarding_continue else R.string.onboarding_zen_sign_in
                    OnboardingStep.DEFAULT_BROWSER -> R.string.onboarding_default_set
                    else -> R.string.onboarding_continue
                }
                val secondary = when (step) {
                    OnboardingStep.FORK -> R.string.onboarding_zen_no
                    OnboardingStep.SPACES -> if (isSignedIn) null else R.string.onboarding_zen_later
                    OnboardingStep.DEFAULT_BROWSER -> R.string.onboarding_default_not_now
                    else -> null
                }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp)
                        .padding(top = 20.dp, bottom = if (secondary == null) 16.dp else 4.dp)
                        .alpha(chromeAlpha)
                        .graphicsLayer { translationY = (1f - chromeAlpha) * 16.dp.toPx() },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val container by animateColorAsState(if (onWelcome) WelcomeInk else zen.accent, tween(800), label = "button")
                    val content by animateColorAsState(if (onWelcome) WelcomeButtonInk else zen.paper, tween(800), label = "buttonInk")
                    Button(
                        onClick = {
                            when (step) {
                                OnboardingStep.FORK -> { usesZen = true; go(OnboardingStep.SPACES) }
                                OnboardingStep.SPACES ->
                                    if (isSignedIn) next() else { signInTried = true; onSignIn() }
                                OnboardingStep.DEFAULT_BROWSER -> requestDefaultBrowser()
                                else -> next()
                            }
                        },
                        enabled = chromeShown,
                        shapes = ButtonDefaults.shapes(),
                        colors = ButtonDefaults.buttonColors(containerColor = container, contentColor = content),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                    ) {
                        Text(stringResource(primary), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                    }
                    if (secondary != null) {
                        TextButton(
                            onClick = {
                                if (step == OnboardingStep.FORK) {
                                    usesZen = false
                                    go(if (isDefaultBrowser) OnboardingStep.START else OnboardingStep.DEFAULT_BROWSER)
                                } else next()
                            },
                            shapes = ButtonDefaults.shapes(),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(top = 4.dp),
                        ) {
                            Text(
                                stringResource(secondary),
                                color = zen.ink.copy(alpha = 0.7f),
                                fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                    AnimatedVisibility(step == OnboardingStep.SPACES && signInTried && !isSignedIn) {
                        TextButton(onClick = onSignInHelp) {
                            Text(stringResource(R.string.onboarding_zen_sign_in_help), color = zen.ink.copy(alpha = 0.55f), fontSize = 15.sp)
                        }
                    }
                }
            }
        }
    }
}

private const val MAX_FONT_SCALE = 1.5f

@Composable
private fun StepContent(
    step: OnboardingStep,
    choices: OnboardingChoices,
    onChoices: (OnboardingChoices) -> Unit,
    feature: OnboardingFeature,
    onFeature: (OnboardingFeature) -> Unit,
    animatedWelcome: Boolean,
    onWelcomeReady: () -> Unit,
    showsSpaces: Boolean,
    opening: OnboardingOpening,
    ownEngine: SearchEngine?,
    onOpenChangelog: () -> Unit,
) {
    when (step) {
        OnboardingStep.WELCOME -> WelcomeIntro(
            opening = opening,
            animated = animatedWelcome,
            onOpenChangelog = onOpenChangelog,
            onReady = onWelcomeReady,
        )
        OnboardingStep.SEARCH -> OnboardingPage(
            title = stringResource(R.string.onboarding_search_title),
            subtitle = stringResource(R.string.onboarding_search_subtitle),
            art = null,
        ) {
            SearchEngineChoices(choices.searchEngineId, ownEngine) { onChoices(choices.copy(searchEngineId = it)) }
        }
        OnboardingStep.PRIVACY -> OnboardingPage(
            title = stringResource(R.string.onboarding_privacy_title),
            subtitle = stringResource(R.string.onboarding_privacy_subtitle),
            art = { AdBlockDemo(blocking = choices.blocksAdsAndTrackers, cookieBanners = choices.cookies != CookieBannerMode.OFF) },
        ) {
            PrivacyControls(
                blockAds = choices.blocksAdsAndTrackers,
                onBlockAds = { onChoices(choices.copy(blocksAdsAndTrackers = it)) },
                cookies = choices.cookies,
                onCookies = { onChoices(choices.copy(cookies = it)) },
            )
        }
        OnboardingStep.ARCHIVE -> OnboardingPage(
            title = stringResource(R.string.onboarding_archive_title),
            subtitle = stringResource(R.string.onboarding_archive_subtitle),
            art = { ArchiveDemo(choices.keptPageLifetime) },
        ) {
            ArchiveChoices(choices.keptPageLifetime) { onChoices(choices.copy(keptPageLifetime = it)) }
        }
        OnboardingStep.FORK -> OnboardingPage(
            title = stringResource(R.string.onboarding_zen_title),
            subtitle = stringResource(R.string.onboarding_zen_subtitle),
            disclaimer = true,
            art = { ZenDevicesIllustration() },
        )
        OnboardingStep.SPACES -> OnboardingPage(
            title = stringResource(R.string.onboarding_sync_title),
            subtitle = stringResource(R.string.onboarding_sync_subtitle),
            disclaimer = true,
            art = { ZenSyncPreview() },
        )
        OnboardingStep.DEFAULT_BROWSER -> OnboardingPage(
            title = stringResource(R.string.onboarding_default_title),
            subtitle = stringResource(R.string.onboarding_default_subtitle),
            art = { DefaultBrowserDemo() },
        )
        OnboardingStep.START -> OnboardingPage(
            title = stringResource(R.string.onboarding_start_title),
            subtitle = stringResource(R.string.onboarding_start_subtitle),
            art = { StartPreview(choices.shownLaunchDestination(showsSpaces)) },
        ) {
            StartChoices(choices.shownLaunchDestination(showsSpaces), showsSpaces) { onChoices(choices.copy(launchDestination = it)) }
        }
        OnboardingStep.MORE -> OnboardingPage(
            title = stringResource(R.string.onboarding_more_title),
            subtitle = null,
            art = { MoreScene(feature) },
        ) {
            MoreChoices(feature, onFeature)
        }
    }
}

/** The choices across a process the system ended. */
internal val OnboardingChoicesSaver = listSaver<OnboardingChoices, Any>(
    save = {
        listOf(it.searchEngineId, it.blocksAdsAndTrackers, it.cookies.name, it.keptPageLifetime.name, it.launchDestination.name)
    },
    restore = {
        OnboardingChoices(
            searchEngineId = it[0] as String,
            blocksAdsAndTrackers = it[1] as Boolean,
            cookies = CookieBannerMode.valueOf(it[2] as String),
            keptPageLifetime = KeptPageLifetime.valueOf(it[3] as String),
            launchDestination = LaunchDestination.valueOf(it[4] as String),
        )
    },
)

/** The welcome's one light colour: mark, title, progress and button. */
internal val WelcomeInk = Color(0xFFEBF0E0)
internal val WelcomeButtonInk = Color(0xFF292929)
