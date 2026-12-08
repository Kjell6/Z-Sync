package de.kjell.zencompanion.ui.screens

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.tappableElement
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import de.kjell.zencompanion.ui.components.EyesIcons
import de.kjell.zencompanion.ui.components.GlassBackdrop
import de.kjell.zencompanion.ui.components.GlassBackdropLayer
import de.kjell.zencompanion.ui.components.glassFill
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.painterResource
import de.kjell.zencompanion.ui.theme.ZenLayout
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Laptop
import androidx.compose.material.icons.outlined.ArrowOutward
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Laptop
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import kotlin.math.roundToInt
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.input.pointer.util.VelocityTracker
import kotlin.math.abs
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.kjell.zencompanion.R
import de.kjell.zencompanion.data.BrowserVisit
import de.kjell.zencompanion.data.SitePermissionStore
import de.kjell.zencompanion.data.SitePermissions
import de.kjell.zencompanion.data.SiteTranslationRule
import de.kjell.zencompanion.data.SiteTranslationRules
import de.kjell.zencompanion.data.SiteTranslationRulesStore
import de.kjell.zencompanion.data.BlockCategory
import de.kjell.zencompanion.data.ContentBlockingSettings
import de.kjell.zencompanion.ui.browser.AddressSuggestion
import de.kjell.zencompanion.data.SearchEssential
import de.kjell.zencompanion.ui.components.SearchEssentialsGrid
import de.kjell.zencompanion.ui.browser.MiniBrowserViewModel
import de.kjell.zencompanion.ui.components.Favicon
import de.kjell.zencompanion.ui.browser.translation.PageTranslationState
import de.kjell.zencompanion.ui.motion.rememberReducedMotion
import de.kjell.zencompanion.ui.sheets.icon
import de.kjell.zencompanion.ui.sheets.title
import de.kjell.zencompanion.ui.theme.LocalZenColors
import de.kjell.zencompanion.ui.theme.ZenType
import de.kjell.zencompanion.ui.theme.rowPressFeedback
import kotlinx.coroutines.flow.collectLatest

/**
 * The bar sits on the page's own color, nudged away from it so the plate is
 * visible: a touch darker on light colors, a touch lighter on dark ones.
 */
internal fun Color.nudgedForBar(amount: Float = 0.08f): Color {
    val target = if (luminance() < 0.5f) 1f else 0f
    return Color(
        red = red + (target - red) * amount,
        green = green + (target - green) * amount,
        blue = blue + (target - blue) * amount,
        alpha = alpha,
    )
}

// MARK: - Metrics

/** The chrome's shapes. Its surfaces are glass: the page's own pixels, blurred
 *  and tinted, under a dome and a gradient rim (see `GlassSurface.kt`). */
private val DockShape = RoundedCornerShape(20.dp)

private val BarHeight = 44.dp
private val DockSide = 44.dp
private val CloseWidth = 92.dp
private val CloseHeight = 42.dp
/** The overview's plus: the same 100×46 as iOS. */
private val OverviewPlusWidth = 100.dp
private val OverviewPlusHeight = 46.dp
private val RowGap = 8.dp

/** The bar turning into the composer, and the dock fading as it does. */
internal const val BarMorphMs = 160
/** How far the dock drops into the gesture area: the safe area is not touched,
 * only the slack above it is used up. */
private val BottomLift = 15.dp
/** Least air between the dock and the screen edge: enough to clear the gesture
 *  area, not so much that the bar floats. */
private val MinBottomGap = 16.dp

/** Air below the dock for a given navigation-bar inset. */
internal fun barBottomGap(navigationInset: Dp): Dp =
    (navigationInset - BottomLift).coerceAtLeast(MinBottomGap)

/**
 * The navigation-bar inset the dock is laid out against. The dock drops into
 * the gesture area ([BottomLift]), which only holds a handle. A tablet's
 * persistent taskbar or three-button navigation are tappable, so there the
 * dock stays clear of them: the inset grows by the lift it would take away,
 * plus a row gap of air.
 */
@Composable
internal fun dockNavigationInset(): Dp {
    val navigation = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val tappable = WindowInsets.tappableElement.asPaddingValues().calculateBottomPadding()
    return if (tappable > 0.dp) navigation + BottomLift + RowGap else navigation
}
/** Air above the first row, so the bar background does not end flush with it.
 *  Small on purpose: the band belongs to the page's last line, not to the bar. */
private val TopGap = 6.dp
/** Pulls the outer dock buttons inwards, like the iOS chrome. */
private val DockInset = 7.dp

/**
 * Bottom browser chrome (port of iOS `MiniBrowserChrome`), bottom to top:
 *
 *   [pages] [+] [x]   the open pages, a new page, the way out
 *   [history] [+] [spaces]  the same row over the overview, with them
 *   [navigation bar]  back, forward, the domain, menu, reload
 *   [menu panel]      only while the menu is open: it grows above the bar
 *
 * Unlike iOS's system material, the glass is made here: the page behind the
 * chrome is captured and blurred, then tinted. The bar is wrapped in
 * `ZenTheme(darkTheme = isDark)` by the screen, so every color here follows the
 * chrome's scheme rather than the system theme.
 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun MiniBrowserBar(
    state: MiniBrowserViewModel.State,
    viewModel: MiniBrowserViewModel,
    /** Signed out there is no pin control and no save confirmation. */
    signedIn: Boolean,
    /** The menu offers "Send to Device" for this page. */
    canSendToDevice: Boolean,
    onSendToDevice: () -> Unit,
    onClose: () -> Unit,
    /** The spaces lie behind the browser: the middle of the dock opens a new page. */
    leavesToSpaces: Boolean = false,
    /**
     * Minimal controls: the upper row is gone with a page on screen, and its
     * controls move into the menu; only the dock stays.
     */
    hidesTopBar: Boolean = false,
    /** Open pages on this phone; the dock's button shows the count. */
    pageCount: Int,
    onOpenPages: () -> Unit,
    /** A new page from the dock; with the spaces behind the browser only. */
    onNewPage: () -> Unit = {},
    /** The page has no history left, but a link opened it: Back returns there. */
    canReturnToOpener: Boolean,
    onReturnToOpener: () -> Unit,
    swipe: PageSwipe,
    effectiveUrl: String,
    addressText: TextFieldValue,
    onAddressTextChange: (TextFieldValue) -> Unit,
    focusRequester: FocusRequester,
    /** The composer is on the keyboard, on its way up or down. */
    ridesKeyboard: Boolean,
    onAddressFocusedChange: (Boolean) -> Unit,
    onBeginAddressEdit: () -> Unit,
    onCancelAddressEdit: () -> Unit,
    onSubmitAddress: (String) -> Unit,
    /**
     * Whether the new page opens private; null where that is no choice (the
     * page has an address, or the WebView has a single profile).
     */
    isPrivate: Boolean? = null,
    onTogglePrivate: () -> Unit = {},
    /** The page's answers: a private page's never reach the phone's. */
    permissions: SitePermissionStore = SitePermissions,
    /** The page's translation rules: a private page's never reach the phone's. */
    translationRules: SiteTranslationRules = SiteTranslationRulesStore,
    /** False while a page error covers the page: there is nothing to pin. */
    canPin: Boolean = true,
    /** Signed in with spaces: the menu has a Pin tile. */
    pinAvailable: Boolean = false,
    onPickSuggestion: (String) -> Unit,
    onPickVisit: (BrowserVisit) -> Unit,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onReload: () -> Unit,
    onStop: () -> Unit,
    /** Long press Reload: bypass the cache for this one load. */
    onHardReload: () -> Unit,
    /** Long press Reload: show the page once with blocking off. */
    onReloadWithoutBlocking: () -> Unit,
    onCopyLink: () -> Unit,
    onFind: () -> Unit,
    onShare: () -> Unit,
    /** The browser's downloads list. */
    onOpenDownloads: () -> Unit,
    onPin: () -> Unit,
    /** The site's own switches, on the menu's second page. */
    blockingSettings: ContentBlockingSettings,
    blockingHost: String?,
    onSiteBlockingChange: (BlockCategory, Boolean) -> Unit,
    /** One site switch for both ad and tracker overrides. */
    onAdsTrackersChange: (Boolean) -> Unit,
    /** The page's translation, as the menu shows it. */
    translation: PageTranslationState,
    /** False when this WebView can't talk to the page script at all. */
    canTranslatePage: Boolean,
    onTranslateRow: () -> Unit,
    /** The site's new translation rule, for the page that is open. */
    onTranslationRuleChange: (SiteTranslationRule) -> Unit = {},
    /** The page's own color, nudged: the profile for the bar's picture of it. */
    barColor: Color,
    /**
     * The essentials row of the search layer, already resolved from its
     * source. Empty when the row is off or the source has none.
     */
    essentials: List<SearchEssential> = emptyList(),
    /** A tapped essential opens like a typed address. */
    onOpenEssential: (String) -> Unit = {},
    /** Long press on a custom tile in the search layer. */
    onRemoveEssential: (SearchEssential) -> Unit = {},
    /** The page menu offers "Add to Essentials" for this page. */
    canAddEssential: Boolean = false,
    /** The page is one of the custom essentials already. */
    isEssential: Boolean = false,
    /** The custom set is full: nothing more can be added. */
    essentialsFull: Boolean = false,
    onToggleEssential: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val zen = LocalZenColors.current
    // The essentials take the place of the suggestions while nothing has been
    // typed: the field is empty, or still holds the page's own address. The
    // first keystroke hands the space to the suggestions.
    val addressUntyped = addressText.text.trim().let { it.isEmpty() || it == state.addressAtFocus }
    val showsEssentials = state.isAddressFocused && essentials.isNotEmpty() && addressUntyped
    // The temporary bypass only exists where blocking actually runs for the
    // site: with both switches off for it, there is nothing to show original.
    val canReloadWithoutBlocking = state.pageError == null &&
        // Nothing is loaded on an empty page, and a failed load has no page to
        // show unblocked: the action has nothing to act on in either.
        state.currentUrl.isNotEmpty() &&
        blockingHost != null &&
        (blockingSettings.isOn(BlockCategory.ADS, blockingHost) ||
            blockingSettings.isOn(BlockCategory.TRACKERS, blockingHost))

    val motion = MaterialTheme.motionScheme
    // The suggestions and the bar sit on one sheet that is up for as long as
    // the address is edited: it runs from edge to edge and on under the
    // keyboard, so the keys sit in it like in a system sheet instead of the
    // list floating above them. Without suggestions it folds down to just
    // behind the bar, and opens its top corners as the list arrives.
    val sheetCorner by animateDpAsState(
        targetValue = if (state.suggestionRows.isEmpty() && !showsEssentials) {
            SuggestionSheetCornerFolded
        } else {
            SuggestionSheetCornerOpen
        },
        animationSpec = tween(if (rememberReducedMotion()) 0 else SuggestionMs),
        label = "addressSheetCorner",
    )
    val sheetColor = zen.sheet
    // In minimal mode the upper row's loading fill has no bar to live in: the
    // same fill runs as a thin line along the top edge of the dock instead.
    val dockFillWidth = remember { Animatable(0f) }
    val dockFillAlpha = remember { Animatable(0f) }
    val currentProgress by rememberUpdatedState(state.progress)
    LaunchedEffect(hidesTopBar, state.isLoading) {
        if (!hidesTopBar) return@LaunchedEffect
        if (state.isLoading) {
            dockFillWidth.snapTo(0f)
            dockFillAlpha.snapTo(1f)
            snapshotFlow { currentProgress }.collectLatest { next ->
                if (next > dockFillWidth.value) dockFillWidth.animateTo(next, tween(250))
            }
        } else if (dockFillAlpha.value > 0f) {
            dockFillWidth.animateTo(1f, tween(280))
            dockFillAlpha.animateTo(0f, tween(300))
            dockFillWidth.snapTo(0f)
        }
    }
    // The sheet comes and goes with the composer rather than popping in
    // under it.
    val sheetAlpha by animateFloatAsState(
        targetValue = if (state.isAddressFocused) 1f else 0f,
        animationSpec = tween(if (rememberReducedMotion()) 0 else BarMorphMs),
        label = "addressSheetAlpha",
    )
    // On a tablet or an unfolded foldable the controls keep to a centred
    // column; the bar's background strip still runs from edge to edge.
    Column(
        modifier = modifier
            .fillMaxWidth()
            .drawBehind {
                if (sheetAlpha <= 0f) return@drawBehind
                val top = -SuggestionSheetTopInset.toPx()
                val shadow = SuggestionSheetShadow.toPx()
                // A soft shadow above the edge: the sheet lifts off the page.
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0f),
                        1f to Color.Black.copy(alpha = 0.16f * sheetAlpha),
                        startY = top - shadow,
                        endY = top,
                    ),
                    topLeft = Offset(0f, top - shadow),
                    size = Size(size.width, shadow),
                )
                // Down past the bar and off the screen: the sheet never shows
                // a bottom edge.
                drawRoundRect(
                    color = sheetColor.copy(alpha = sheetColor.alpha * sheetAlpha),
                    topLeft = Offset(0f, top),
                    size = Size(
                        width = size.width,
                        height = size.height - top + SuggestionSheetRunout.toPx(),
                    ),
                    cornerRadius = CornerRadius(sheetCorner.toPx()),
                )
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // The open menu is a native Material modal sheet: it floats over the
        // page with its own scrim, and Site Settings is its second page.
        if (state.menuExpanded) {
            BrowserPageMenu(
                state = state,
                viewModel = viewModel,
                host = blockingHost,
                blockingSettings = blockingSettings,
                onAdsTrackersChange = onAdsTrackersChange,
                onCookieBannersChange = { on ->
                    blockingHost?.let { onSiteBlockingChange(BlockCategory.COOKIE_BANNERS, on) }
                },
                permissions = permissions,
                translationRules = translationRules,
                canTranslatePage = canTranslatePage,
                onTranslationRuleChange = onTranslationRuleChange,
                signedIn = signedIn,
                canSendToDevice = canSendToDevice,
                onSendToDevice = onSendToDevice,
                canPin = canPin,
                pinAvailable = pinAvailable,
                onCopyLink = onCopyLink,
                onFind = onFind,
                onShare = onShare,
                onOpenDownloads = onOpenDownloads,
                onPin = onPin,
                canAddEssential = canAddEssential,
                isEssential = isEssential,
                essentialsFull = essentialsFull,
                onToggleEssential = onToggleEssential,
                translation = translation,
                onTranslateRow = onTranslateRow,
                onDismiss = viewModel::collapseMenu,
                onOpenSiteSettings = viewModel::openSiteSettings,
                onBackToMenu = viewModel::closeSiteSettings,
                // Minimal controls: the upper row's navigation, last and nearest the
                // bar. Back, forward and reload act and close the menu; the
                // address opens the composer, which closes it itself.
                minimalNav = if (hidesTopBar) {
                    {
                        // The row stands in for the upper bar, so it takes the
                        // bar's swipes too: sideways turns the page behind the
                        // sheet, upwards opens the pages.
                        SwipeTouchArea(
                            swipe = sheetNavSwipe(swipe, onOpenPages, viewModel::collapseMenu),
                            allowsUp = true,
                        ) {
                            NavBar(
                                canGoBack = state.canGoBack || canReturnToOpener,
                                canGoForward = state.canGoForward,
                                effectiveUrl = effectiveUrl,
                                pageFailed = state.pageError != null,
                                title = state.currentTitle,
                                isLoading = state.isLoading,
                                progress = state.progress,
                                onBack = {
                                    viewModel.collapseMenu()
                                    if (state.canGoBack) onBack() else onReturnToOpener()
                                },
                                onForward = {
                                    viewModel.collapseMenu()
                                    onForward()
                                },
                                onReload = {
                                    viewModel.collapseMenu()
                                    onReload()
                                },
                                onStop = {
                                    viewModel.collapseMenu()
                                    onStop()
                                },
                                onHardReload = {
                                    viewModel.collapseMenu()
                                    onHardReload()
                                },
                                onReloadWithoutBlocking = if (canReloadWithoutBlocking) {
                                    {
                                        viewModel.collapseMenu()
                                        onReloadWithoutBlocking()
                                    }
                                } else {
                                    null
                                },
                                onBeginAddressEdit = onBeginAddressEdit,
                                barColor = barColor,
                                modifier = Modifier.padding(top = RowGap),
                            )
                        }
                    }
                } else {
                    null
                },
            )
        }

        // Part of the address editing state, on the same sheet as the bar: the
        // list grows up out of it and goes away with the field. It keeps each
        // row's identity, so an answer that arrives only adds rows to what is
        // already on screen.
        val suggestionMs = if (rememberReducedMotion()) 0 else SuggestionMs
        // The essentials, above the field until something is typed.
        AnimatedVisibility(
            visible = showsEssentials,
            modifier = Modifier.weight(1f, fill = false),
            enter = fadeIn(animationSpec = motion.fastEffectsSpec()) +
                expandVertically(animationSpec = tween(suggestionMs), expandFrom = Alignment.Bottom),
            exit = fadeOut(animationSpec = motion.fastEffectsSpec()) +
                shrinkVertically(animationSpec = tween(suggestionMs), shrinkTowards = Alignment.Bottom),
        ) {
            SearchEssentialsGrid(
                essentials = essentials,
                tileHeight = 50.dp,
                onOpen = { onOpenEssential(it.url) },
                onRemove = onRemoveEssential,
                modifier = Modifier
                    .widthIn(max = ZenLayout.MaxContentWidth + 32.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(EssentialsLayerPadding),
            )
        }
        AnimatedVisibility(
            visible = state.isAddressFocused && state.suggestionRows.isNotEmpty() && !showsEssentials,
            modifier = Modifier.weight(1f, fill = false),
            enter = fadeIn(animationSpec = motion.fastEffectsSpec()) +
                expandVertically(
                    animationSpec = tween(suggestionMs),
                    expandFrom = Alignment.Bottom,
                ),
            exit = fadeOut(animationSpec = motion.fastEffectsSpec()) +
                shrinkVertically(
                    animationSpec = tween(suggestionMs),
                    shrinkTowards = Alignment.Bottom,
                ),
        ) {
            SuggestionPanel(
                rows = state.suggestionRows,
                motionMs = suggestionMs,
                onSelectVisit = onPickVisit,
                onSelect = onPickSuggestion,
                onComplete = { text ->
                    onAddressTextChange(TextFieldValue(text, TextRange(text.length)))
                },
                modifier = Modifier
                    .widthIn(max = ZenLayout.MaxContentWidth + 32.dp),
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                // The bar area has its own ground already (the page ends above
                // it). This fill sits behind the tinted glass surfaces, which
                // bring the page's own pixels; it is what shows through the
                // gaps between them and the tier-0 fallback.
                .drawBehind {
                    val fade = 1f - sheetAlpha
                    if (fade > 0f) drawRect(zen.background, alpha = fade)
                    // Minimal controls: the loading fill above the dock, with the
                    // same progress as the upper row's. A 2dp line needs a
                    // stronger ink than the bar's wide fill to be seen at all.
                    if (hidesTopBar && dockFillAlpha.value > 0f) {
                        drawRect(
                            color = zen.ink.copy(alpha = 0.4f * dockFillAlpha.value),
                            size = Size(size.width * dockFillWidth.value, 2.dp.toPx()),
                        )
                    }
                }
                // The strip is painted full width; the controls in it keep to
                // the centred column.
                .wrapContentWidth()
                .widthIn(max = ZenLayout.MaxContentWidth + 32.dp)
                // The background starts above the address row: it should not end
                // hard against it.
                .padding(start = 16.dp, end = 16.dp, top = TopGap),
            verticalArrangement = Arrangement.spacedBy(RowGap),
        ) {
            // The bar turns into the composer in place. In minimal mode the
            // upper slot only comes back while the address is edited.
            if (!hidesTopBar) {
                Crossfade(
                    targetState = state.isAddressFocused,
                    animationSpec = tween(BarMorphMs),
                    label = "addressBar",
                ) { composing ->
                    if (composing) {
                        ComposerBar(
                            addressText = addressText,
                            onAddressTextChange = onAddressTextChange,
                            focusRequester = focusRequester,
                            onAddressFocusedChange = onAddressFocusedChange,
                            onSubmitAddress = onSubmitAddress,
                            onCancel = onCancelAddressEdit,
                            barColor = barColor,
                            isPrivate = isPrivate,
                            onTogglePrivate = onTogglePrivate,
                        )
                    } else {
                        SwipeableNavBar(swipe = swipe) {
                            NavBar(
                                canGoBack = state.canGoBack || canReturnToOpener,
                                canGoForward = state.canGoForward,
                                effectiveUrl = effectiveUrl,
                                pageFailed = state.pageError != null,
                                title = state.currentTitle,
                                isLoading = state.isLoading,
                                progress = state.progress,
                                onBack = if (state.canGoBack) onBack else onReturnToOpener,
                                onForward = onForward,
                                onReload = onReload,
                                onStop = onStop,
                                onHardReload = onHardReload,
                                onReloadWithoutBlocking = if (canReloadWithoutBlocking) {
                                    onReloadWithoutBlocking
                                } else {
                                    null
                                },
                                onBeginAddressEdit = onBeginAddressEdit,
                                barColor = barColor,
                            )
                        }
                    }
                }
            }

            val navigationInset = dockNavigationInset()
            val keyboard = WindowInsets.ime
            val dockAlpha by animateFloatAsState(
                targetValue = if (state.isAddressFocused) 0f else 1f,
                animationSpec = tween(BarMorphMs),
                label = "dockAlpha",
            )
            // The dock's room stays when the composer takes over: the keyboard
            // uses it up as it rises, so the bar holds its place until the keys
            // reach it and goes up in one move, never down first. Once it rides
            // them, only a small gap keeps the row off the keys.
            Box(
                Modifier.layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
                    val resting = (DockSide + RowGap + barBottomGap(navigationInset)).roundToPx()
                    val lifted = if (ridesKeyboard) keyboard.getBottom(this) else 0
                    val height = if (lifted > 0) maxOf(resting - lifted, 8.dp.roundToPx()) else resting
                    layout(constraints.maxWidth, height) { placeable.place(0, 0) }
                },
            ) {
                if (dockAlpha > 0f) {
                    val dock: @Composable () -> Unit = {
                        Dock(
                            modifier = Modifier.graphicsLayer { alpha = dockAlpha },
                            ink = zen.ink,
                            pageCount = pageCount,
                            onOpenPages = onOpenPages,
                            onNewPage = onNewPage,
                            onClose = onClose,
                            leavesToSpaces = leavesToSpaces,
                            menuOpen = state.menuExpanded,
                            onToggleMenu = {
                                if (state.menuExpanded) viewModel.collapseMenu() else viewModel.toggleMenu()
                            },
                        )
                    }
                    if (hidesTopBar) {
                        // Minimal controls: the dock is the only chrome, so the page
                        // switch is dragged on it. It stays still — only the page
                        // moves — and an upward drag does nothing here.
                        SwipeTouchArea(swipe = swipe, allowsUp = false) { dock() }
                    } else {
                        dock()
                    }
                }
            }
        }
    }
}

/**
 * The browser's bar over a loaded page, drawn by the real [NavBar] and [Dock]
 * with nothing to do on a tap: the onboarding's picture of the browser stays
 * the browser as it is. Wrap it in `ZenTheme(darkTheme = …)` for the page, as
 * the screen does.
 */
@Composable
internal fun MiniBrowserBarPicture(
    url: String,
    title: String,
    pageCount: Int,
    barColor: Color,
    modifier: Modifier = Modifier,
) {
    val zen = LocalZenColors.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(barColor)
            .padding(start = 16.dp, end = 16.dp, top = TopGap, bottom = MinBottomGap),
        verticalArrangement = Arrangement.spacedBy(RowGap),
    ) {
        NavBar(
            canGoBack = true,
            canGoForward = false,
            effectiveUrl = url,
            title = title,
            isLoading = false,
            progress = 0f,
            onBack = {},
            onForward = {},
            onReload = {},
            onStop = {},
            onBeginAddressEdit = {},
            barColor = barColor,
        )
        Dock(
            ink = zen.ink,
            pageCount = pageCount,
            onOpenPages = {},
            onNewPage = {},
            onClose = {},
        )
    }
}

/**
 * The search layer as it opens on a new page, drawn by the real sheet and
 * [ComposerBar] with the field shut: the settings page's picture of the
 * essentials is the layer itself. It is laid out at the screen's width and
 * scaled into the space it gets, so the proportions stay the real ones. The
 * [grid] gets the modifier that places it as in the layer.
 */
@Composable
internal fun SearchLayerPicture(
    modifier: Modifier = Modifier,
    grid: @Composable (Modifier) -> Unit,
) {
    val zen = LocalZenColors.current
    val screenWidth = LocalConfiguration.current.screenWidthDp.dp
    val layoutWidth = minOf(screenWidth, ZenLayout.MaxContentWidth + 32.dp)
    val barColor = zen.background.nudgedForBar()
    val sheetColor = zen.sheet
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        val scale = (maxWidth / layoutWidth).coerceAtMost(1f)
        Column(
            modifier = Modifier
                .layout { measurable, _ ->
                    val placeable = measurable.measure(Constraints.fixedWidth(layoutWidth.roundToPx()))
                    layout((placeable.width * scale).roundToInt(), (placeable.height * scale).roundToInt()) {
                        placeable.placeWithLayer(0, 0) {
                            scaleX = scale
                            scaleY = scale
                            transformOrigin = TransformOrigin(0f, 0f)
                        }
                    }
                }
                .clipToBounds()
                .drawBehind {
                    // The sheet's round top; below, it runs on past the edge.
                    drawRoundRect(
                        color = sheetColor,
                        size = Size(size.width, size.height + SuggestionSheetCornerOpen.toPx()),
                        cornerRadius = CornerRadius(SuggestionSheetCornerOpen.toPx()),
                    )
                }
                .padding(top = SuggestionSheetTopInset),
        ) {
            grid(Modifier.fillMaxWidth().padding(EssentialsLayerPadding))
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = TopGap, bottom = 16.dp)
                    .clearAndSetSemantics {},
            ) {
                ComposerBar(
                    addressText = TextFieldValue(""),
                    onAddressTextChange = {},
                    focusRequester = remember { FocusRequester() },
                    onAddressFocusedChange = {},
                    onSubmitAddress = {},
                    onCancel = {},
                    barColor = barColor,
                    isPrivate = false,
                    onTogglePrivate = {},
                )
                // A picture: the field takes no focus and the buttons do nothing.
                Box(
                    Modifier
                        .matchParentSize()
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    awaitPointerEvent().changes.forEach { it.consume() }
                                }
                            }
                        },
                )
            }
        }
    }
}

/** The essentials' place in the search layer, with the larger gap to the bar. */
private val EssentialsLayerPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 4.dp, bottom = 14.dp)

/** The menu grows out of its button, next to the reload at the bar's end. */
private val MenuGrowOrigin = TransformOrigin(0.85f, 1f)

/** How long the suggestion list takes to resize or fade a row in. */
private const val SuggestionMs = 260

/** The sheet under the suggestions and the bar while the address is edited. */
private val SuggestionSheetCornerFolded = 36.dp
/** With the list up, a sheet's full round top. */
private val SuggestionSheetCornerOpen = 44.dp
/** Air above the first suggestion, inside the sheet. */
private val SuggestionSheetTopInset = 14.dp
/** How far the sheet runs on below the bar: past the keyboard, off the screen. */
private val SuggestionSheetRunout = 700.dp
/** Reach of the soft shadow above the sheet's edge. */
private val SuggestionSheetShadow = 18.dp

/**
 * A pane in the bar: the glass the dock buttons wear too, with no shadow.
 */
@Composable
private fun Modifier.pane(shape: Shape, pageColor: Color, onGlass: Boolean = false): Modifier =
    glassFill(shape, pageColor = pageColor, onGlass = onGlass)

/** Height of the chrome's rows, without the air below the dock. */
internal fun pageBottomBand(navigationInset: Dp, minimal: Boolean = false): Dp =
    collapsedBarHeight(minimal) + barBottomGap(navigationInset)

/**
 * Height of the browser's chrome at rest, without the air below the dock: the
 * upper row and its gap normally, the dock alone in minimal mode.
 */
internal fun collapsedBarHeight(minimal: Boolean): Dp =
    if (minimal) TopGap + DockSide else TopGap + BarHeight + RowGap + DockSide

// MARK: - Page bottom fade

/** How tall the dissolve at the page's bottom edge is. The same 92 iOS uses. */
internal val PageBottomFadeHeight: Dp = 92.dp

/**
 * The page's last stretch, ramped into the chrome's colour so the page dissolves
 * into the bar and dock instead of ending on a hard line behind them (iOS
 * `PageBottomFade`). Weak until close to the edge: a page's last line stays
 * readable, and only the strip right above the chrome is covered.
 *
 * With a [backdrop] the page is also progressively blurred into the glass:
 * the captured band is drawn over the page with the same ramp as a mask, so
 * the two meet in a blur rather than in a flat colour.
 *
 * Paints no background of its own and takes no touches.
 */
@Composable
internal fun PageBottomFade(
    /** Read while drawing, so the ramp follows a page swipe without recomposing. */
    color: () -> Color,
    modifier: Modifier = Modifier,
    /** The page pixels behind the chrome, when a capture is available. */
    backdrop: GlassBackdrop? = null,
) {
    Box(
        modifier
            .fillMaxWidth()
            .height(PageBottomFadeHeight)
            .clearAndSetSemantics { },
    ) {
        if (backdrop != null) {
            GlassBackdropLayer(
                modifier = Modifier.matchParentSize(),
                backdrop = backdrop,
                tint = false,
                mask = Brush.verticalGradient(
                    *PageBottomFadeStops.map { (at, alpha) ->
                        at to Color.Black.copy(alpha = alpha * PageBottomFadeBlur)
                    }.toTypedArray(),
                ),
            )
        }
        Box(
            modifier = Modifier
                .matchParentSize()
                .drawBehind {
                    val wall = color()
                    drawRect(
                        Brush.verticalGradient(
                            *PageBottomFadeStops.map { (at, alpha) ->
                                at to wall.copy(alpha = alpha * PageBottomFadeVeil)
                            }.toTypedArray(),
                            startY = 0f,
                            endY = size.height,
                        ),
                    )
                },
        )
    }
}

/**
 * How much of the chrome's colour each step of the ramp carries. Eased in, so
 * the first half of the band barely shows and the page is only covered where
 * it meets the chrome.
 */
private val PageBottomFadeStops: Array<Pair<Float, Float>> = arrayOf(
    0f to 0f,
    0.25f to 0.04f,
    0.5f to 0.16f,
    0.72f to 0.45f,
    0.88f to 0.8f,
    1f to 1f,
)

/** How much of the captured page the dissolve prints, at the last stop. */
private const val PageBottomFadeBlur = 0.9f

/** How much of the chrome's colour the dissolve lays down at the last stop.
 *  Below 1 so the page meets the glass in the same blurred tone rather than
 *  under an opaque wall. */
private const val PageBottomFadeVeil = 0.72f

// MARK: - Swipe between pages

/** What the address bar needs for the swipe between pages. */
internal class PageSwipe(
    /** How far the page has moved, in pixels. */
    val offset: () -> Float,
    /** One page plus the gap: the distance a full swipe travels. */
    val span: () -> Float,
    val previous: PeekBar?,
    val next: PeekBar?,
    val onStart: () -> Unit,
    val onDrag: (Float) -> Unit,
    /** The finger let go, at this speed in pixels per second. */
    val onEnd: (Float) -> Unit,
    /** A pull upwards on the bar: the page follows the finger from the first point on. */
    val onPullStart: () -> Unit = {},
    /** How far the finger has moved since the pull took over, in window pixels. */
    val onPullChange: (Offset) -> Unit = {},
    val onPullEnd: (PagePullEnd) -> Unit = {},
)

/** How a pull upwards on the address bar ended. */
internal class PagePullEnd(
    val translation: Offset,
    /** Pixels per second; negative is upwards. */
    val velocity: Float,
    /** The system took the finger away. */
    val cancelled: Boolean,
)

/**
 * When a swipe on the address bar turns the page, as plain numbers so it can
 * be tested without a gesture. Mirrors the iOS `swipeGesture`: iOS compares
 * SwiftUI's predicted end translation against half the bar; the same question
 * is asked here from the finger's speed, so the rule reads the same on every
 * screen density (`1200 px/s` did not).
 */
internal object PageSwipeMotion {
    /**
     * The coast a released swipe is projected through, in seconds — the half
     * second SwiftUI's predicted end translation assumes.
     */
    const val CoastSeconds = 0.5f

    /**
     * Whether a swipe that has moved [movedPx] and is let go at [velocityPx]
     * turns the page: it passed half the page, or would have passed it with
     * the coast the finger's speed carries.
     */
    fun leaves(movedPx: Float, velocityPx: Float, spanPx: Float): Boolean {
        if (spanPx <= 0f) return false
        val half = spanPx * 0.5f
        if (abs(movedPx) > half) return true
        val projected = movedPx + velocityPx * CoastSeconds
        return abs(projected) > half && (projected < 0f) == (movedPx < 0f)
    }
}

/**
 * Which way a drag on the chrome is going, as plain numbers so it can be
 * tested without a gesture. The same rule the bar has always used: up (only
 * where the page may be pulled into the overview) unless the finger is mostly
 * sideways.
 */
internal object ChromeSwipe {
    enum class Drag { None, Sideways, Up }

    fun classify(dx: Float, dy: Float, allowsUp: Boolean): Drag {
        if (allowsUp && dy < 0f && abs(dy) > abs(dx)) return Drag.Up
        if (abs(dx) > abs(dy) * 1.2f) return Drag.Sideways
        return Drag.None
    }
}

/** How far up the menu sheet's row is pulled before the pages open, and how fast a shorter throw has to be. */
private val SheetNavPullDistance = 32.dp
private val SheetNavPullVelocity = 350.dp

/**
 * The page switch for the menu sheet's navigation row. Sideways it is the
 * bar's own: the page behind the sheet follows, and the sheet goes down once
 * the swipe turns the page. Upwards the page does not follow, as the sheet is
 * over it: past a short pull, or on a throw, the sheet goes down and the pages
 * open the way the dock's button opens them.
 */
@Composable
private fun sheetNavSwipe(
    swipe: PageSwipe,
    onOpenPages: () -> Unit,
    onCloseMenu: () -> Unit,
): PageSwipe {
    val density = LocalDensity.current
    val pullDistance = with(density) { SheetNavPullDistance.toPx() }
    val pullVelocity = with(density) { SheetNavPullVelocity.toPx() }
    var opened by remember { mutableStateOf(false) }
    fun openPages() {
        if (opened) return
        opened = true
        onCloseMenu()
        onOpenPages()
    }
    return PageSwipe(
        offset = swipe.offset,
        span = swipe.span,
        previous = swipe.previous,
        next = swipe.next,
        onStart = swipe.onStart,
        onDrag = swipe.onDrag,
        onEnd = { velocity ->
            val moved = swipe.offset()
            val target = if (moved < 0f) swipe.next else swipe.previous
            if (target != null && PageSwipeMotion.leaves(moved, velocity, swipe.span())) onCloseMenu()
            swipe.onEnd(velocity)
        },
        onPullStart = {},
        onPullChange = { moved -> if (-moved.y > pullDistance) openPages() },
        onPullEnd = { end -> if (!end.cancelled && end.velocity < -pullVelocity) openPages() },
    )
}

/** A neighbour's bar: what it shows when it is the real one. No address means the new page past the last one. */
internal data class PeekBar(
    val url: String?,
    val title: String,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
)

/** The bars beside this one wait off the edges and follow the finger. */
@Composable
private fun SwipeableNavBar(swipe: PageSwipe, bar: @Composable () -> Unit) {
    val current by rememberUpdatedState(swipe)
    var barWidth by remember { mutableIntStateOf(0) }
    val gap = with(LocalDensity.current) { BarPeekGap.toPx() }
    fun barOffset(): Float {
        val span = current.span()
        return if (span > 0f) current.offset() * (barWidth + gap) / span else current.offset()
    }
    SwipeTouchArea(
        swipe = swipe,
        allowsUp = true,
        modifier = Modifier.onSizeChanged { barWidth = it.width },
    ) {
        swipe.previous?.let { peek ->
            PeekNavBar(
                peek,
                Modifier.graphicsLayer {
                    translationX = barOffset() - (barWidth + gap)
                    alpha = if (current.offset() == 0f) 0f else 1f
                },
            )
        }
        swipe.next?.let { peek ->
            if (peek.url == null) {
                NewPagePill(
                    width = { (-barOffset() - gap).coerceAtLeast(0f) },
                    start = { barOffset() + barWidth + gap },
                )
            } else {
                PeekNavBar(
                    peek,
                    Modifier.graphicsLayer {
                        translationX = barOffset() + barWidth + gap
                        alpha = if (current.offset() == 0f) 0f else 1f
                    },
                )
            }
        }
        Box(Modifier.graphicsLayer { translationX = barOffset() }) { bar() }
    }
}

/**
 * The touch target the page switch is dragged on: the upper row normally, the
 * dock in minimal mode. A pull upwards is only read where the page may leave
 * into the overview ([allowsUp]); the dock passes `false`, so an upward drag
 * there does nothing and only sideways moves the page. The chrome under the
 * finger never moves itself.
 */
@Composable
private fun SwipeTouchArea(
    swipe: PageSwipe,
    allowsUp: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val current by rememberUpdatedState(swipe)
    var width by remember { mutableIntStateOf(0) }
    // The bar moves and shrinks under the finger during a pull, so the pull is
    // measured in window coordinates.
    val coordinates = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val gap = with(LocalDensity.current) { BarPeekGap.toPx() }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .onSizeChanged { width = it.width }
            .onGloballyPositioned { coordinates[0] = it }
            .pointerInput(allowsUp) {
                fun inWindow(position: Offset): Offset =
                    coordinates[0]?.takeIf { it.isAttached }?.localToRoot(position) ?: position
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var moved = Offset.Zero
                    val first = awaitTouchSlopOrCancellation(down.id) { change, over ->
                        moved = over
                        change.consume()
                    } ?: return@awaitEachGesture
                    val kind = ChromeSwipe.classify(moved.x, moved.y, allowsUp)
                    if (kind == ChromeSwipe.Drag.None) return@awaitEachGesture
                    val velocity = VelocityTracker()
                    if (kind == ChromeSwipe.Drag.Up) {
                        val origin = inWindow(first.position)
                        velocity.addPosition(first.uptimeMillis, origin)
                        current.onPullStart()
                        var last = Offset.Zero
                        var ended = false
                        try {
                            while (true) {
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                                if (change == null) {
                                    ended = true
                                    current.onPullEnd(PagePullEnd(last, 0f, cancelled = true))
                                    break
                                }
                                if (!change.pressed) {
                                    ended = true
                                    current.onPullEnd(PagePullEnd(last, velocity.calculateVelocity().y, cancelled = false))
                                    break
                                }
                                change.consume()
                                val here = inWindow(change.position)
                                velocity.addPosition(change.uptimeMillis, here)
                                last = here - origin
                                current.onPullChange(last)
                            }
                        } finally {
                            // The bar left the screen under the finger (the
                            // menu sheet's row, say): the page must not stay
                            // where the pull left it.
                            if (!ended) current.onPullEnd(PagePullEnd(last, 0f, cancelled = true))
                        }
                    } else {
                        velocity.addPosition(first.uptimeMillis, first.position)
                        current.onStart()
                        current.onDrag(moved.x * current.span() / (width + gap).coerceAtLeast(1f))
                        var ended = false
                        try {
                            while (true) {
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                                if (change == null) {
                                    ended = true
                                    current.onEnd(0f)
                                    break
                                }
                                if (!change.pressed) {
                                    ended = true
                                    current.onEnd(velocity.calculateVelocity().x)
                                    break
                                }
                                val amount = change.positionChange().x
                                change.consume()
                                velocity.addPosition(change.uptimeMillis, change.position)
                                current.onDrag(amount * current.span() / (width + gap).coerceAtLeast(1f))
                            }
                        } finally {
                            // The bar left the screen under the finger (the
                            // menu sheet's row closing, say): the page settles
                            // as on a release instead of staying half turned.
                            if (!ended) current.onEnd(0f)
                        }
                    }
                }
            },
    ) {
        content()
    }
}

/**
 * Past the last page there is nothing to show an address for: a pill opens in
 * the space the bar leaves behind, as wide as the finger has pulled it.
 */
@Composable
private fun NewPagePill(width: () -> Float, start: () -> Float) {
    val zen = LocalZenColors.current
    val icon = with(LocalDensity.current) { 20.dp.toPx() }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(BarHeight)
            .graphicsLayer { translationX = start() }
            .drawBehind {
                val radius = CornerRadius(20.dp.toPx())
                drawRoundRect(zen.lift, size = Size(width(), size.height), cornerRadius = radius)
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Icon(
            imageVector = Icons.Outlined.Add,
            contentDescription = null,
            tint = zen.ink.copy(alpha = 0.8f),
            modifier = Modifier
                .size(20.dp)
                .graphicsLayer {
                    translationX = (width() - icon) / 2
                    alpha = (width() / (90.dp.toPx())).coerceIn(0f, 1f)
                },
        )
    }
}

/**
 * The whole bar of the page coming in, drawn by the same code as the real one:
 * when the swipe ends, the real bar takes over without a visible change.
 */
@Composable
private fun PeekNavBar(peek: PeekBar, modifier: Modifier) {
    val zen = LocalZenColors.current
    Box(modifier) {
        NavBar(
            canGoBack = peek.canGoBack,
            canGoForward = peek.canGoForward,
            effectiveUrl = peek.url.orEmpty(),
            title = peek.title,
            isLoading = false,
            progress = 0f,
            onBack = {},
            onForward = {},
            onReload = {},
            onStop = {},
            onBeginAddressEdit = {},
            barColor = zen.lift,
        )
    }
}

/** Space between two bars while they slide past each other. */
private val BarPeekGap = 12.dp

/** The page count in a rounded square, the way Safari shows open tabs. */
@Composable
internal fun PageCountBadge(count: Int, color: Color) {
    val shape = RoundedCornerShape(7.dp)
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 23.dp, minHeight = 23.dp)
            .border(2.dp, color, shape)
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (count > 99) "99+" else count.toString(),
            style = ZenType.rounded(13, FontWeight.Bold),
            color = color,
            maxLines = 1,
        )
    }
}

// MARK: - Navigation bar

@Composable
private fun NavBar(
    canGoBack: Boolean,
    canGoForward: Boolean,
    effectiveUrl: String,
    /** An error page is shown: no connection to vouch for. */
    pageFailed: Boolean = false,
    title: String,
    isLoading: Boolean,
    progress: Float,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onReload: () -> Unit,
    onStop: () -> Unit,
    /** Long press on Reload: bypass the cache for this one load. */
    onHardReload: (() -> Unit)? = null,
    /** Long press on Reload: show the page once with blocking off, or null. */
    onReloadWithoutBlocking: (() -> Unit)? = null,
    onBeginAddressEdit: () -> Unit,
    barColor: Color,
    modifier: Modifier = Modifier,
) {
    val zen = LocalZenColors.current
    // However the load ends, the fill first reaches the end of the bar and
    // only then fades away.
    val fillWidth = remember { Animatable(0f) }
    val fillAlpha = remember { Animatable(0f) }
    val currentProgress by rememberUpdatedState(progress)
    LaunchedEffect(isLoading) {
        if (isLoading) {
            fillWidth.snapTo(0f)
            fillAlpha.snapTo(1f)
            snapshotFlow { currentProgress }.collectLatest { next ->
                if (next > fillWidth.value) fillWidth.animateTo(next, tween(250))
            }
        } else if (fillAlpha.value > 0f) {
            fillWidth.animateTo(1f, tween(280))
            fillAlpha.animateTo(0f, tween(300))
            fillWidth.snapTo(0f)
        }
    }
    Box(modifier = modifier.fillMaxWidth().pane(DockShape, barColor)) {
        // The page's own pixels, blurred, under the tint: the bar reads as a
        // pane of glass over the page rather than a plate on it.
        GlassBackdropLayer(Modifier.matchParentSize())
        // Loading fills the whole bar from the left, behind its controls.
        Box(
            modifier = Modifier
                .matchParentSize()
                .graphicsLayer { alpha = fillAlpha.value }
                .drawBehind {
                    drawRect(zen.ink.copy(alpha = 0.1f), size = size.copy(width = size.width * fillWidth.value))
                },
        )
        NavControls(
            canGoBack = canGoBack,
            canGoForward = canGoForward,
            effectiveUrl = effectiveUrl,
            pageFailed = pageFailed,
            title = title,
            isLoading = isLoading,
            onBack = onBack,
            onForward = onForward,
            onReload = onReload,
            onStop = onStop,
            onHardReload = onHardReload,
            onReloadWithoutBlocking = onReloadWithoutBlocking,
            onBeginAddressEdit = onBeginAddressEdit,
        )
    }
}

/**
 * The upper row's controls on their own: back and forward where they lead,
 * the address target, the reload or stop, and the domain over them. Shared by
 * the bar and, in minimal mode, the menu, so both read the same.
 */
@Composable
private fun NavControls(
    canGoBack: Boolean,
    canGoForward: Boolean,
    effectiveUrl: String,
    pageFailed: Boolean,
    title: String,
    isLoading: Boolean,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onReload: () -> Unit,
    onStop: () -> Unit,
    onHardReload: (() -> Unit)? = null,
    onReloadWithoutBlocking: (() -> Unit)? = null,
    onBeginAddressEdit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val zen = LocalZenColors.current
    // The row is at least the bar's own height, and taller when the domain's
    // line is: the label is the tallest thing in it, and at large text sizes it
    // must grow the bar rather than be drawn out of it.
    Box(modifier = modifier.fillMaxWidth().heightIn(min = BarHeight)) {
        // Back and forward only while they lead somewhere: most pages never
        // go forward, and the domain gets the room instead.
        Row(
            modifier = Modifier
                .matchParentSize()
                .padding(horizontal = BarPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            androidx.compose.animation.AnimatedVisibility(
                visible = canGoBack,
                enter = androidx.compose.animation.fadeIn(tween(200)),
                exit = androidx.compose.animation.fadeOut(tween(200)),
            ) {
                NavGlyph(
                    icon = Icons.AutoMirrored.Outlined.ArrowBack,
                    description = stringResource(R.string.browser_back),
                    // Off while it fades out, so a tap then does not close the page.
                    enabled = canGoBack,
                    onClick = onBack,
                )
            }
            androidx.compose.animation.AnimatedVisibility(
                visible = canGoForward,
                enter = androidx.compose.animation.fadeIn(tween(200)),
                exit = androidx.compose.animation.fadeOut(tween(200)),
            ) {
                NavGlyph(
                    icon = Icons.AutoMirrored.Outlined.ArrowForward,
                    description = stringResource(R.string.browser_forward),
                    enabled = canGoForward,
                    onClick = onForward,
                )
            }

            // The tap target. What it says is drawn over the whole bar below.
            val connection = connectionDescription(effectiveUrl, pageFailed)
            val name = when {
                title.isNotBlank() -> title
                effectiveUrl.isNotEmpty() -> addressDisplay(effectiveUrl)
                else -> stringResource(R.string.browser_search_placeholder)
            }
            Surface(
                onClick = onBeginAddressEdit,
                modifier = Modifier
                    .weight(1f)
                    .height(BarHeight - 12.dp)
                    // TalkBack hears the page's own name and the connection,
                    // while the eye gets the domain.
                    .semantics { contentDescription = listOfNotNull(name, connection).joinToString(", ") },
                shape = RoundedCornerShape(10.dp),
                color = Color.Transparent,
            ) {}

            NavGlyph(
                icon = if (isLoading) Icons.Outlined.Close else Icons.Outlined.Refresh,
                description = stringResource(
                    if (isLoading) R.string.browser_stop else R.string.browser_reload,
                ),
                enabled = true,
                onClick = if (isLoading) onStop else onReload,
                onLongClick = if (isLoading) null else onHardReload,
                onReloadWithoutBlocking = if (isLoading) null else onReloadWithoutBlocking,
            )
        }

        // Laid out on the whole bar from the buttons that show, not from the
        // address area's frame, so it moves in the same animation as they fade.
        val leading by androidx.compose.animation.core.animateDpAsState(
            targetValue = BarPadding + GlyphWidth * ((if (canGoBack) 1 else 0) + (if (canGoForward) 1 else 0)),
            animationSpec = tween(200),
            label = "domainLeading",
        )
        DomainLabel(
            text = when {
                effectiveUrl.isNotEmpty() -> addressDisplay(effectiveUrl)
                else -> stringResource(R.string.browser_search_placeholder)
            },
            symbol = domainSymbol(effectiveUrl, pageFailed),
            dimmed = effectiveUrl.isEmpty(),
            leadingInset = leading,
            // The reload is the bar's only trailing glyph: the menu lives in
            // the dock, and the address gets the room.
            trailingInset = BarPadding + GlyphWidth,
            // Not matchParentSize: the label decides the row's height, so a
            // large text size grows the bar instead of drawing the domain out
            // of its top and bottom.
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = BarHeight),
        )
    }
}

/** The bar's side padding and the width of one glyph slot in it. */
private val BarPadding = 6.dp
private val GlyphWidth = 34.dp

/** How long the fade is where a domain runs out of room. */
private val DomainFade = 28.dp

/**
 * The domain, in the middle of the whole bar as in Safari, so back appearing
 * beside it does not push it around; only when the buttons leave too little
 * room does it slide aside. A domain too long for its space fades out at its
 * end instead of breaking off with "…".
 */
@Composable
private fun DomainLabel(
    text: String,
    symbol: ImageVector?,
    dimmed: Boolean,
    leadingInset: Dp,
    trailingInset: Dp,
    modifier: Modifier = Modifier,
) {
    val zen = LocalZenColors.current
    val density = LocalDensity.current
    val leadingPx = with(density) { leadingInset.toPx() }
    val trailingPx = with(density) { trailingInset.toPx() }
    val fadePx = with(density) { DomainFade.toPx() }
    var overflows by remember { mutableStateOf(false) }
    Layout(
        content = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (symbol != null) {
                    Icon(
                        imageVector = symbol,
                        contentDescription = null,
                        tint = zen.ink.copy(alpha = 0.6f),
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                }
                Text(
                    text = text,
                    style = ZenType.rounded(16, FontWeight.SemiBold),
                    color = zen.ink.copy(alpha = if (dimmed) 0.55f else 1f),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        },
        modifier = modifier
            .clearAndSetSemantics {}
            .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
            .drawWithContent {
                val end = size.width - trailingPx
                clipRect(left = leadingPx, right = end) { this@drawWithContent.drawContent() }
                if (overflows) {
                    drawRect(
                        brush = Brush.horizontalGradient(
                            listOf(Color.Transparent, Color.Black),
                            startX = end - fadePx,
                            endX = end,
                        ),
                        topLeft = Offset(end - fadePx, 0f),
                        size = Size(fadePx, size.height),
                        blendMode = BlendMode.DstOut,
                    )
                }
            },
    ) { measurables, constraints ->
        val placeable = measurables.first().measure(Constraints())
        val width = constraints.maxWidth
        // As tall as the text, never less than the bar: the modifier's minimum
        // height is what keeps the resting height at BarHeight.
        val height = maxOf(constraints.minHeight, placeable.height)
        val area = (width - leadingPx - trailingPx).coerceAtLeast(0f)
        val over = placeable.width > area + 0.5f
        if (over != overflows) overflows = over
        val x = if (over) {
            leadingPx
        } else {
            ((width - placeable.width) / 2f).coerceIn(leadingPx, (width - trailingPx - placeable.width).coerceAtLeast(leadingPx))
        }
        layout(width, height) {
            placeable.place(x.roundToInt(), (height - placeable.height) / 2)
        }
    }
}

/** An open padlock for an unencrypted page, the magnifier for an empty one, nothing otherwise. */
private fun domainSymbol(effectiveUrl: String, pageFailed: Boolean): ImageVector? = when {
    effectiveUrl.isEmpty() -> Icons.Outlined.Search
    effectiveUrl.startsWith("http://") && !pageFailed -> Icons.Outlined.LockOpen
    else -> null
}

/** What the connection is, for TalkBack. A search or an error page says nothing. */
@Composable
private fun connectionDescription(effectiveUrl: String, pageFailed: Boolean): String? = when {
    pageFailed -> null
    effectiveUrl.startsWith("https://") -> stringResource(R.string.browser_connection_secure)
    effectiveUrl.startsWith("http://") -> stringResource(R.string.browser_connection_insecure)
    else -> null
}

/**
 * Icon-only glyph for the navigation bar: no chrome of its own. The ripple is
 * the platform's own, clipped to the glyph's circle, so no rounded square is
 * drawn under the icon. A glyph with a long press also opens its menu under
 * itself; the long press gets the platform's haptic feedback.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NavGlyph(
    icon: ImageVector,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
    /** The glyph's long-press action; null for a glyph without a menu. */
    onLongClick: (() -> Unit)? = null,
    /** The menu's second item, only where blocking is on for the site. */
    onReloadWithoutBlocking: (() -> Unit)? = null,
) {
    val zen = LocalZenColors.current
    val contentColor = zen.ink.copy(alpha = 0.8f)
    if (onLongClick == null) {
        IconButton(
            onClick = onClick,
            shapes = IconButtonDefaults.shapes(shape = CircleShape),
            modifier = Modifier.size(width = 34.dp, height = BarHeight - 12.dp),
            enabled = enabled,
            colors = IconButtonDefaults.iconButtonColors(
                containerColor = Color.Transparent,
                contentColor = contentColor,
                disabledContentColor = zen.ink.copy(alpha = 0.3f),
            ),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = description,
                modifier = Modifier.size(18.dp),
            )
        }
    } else {
        // A long press needs `combinedClickable`, which a native icon button
        // does not expose: the same look with the native ripple clipped round.
        var menuOpen by remember { mutableStateOf(false) }
        val longPressLabel = stringResource(R.string.browser_reload)
        Box {
            Box(
                modifier = Modifier
                    .size(width = 34.dp, height = BarHeight - 12.dp)
                    .clip(CircleShape)
                    .combinedClickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = ripple(color = contentColor),
                        onClick = onClick,
                        onLongClick = { menuOpen = true },
                        onLongClickLabel = longPressLabel,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = description,
                    tint = if (enabled) contentColor else zen.ink.copy(alpha = 0.3f),
                    modifier = Modifier.size(18.dp),
                )
            }
            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
            ) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.browser_reload_hard)) },
                    leadingIcon = { Icon(Icons.Outlined.Refresh, contentDescription = null) },
                    onClick = {
                        menuOpen = false
                        onLongClick()
                    },
                )
                if (onReloadWithoutBlocking != null) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.browser_reload_without_blocking)) },
                        leadingIcon = { Icon(Icons.Outlined.Shield, contentDescription = null) },
                        onClick = {
                            menuOpen = false
                            onReloadWithoutBlocking()
                        },
                    )
                }
            }
        }
    }
}

// MARK: - Dock

@Composable
private fun Dock(
    modifier: Modifier = Modifier,
    ink: Color,
    pageCount: Int,
    onOpenPages: () -> Unit,
    /** The spaces lie behind the browser: the middle opens a new page. */
    leavesToSpaces: Boolean = false,
    onNewPage: () -> Unit = {},
    onClose: () -> Unit,
    /** The page menu is open above the bar. */
    menuOpen: Boolean = false,
    onToggleMenu: () -> Unit = {},
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = DockInset),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val zen = LocalZenColors.current
        val pagesDescription = pluralStringResource(R.plurals.browser_page_count, pageCount, pageCount)
        Surface(
            onClick = onOpenPages,
            modifier = Modifier
                .size(DockSide)
                .glassFill(DockShape)
                .semantics { contentDescription = pagesDescription },
            shape = DockShape,
            color = Color.Transparent,
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                GlassBackdropLayer(Modifier.matchParentSize())
                PageCountBadge(count = pageCount, color = ink.copy(alpha = 0.8f))
            }
        }

        Spacer(Modifier.weight(1f))

        // A new page, on a page and over the overview alike: the dock reads
        // the same in both, so nothing trades places. Without the drawer there
        // is no way out elsewhere: the middle stays the way out.
        if (leavesToSpaces) {
            DockButton(
                icon = Icons.Outlined.Add,
                description = stringResource(R.string.kept_new_page),
                tint = ink,
                width = CloseWidth,
                height = CloseHeight,
                onClick = onNewPage,
            )
        } else {
            LeaveBrowserButton(ink = ink, onClick = onClose)
        }

        Spacer(Modifier.weight(1f))

        // The page's own menu, as iOS keeps it in the dock: the address bar
        // hands the ellipsis over so the address gets the room. A browser
        // without the spaces behind it still ends on its way out.
        if (leavesToSpaces) {
            DockButton(
                icon = Icons.Outlined.MoreVert,
                description = stringResource(
                    if (menuOpen) R.string.browser_close_menu else R.string.browser_more,
                ),
                tint = ink,
                onClick = onToggleMenu,
            )
        } else {
            LeaveBrowserButton(ink = ink, onClick = onClose)
        }
    }
}

/** The way out of the browser, under the right thumb. */
@Composable
private fun LeaveBrowserButton(ink: Color, onClick: () -> Unit) {
    DockButton(
        icon = Icons.Outlined.Close,
        description = stringResource(R.string.browser_close),
        tint = ink,
        onClick = onClick,
    )
}

/**
 * The overview's controls, drawn exactly where the browser's dock has its own.
 * A long press on the plus closes everything. With the spaces behind the
 * browser the row ends on them, where a browser without one ends on its close.
 */
@Composable
internal fun OverviewDock(
    onNewPage: () -> Unit,
    onOpenHistory: () -> Unit,
    onPlusLongPress: () -> Unit,
    onLeave: () -> Unit,
    /** The spaces lie behind the browser: the way out goes to them. */
    leavesToSpaces: Boolean = false,
    plusMenu: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val zen = LocalZenColors.current
    val navigationInset = dockNavigationInset()

    /** A tap opens a new page, a long press closes everything. */
    val plus: @Composable () -> Unit = {
        Box {
            DockButton(
                icon = Icons.Outlined.Add,
                description = stringResource(R.string.kept_new_page),
                tint = zen.ink,
                onLongClick = onPlusLongPress,
                // The same label the custom action carries: a long press is
                // invisible to TalkBack, so the action has to be listed.
                onLongClickLabel = stringResource(R.string.kept_close_all_label),
                // The overview's plus is a little wider than a page's: 100×46
                // like iOS, so three even buttons sit centred.
                width = OverviewPlusWidth,
                height = OverviewPlusHeight,
                onClick = onNewPage,
            )
            plusMenu()
        }
    }

    Row(
        modifier = modifier
            // The same column as the browser bar on a wide screen.
            .widthIn(max = ZenLayout.MaxContentWidth + 32.dp)
            .fillMaxWidth()
            .padding(
                start = 16.dp + DockInset,
                end = 16.dp + DockInset,
                bottom = barBottomGap(navigationInset) + RowGap,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DockButton(
            icon = Icons.Outlined.Inventory2,
            description = stringResource(R.string.archive_title),
            tint = zen.ink,
            onClick = onOpenHistory,
        )
        Spacer(Modifier.weight(1f))
        if (leavesToSpaces) {
            // The spaces lie behind the browser: only three buttons, the plus
            // exactly centred between history and the laptop.
            plus()
            Spacer(Modifier.weight(1f))
            DockButton(
                icon = Icons.Outlined.Laptop,
                description = "Show spaces",
                tint = zen.ink,
                onClick = onLeave,
            )
        } else {
            DockButton(
                icon = Icons.Outlined.Close,
                description = stringResource(R.string.browser_close),
                tint = zen.ink,
                width = CloseWidth,
                height = CloseHeight,
                onClick = onLeave,
            )
            Spacer(Modifier.weight(1f))
            plus()
            Spacer(Modifier.weight(1f))
            LeaveBrowserButton(ink = zen.ink, onClick = onLeave)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DockButton(
    icon: ImageVector,
    description: String,
    tint: Color,
    width: Dp = DockSide,
    height: Dp = DockSide,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val zen = LocalZenColors.current
    val content: @Composable () -> Unit = {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            GlassBackdropLayer(Modifier.matchParentSize())
            Icon(
                imageVector = icon,
                contentDescription = description,
                tint = tint.copy(alpha = 0.8f),
                modifier = Modifier.size(20.dp),
            )
        }
    }
    if (onLongClick == null) {
        // A native Material surface: the theme's ripple and press motion.
        Surface(
            onClick = onClick,
            modifier = modifier.size(width, height).glassFill(DockShape),
            shape = DockShape,
            color = Color.Transparent,
            content = content,
        )
    } else {
        // The overview's plus also has a long press, which a Material surface
        // does not expose: the same look with the theme's press and ripple.
        val source = remember { MutableInteractionSource() }
        Box(
            modifier = modifier
                .size(width, height)
                .rowPressFeedback(source)
                .glassFill(DockShape)
                .combinedClickable(
                    interactionSource = source,
                    indication = ripple(color = zen.ink),
                    onClick = onClick,
                    onLongClick = onLongClick,
                    onLongClickLabel = onLongClickLabel,
                )
                // TalkBack only finds a long press by holding the finger
                // down. The same action as its own entry makes it reachable
                // from the actions list as well.
                .then(
                    if (onLongClickLabel != null) {
                        Modifier.semantics {
                            customActions = listOf(
                                CustomAccessibilityAction(onLongClickLabel) {
                                    onLongClick()
                                    true
                                },
                            )
                        }
                    } else {
                        Modifier
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            content()
        }
    }
}

// MARK: - Suggestions

/**
 * The address list on the sheet the bar sits on: only the rows, in the app's
 * own row metrics.
 *
 * One list, keyed by what each row says: the model puts the pages from the
 * history first and appends the engine's phrases, so a row that stays is not
 * rebuilt when an answer changes the rows around it.
 */
@Composable
private fun SuggestionPanel(
    rows: List<AddressSuggestion>,
    motionMs: Int,
    onSelectVisit: (BrowserVisit) -> Unit,
    onSelect: (String) -> Unit,
    onComplete: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    // The list can outgrow the space over the keyboard, so it scrolls inside
    // the sheet instead of pushing the bar off the screen. The sheet's own
    // height follows the row count instead of jumping when an answer brings a
    // longer list.
    Column(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(animationSpec = tween(motionMs))
            .verticalScroll(rememberScrollState())
            .padding(top = 4.dp, bottom = 4.dp),
    ) {
        rows.forEachIndexed { index, row ->
            key(row.id) {
                SuggestionRowFade(tween(motionMs)) {
                    SuggestionRow(
                        row = row,
                        last = index == rows.lastIndex,
                        onSelectVisit = onSelectVisit,
                        onSelect = onSelect,
                        onComplete = onComplete,
                    )
                }
            }
        }
    }
}

/** A row fades in on its own, so a longer answer does not pop a row in whole. */
@Composable
private fun SuggestionRowFade(motion: FiniteAnimationSpec<Float>, content: @Composable () -> Unit) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    AnimatedVisibility(visible = shown, enter = fadeIn(animationSpec = motion)) {
        content()
    }
}

/**
 * One line per row: a page prints only its name, a search its phrase. The
 * arrow on the right puts the row into the field without opening it, as in
 * most browsers. A row has no pressed look at all: what is tapped looks the
 * same until it acts.
 */
@Composable
private fun SuggestionRow(
    row: AddressSuggestion,
    last: Boolean,
    onSelectVisit: (BrowserVisit) -> Unit,
    onSelect: (String) -> Unit,
    onComplete: (String) -> Unit,
) {
    val zen = LocalZenColors.current
    val visit = row.visit
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { if (visit != null) onSelectVisit(visit) else onSelect(row.text) },
                )
                .heightIn(min = 44.dp)
                .padding(start = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                if (visit != null) {
                    Favicon(urlString = visit.url, size = 18.dp)
                } else {
                    Icon(
                        imageVector = Icons.Outlined.Search,
                        contentDescription = null,
                        tint = zen.ink45,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            Text(
                text = row.text,
                style = ZenType.rounded(16, FontWeight.Medium),
                color = zen.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            // The arrow's slot, on top of the row, so its own tap wins.
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { onComplete(visit?.displayAddress ?: row.text) },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.ArrowOutward,
                    contentDescription = stringResource(R.string.browser_complete_suggestion),
                    tint = zen.ink50,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        if (!last) {
            Box(
                Modifier
                    .padding(start = 48.dp, end = 16.dp)
                    .fillMaxWidth()
                    .height(0.5.dp)
                    .background(zen.separator),
            )
        }
    }
}

// MARK: - Composer

@Composable
private fun ComposerBar(
    addressText: TextFieldValue,
    onAddressTextChange: (TextFieldValue) -> Unit,
    focusRequester: FocusRequester,
    onAddressFocusedChange: (Boolean) -> Unit,
    onSubmitAddress: (String) -> Unit,
    onCancel: () -> Unit,
    barColor: Color,
    isPrivate: Boolean?,
    onTogglePrivate: () -> Unit,
) {
    val zen = LocalZenColors.current
    // The composer is composed by the address state, so its field reports
    // `false` once before the screen's focus request lands. Only a loss after a
    // real gain ends the edit: tapping the page takes the keyboard away, and
    // the bar must close the editor the way Cancel does instead of staying an
    // editor without a keyboard.
    var hadFocus by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pane(DockShape, barColor, onGlass = true)
            .padding(horizontal = 6.dp)
            .height(BarHeight),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Left: leave the field. Android browsers put the way back here, and
        // keep the trailing side for clearing the text.
        IconButton(
            onClick = onCancel,
            shapes = IconButtonDefaults.shapes(shape = CircleShape),
            modifier = Modifier.size(32.dp),
            colors = IconButtonDefaults.iconButtonColors(
                containerColor = Color.Transparent,
                contentColor = zen.ink.copy(alpha = 0.8f),
            ),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                contentDescription = stringResource(R.string.common_cancel),
                modifier = Modifier.size(18.dp),
            )
        }
        BasicTextField(
            value = addressText,
            onValueChange = onAddressTextChange,
            singleLine = true,
            textStyle = ZenType.rounded(16, FontWeight.Medium).copy(color = zen.ink),
            cursorBrush = SolidColor(zen.ink),
            keyboardOptions = KeyboardOptions(
                imeAction = ImeAction.Go,
                keyboardType = KeyboardType.Uri,
                autoCorrectEnabled = false,
            ),
            keyboardActions = KeyboardActions(onGo = { onSubmitAddress(addressText.text) }),
            modifier = Modifier
                .weight(1f)
                .focusRequester(focusRequester)
                // Only a focus *gain* is reported: the composer is composed by
                // the address state, so its first attach reports `false` and
                // would close the field again on the same frame. Closing is
                // explicit (Cancel, submit, back).
                .onFocusChanged { focus ->
                    if (focus.isFocused) {
                        hadFocus = true
                        onAddressFocusedChange(true)
                    } else if (hadFocus) {
                        // Losing the focus ends the edit; a submit that clears
                        // the focus itself has loaded the address already.
                        onAddressFocusedChange(false)
                    }
                },
            decorationBox = { innerTextField ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (addressText.text.isEmpty()) {
                        Text(
                            text = stringResource(R.string.browser_search_placeholder),
                            style = ZenType.rounded(16, FontWeight.Medium),
                            color = zen.ink.copy(alpha = 0.5f),
                            maxLines = 1,
                        )
                    }
                    innerTextField()
                }
            },
        )
        if (addressText.text.isNotEmpty()) {
            IconButton(
                onClick = { onAddressTextChange(TextFieldValue("", selection = TextRange.Zero)) },
                shapes = IconButtonDefaults.shapes(shape = CircleShape),
                modifier = Modifier.size(32.dp),
                colors = IconButtonDefaults.iconButtonColors(
                    containerColor = Color.Transparent,
                    contentColor = zen.ink.copy(alpha = 0.55f),
                ),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Cancel,
                    contentDescription = stringResource(R.string.browser_clear_search),
                    modifier = Modifier.size(18.dp),
                )
            }
        } else if (isPrivate != null) {
            // Nothing typed into a new page yet: the clear button's slot
            // chooses whether the page opens private.
            PrivateToggle(isPrivate = isPrivate, onToggle = onTogglePrivate)
        }
    }
}

/**
 * Open eyes for a normal page; lowered lids once it is private. The field is
 * short, so no label: the private page says so behind it.
 */
@Composable
private fun PrivateToggle(isPrivate: Boolean, onToggle: () -> Unit) {
    val zen = LocalZenColors.current
    val label = stringResource(R.string.browser_incognito)
    val hint = stringResource(R.string.browser_incognito_hint)
    Row(
        modifier = Modifier
            .heightIn(min = 40.dp)
            .clip(CircleShape)
            .toggleable(value = isPrivate, role = Role.Switch, onValueChange = { onToggle() })
            .semantics { contentDescription = "$label. $hint" }
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = if (isPrivate) painterResource(R.drawable.ic_incognito) else rememberVectorPainter(EyesIcons.Open),
            contentDescription = null,
            tint = zen.ink.copy(alpha = if (isPrivate) 0.8f else 0.45f),
            modifier = Modifier.size(20.dp),
        )
    }
}
