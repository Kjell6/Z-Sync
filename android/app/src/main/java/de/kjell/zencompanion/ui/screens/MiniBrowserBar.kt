package de.kjell.zencompanion.ui.screens

import androidx.compose.foundation.layout.tappableElement
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import de.kjell.zencompanion.ui.components.EyesIcons
import de.kjell.zencompanion.ui.components.GlassBackdrop
import de.kjell.zencompanion.ui.components.GlassBackdropLayer
import de.kjell.zencompanion.ui.components.LocalChromeGlass
import de.kjell.zencompanion.ui.components.MenuChromeBlur
import de.kjell.zencompanion.ui.components.glassFill
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.painterResource
import de.kjell.zencompanion.ui.theme.ZenLayout
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.animation.AnimatedContent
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
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Laptop
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.ArrowOutward
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.FormatSize
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Laptop
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Print
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Icon
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.kjell.zencompanion.R
import de.kjell.zencompanion.data.BrowserVisit
import de.kjell.zencompanion.data.SitePermission
import de.kjell.zencompanion.data.SitePermissionChoice
import de.kjell.zencompanion.data.SitePermissionStore
import de.kjell.zencompanion.data.SitePermissions
import de.kjell.zencompanion.data.SiteTranslationRule
import de.kjell.zencompanion.data.SiteTranslationRules
import de.kjell.zencompanion.data.SiteTranslationRulesStore
import de.kjell.zencompanion.data.BlockCategory
import de.kjell.zencompanion.data.ContentBlockingSettings
import de.kjell.zencompanion.data.SaveKind
import de.kjell.zencompanion.data.blockingSiteKey
import de.kjell.zencompanion.ui.browser.AddressSuggestion
import de.kjell.zencompanion.ui.browser.BlockingCard
import de.kjell.zencompanion.ui.browser.MiniBrowserViewModel
import de.kjell.zencompanion.ui.browser.MiniBrowserZoom
import de.kjell.zencompanion.ui.components.Favicon
import de.kjell.zencompanion.ui.browser.translation.PageTranslationState
import de.kjell.zencompanion.ui.motion.rememberReducedMotion
import de.kjell.zencompanion.ui.sheets.icon
import de.kjell.zencompanion.ui.sheets.title
import de.kjell.zencompanion.ui.theme.LocalMenuCardStyle
import de.kjell.zencompanion.ui.theme.LocalZenColors
import de.kjell.zencompanion.ui.theme.MenuCardStyle
import de.kjell.zencompanion.ui.theme.ZenListCardCorner
import de.kjell.zencompanion.ui.theme.ZenListCardShape
import de.kjell.zencompanion.ui.theme.ZenListGroup
import de.kjell.zencompanion.ui.theme.ZenLoadingIndicator
import de.kjell.zencompanion.ui.theme.ZenMenu
import de.kjell.zencompanion.ui.theme.ZenMenuCheck
import de.kjell.zencompanion.ui.theme.ZenMenuGroup
import de.kjell.zencompanion.ui.theme.ZenMenuItem
import de.kjell.zencompanion.ui.theme.ZenSelectableMenuItem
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
/** The menu's quick actions wear the Settings card's corner, like the menu
 *  groups above them: one card look inside the panel. */
private val TileShape = ZenListCardShape

private val BarHeight = 44.dp
private val DockSide = 44.dp
private val CloseWidth = 92.dp
private val CloseHeight = 42.dp
/** The overview's plus: the same 100×46 as iOS. */
private val OverviewPlusWidth = 100.dp
private val OverviewPlusHeight = 46.dp
private val TileHeight = 60.dp
private val RowGap = 8.dp
/** The air between the page menu's cards: Settings' own top-level gap. The
 *  menu's panel is inset less than a settings page, so the same 20 dp keeps
 *  the cards as plainly apart as the sheets' groups. */
private val MenuCardGap = 20.dp

/**
 * The system font scale at which a menu row stops keeping its label and its
 * control on one line.
 *
 * The label grows with the user's text size and the control does not, while
 * the row's trailing slot has only the room the card leaves. Past this point
 * the control moves into the label's own slot, where it is measured with the
 * label and cannot be pushed out of the card. Android's text sizes step 85,
 * 100, 115, 130, 150 and 200%: 130% is the first rung where the desktop-site
 * row and the zoom readout no longer fit at every phone width.
 */
internal const val MenuLargeTextFontScale = 1.3f

/** Whether the page menu lays its rows out for large system text. */
internal fun menuAdaptsToLargeText(fontScale: Float): Boolean =
    fontScale >= MenuLargeTextFontScale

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
     * Minimal mode: the upper row is gone with a page on screen, and its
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
    /** With "Keep only chosen pages" on, the menu offers Keep. */
    showsKeep: Boolean,
    isKept: Boolean,
    canKeep: Boolean,
    onToggleKeep: () -> Unit,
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
    /** False while no page is showing, or the reader covers it. */
    canPrint: Boolean,
    onPrint: () -> Unit,
    onPickSuggestion: (String) -> Unit,
    onPickVisit: (BrowserVisit) -> Unit,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onReload: () -> Unit,
    onStop: () -> Unit,
    onCopyLink: () -> Unit,
    onFind: () -> Unit,
    onShare: () -> Unit,
    onOpenExternal: () -> Unit,
    /** The browser's downloads list. */
    onOpenDownloads: () -> Unit,
    onPin: () -> Unit,
    /** What the card at the top of the menu says. */
    blockingCard: BlockingCard,
    onBlockingCard: () -> Unit,
    /** The site's own switches, on the menu's second page. */
    blockingSettings: ContentBlockingSettings,
    blockingHost: String?,
    onSiteBlockingChange: (BlockCategory, Boolean) -> Unit,
    /** The page's translation, as the menu shows it. */
    translation: PageTranslationState,
    /** False when this WebView can't talk to the page script at all. */
    canTranslatePage: Boolean,
    onTranslateRow: () -> Unit,
    /** The site's new translation rule, for the page that is open. */
    onTranslationRuleChange: (SiteTranslationRule) -> Unit = {},
    /** The page's own color, nudged: the profile for the bar's picture of it. */
    barColor: Color,
    modifier: Modifier = Modifier,
) {
    val zen = LocalZenColors.current

    val motion = MaterialTheme.motionScheme
    // The suggestions and the bar sit on one sheet that is up for as long as
    // the address is edited: it runs from edge to edge and on under the
    // keyboard, so the keys sit in it like in a system sheet instead of the
    // list floating above them. Without suggestions it folds down to just
    // behind the bar, and opens its top corners as the list arrives.
    val sheetCorner by animateDpAsState(
        targetValue = if (state.suggestionRows.isEmpty()) {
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
        // The open menu is its own layer: it floats over the page, above the
        // bar, and leaves the bar and the page where they are.
        AnimatedVisibility(
            visible = state.menuExpanded,
            // Shares the column with the bar, which is measured first, so a
            // tall menu scrolls instead of pushing the bar off the screen.
            modifier = Modifier.weight(1f, fill = false),
            enter = fadeIn(motion.fastEffectsSpec()) +
                scaleIn(motion.fastSpatialSpec(), initialScale = 0.92f, transformOrigin = MenuGrowOrigin),
            exit = fadeOut(motion.fastEffectsSpec()) +
                scaleOut(motion.fastSpatialSpec(), targetScale = 0.92f, transformOrigin = MenuGrowOrigin),
        ) {
            Surface(
                modifier = Modifier
                    .widthIn(max = ZenLayout.MaxContentWidth + 24.dp)
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, bottom = RowGap)
                    .glassFill(
                        RoundedCornerShape(28.dp),
                        fallback = MaterialTheme.colorScheme.surface,
                    ),
                shape = RoundedCornerShape(28.dp),
                color = Color.Transparent,
                shadowElevation = 12.dp,
            ) {
                Box {
                    // The panel floats over the page: the captured page band
                    // is its ground, blurred harder than the bar's.
                    GlassBackdropLayer(Modifier.matchParentSize(), blur = MenuChromeBlur)
                    // The menu's cards inside the panel: the Settings card look
                    // — its 26 dp corner and one flat fill, no rim. A rim would
                    // draw a second floating edge inside the glass and read as
                    // exactly the outline the menu is meant to lose.
                    CompositionLocalProvider(
                        LocalMenuCardStyle provides MenuCardStyle(
                            corner = ZenListCardCorner,
                            containerColor = pageMenuCardFill(),
                        ),
                        // Inside the panel there is no page to sample: the
                        // minimal-mode row is lift on glass, never glass on glass.
                        LocalChromeGlass provides LocalChromeGlass.current?.copy(backdrop = null),
                    ) {
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(8.dp),
                ) {
                        // One menu, two pages: the tools, and the site's own switches.
                        // The swap happens inside the same menu, so Site Settings never
                        // opens as a second sheet on top of it. Every page is a set of
                        // Expressive menu groups (MenuChrome), the same system the rest
                        // of the app's menus use.
                        AnimatedContent(
                            targetState = state.menuSiteSettings && blockingHost != null,
                            transitionSpec = {
                                fadeIn(tween(MenuPageFadeMs)) togetherWith fadeOut(tween(MenuPageFadeMs))
                            },
                            label = "menuPage",
                        ) { showSiteSettings ->
                            if (showSiteSettings && blockingHost != null) {
                                SiteSettingsMenuPage(
                                    host = blockingHost,
                                    settings = blockingSettings,
                                    onBack = viewModel::closeSiteSettings,
                                    onChange = onSiteBlockingChange,
                                    permissions = permissions,
                                    translationRules = translationRules,
                                    showsTranslation = canTranslatePage,
                                    onTranslationRuleChange = onTranslationRuleChange,
                                )
                            } else {
                                ExpandedMenu(
                                    state = state,
                                    viewModel = viewModel,
                                    hidesTopBar = hidesTopBar,
                                    canGoBack = state.canGoBack || canReturnToOpener,
                                    canGoForward = state.canGoForward,
                                    effectiveUrl = effectiveUrl,
                                    pageFailed = state.pageError != null,
                                    title = state.currentTitle,
                                    isLoading = state.isLoading,
                                    barColor = barColor,
                                    onBack = if (state.canGoBack) onBack else onReturnToOpener,
                                    onForward = onForward,
                                    onReload = onReload,
                                    onStop = onStop,
                                    onBeginAddressEdit = onBeginAddressEdit,
                                    showsKeep = showsKeep,
                                    isKept = isKept,
                                    canKeep = canKeep,
                                    onToggleKeep = onToggleKeep,
                                    signedIn = signedIn,
                                    canSendToDevice = canSendToDevice,
                                    onSendToDevice = onSendToDevice,
                                    canPin = canPin,
                                    canPrint = canPrint,
                                    onPrint = onPrint,
                                    onCopyLink = onCopyLink,
                                    onFind = onFind,
                                    onShare = onShare,
                                    onOpenExternal = onOpenExternal,
                                    onOpenDownloads = onOpenDownloads,
                                    onPin = onPin,
                                    blockingCard = blockingCard,
                                    onBlockingCard = onBlockingCard,
                                    translation = translation,
                                    canTranslatePage = canTranslatePage,
                                    onTranslateRow = onTranslateRow,
                                )
                            }
                        }
                }
                    }
                }
            }
        }

        // Part of the address editing state, on the same sheet as the bar: the
        // list grows up out of it and goes away with the field. It keeps each
        // row's identity, so an answer that arrives only adds rows to what is
        // already on screen.
        val suggestionMs = if (rememberReducedMotion()) 0 else SuggestionMs
        AnimatedVisibility(
            visible = state.isAddressFocused && state.suggestionRows.isNotEmpty(),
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
                    // Minimal mode: the loading fill above the dock, with the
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
                        // Minimal mode: the dock is the only chrome, so the page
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
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                            if (change == null) {
                                current.onPullEnd(PagePullEnd(last, 0f, cancelled = true))
                                break
                            }
                            if (!change.pressed) {
                                current.onPullEnd(PagePullEnd(last, velocity.calculateVelocity().y, cancelled = false))
                                break
                            }
                            change.consume()
                            val here = inWindow(change.position)
                            velocity.addPosition(change.uptimeMillis, here)
                            last = here - origin
                            current.onPullChange(last)
                        }
                    } else {
                        velocity.addPosition(first.uptimeMillis, first.position)
                        current.onStart()
                        current.onDrag(moved.x * current.span() / (width + gap).coerceAtLeast(1f))
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                            if (change == null) {
                                current.onEnd(0f)
                                break
                            }
                            if (!change.pressed) {
                                current.onEnd(velocity.calculateVelocity().x)
                                break
                            }
                            val amount = change.positionChange().x
                            change.consume()
                            velocity.addPosition(change.uptimeMillis, change.position)
                            current.onDrag(amount * current.span() / (width + gap).coerceAtLeast(1f))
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

/** Icon-only glyph for the navigation bar: no chrome of its own. */
@Composable
private fun NavGlyph(
    icon: ImageVector,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val zen = LocalZenColors.current
    IconButton(
        onClick = onClick,
        shapes = IconButtonDefaults.shapes(shape = RoundedCornerShape(10.dp)),
        modifier = Modifier.size(width = 34.dp, height = BarHeight - 12.dp),
        enabled = enabled,
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = Color.Transparent,
            contentColor = zen.ink.copy(alpha = 0.8f),
            disabledContentColor = zen.ink.copy(alpha = 0.3f),
        ),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            modifier = Modifier.size(18.dp),
        )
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

// MARK: - Menu

@Composable
private fun ExpandedMenu(
    state: MiniBrowserViewModel.State,
    viewModel: MiniBrowserViewModel,
    /** Minimal mode: the upper row's controls move here, as the last row. */
    hidesTopBar: Boolean,
    canGoBack: Boolean,
    canGoForward: Boolean,
    effectiveUrl: String,
    pageFailed: Boolean,
    title: String,
    isLoading: Boolean,
    /** The upper row's own fill, so its bar is reused with the same look. */
    barColor: Color,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onReload: () -> Unit,
    onStop: () -> Unit,
    onBeginAddressEdit: () -> Unit,
    signedIn: Boolean,
    canSendToDevice: Boolean,
    onSendToDevice: () -> Unit,
    showsKeep: Boolean,
    isKept: Boolean,
    canKeep: Boolean,
    onToggleKeep: () -> Unit,
    canPin: Boolean,
    canPrint: Boolean,
    onPrint: () -> Unit,
    onCopyLink: () -> Unit,
    onFind: () -> Unit,
    onShare: () -> Unit,
    onOpenExternal: () -> Unit,
    onOpenDownloads: () -> Unit,
    onPin: () -> Unit,
    blockingCard: BlockingCard,
    onBlockingCard: () -> Unit,
    translation: PageTranslationState,
    canTranslatePage: Boolean,
    onTranslateRow: () -> Unit,
) {
    val zen = LocalZenColors.current
    val showsBlocking = blockingCard != BlockingCard.Hidden
    // Large system text: a row's control moves in with its label instead of
    // sitting in the trailing slot, which has no width left to give.
    val largeText = menuAdaptsToLargeText(LocalDensity.current.fontScale)
    // The groups round their own ends, so the count is the number of groups
    // actually drawn: the first and last read as the ends of the menu.
    val toolsGroup = if (showsBlocking) 1 else 0
    val siteGroup = toolsGroup + 1
    val groupCount = siteGroup + 1

    Column(
        modifier = Modifier.fillMaxWidth(),
    ) {
        // At the top: the menu grows up from the bar, so this is the far end,
        // where Arc keeps the same status at the bottom of its sheet.
        if (showsBlocking) {
            ZenMenuGroup(index = 0, count = groupCount) {
                BlockingCardItem(card = blockingCard, onClick = onBlockingCard)
            }
            Spacer(Modifier.height(MenuCardGap))
        }

        // The page tools: one menu group, so the rows round off together and
        // morph under the finger like every other menu in the app.
        val showsTranslate = canTranslatePage
        var toolIndex = 0
        val keepIndex = if (showsKeep) toolIndex++ else -1
        val copyIndex = toolIndex++
        val sendIndex = if (canSendToDevice) toolIndex++ else -1
        val readerIndex = toolIndex++
        val translateIndex = if (showsTranslate) toolIndex++ else -1
        val printIndex = toolIndex++
        val desktopIndex = toolIndex++
        val zoomIndex = toolIndex++
        val toolCount = toolIndex
        ZenMenuGroup(index = toolsGroup, count = groupCount) {
            if (showsKeep) {
                ZenMenuItem(
                    text = {
                        Text(stringResource(if (isKept) R.string.browser_kept else R.string.browser_keep_page))
                    },
                    onClick = onToggleKeep,
                    index = keepIndex,
                    count = toolCount,
                    leadingIcon = {
                        Icon(
                            imageVector = if (isKept) Icons.Outlined.Bookmark else Icons.Outlined.BookmarkBorder,
                            contentDescription = null,
                        )
                    },
                    enabled = canKeep,
                )
            }
            ZenMenuItem(
                text = {
                    Text(
                        stringResource(
                            if (state.copyConfirmed) R.string.browser_copied else R.string.browser_copy_link,
                        ),
                    )
                },
                onClick = onCopyLink,
                index = copyIndex,
                count = toolCount,
                // Copied: the glyph turns into the checkmark the iOS menu
                // shows, beside the label that already says so.
                leadingIcon = {
                    Icon(
                        imageVector = if (state.copyConfirmed) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                        contentDescription = null,
                    )
                },
            )
            if (canSendToDevice) {
                ZenMenuItem(
                    text = { Text(stringResource(R.string.send_tab_title)) },
                    onClick = onSendToDevice,
                    index = sendIndex,
                    count = toolCount,
                    leadingIcon = { Icon(Icons.Outlined.Devices, contentDescription = null) },
                )
            }
            ZenMenuItem(
                text = { Text(stringResource(R.string.browser_reader)) },
                onClick = viewModel::toggleReader,
                index = readerIndex,
                count = toolCount,
                leadingIcon = { Icon(Icons.Outlined.Description, contentDescription = null) },
                trailingContent = {
                    when {
                        state.readerLoading -> ZenLoadingIndicator(
                            modifier = Modifier.size(16.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        state.readerArticle != null -> Icon(
                            imageVector = Icons.Outlined.Check,
                            contentDescription = null,
                        )
                    }
                },
            )
            if (showsTranslate) {
                ZenMenuItem(
                    text = {
                        Text(
                            stringResource(
                                when {
                                    translation is PageTranslationState.Translated ->
                                        R.string.browser_translate_original
                                    translation.isBusy -> R.string.browser_translate_cancel
                                    else -> R.string.browser_translate_page
                                },
                            ),
                        )
                    },
                    onClick = onTranslateRow,
                    index = translateIndex,
                    count = toolCount,
                    leadingIcon = { Icon(Icons.Outlined.Translate, contentDescription = null) },
                    trailingContent = {
                        when {
                            translation.isBusy -> ZenLoadingIndicator(
                                modifier = Modifier.size(16.dp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )

                            translation is PageTranslationState.Translated -> Icon(
                                imageVector = Icons.Outlined.Check,
                                contentDescription = null,
                            )
                        }
                    },
                )
            }
            ZenMenuItem(
                text = { Text(stringResource(R.string.browser_print)) },
                onClick = onPrint,
                index = printIndex,
                count = toolCount,
                leadingIcon = { Icon(Icons.Outlined.Print, contentDescription = null) },
                // Nothing to print without a page, under the error panel or
                // with the reader lifted out of it.
                enabled = canPrint,
            )
            val desktopSwitch: @Composable () -> Unit = {
                Switch(
                    checked = state.requestsDesktopSite,
                    onCheckedChange = { viewModel.toggleDesktopSite() },
                )
            }
            ZenMenuItem(
                text = {
                    val label = stringResource(R.string.browser_desktop_site)
                    if (largeText) {
                        // On one line at large text the label wrapped while the
                        // switch was pushed past the card's edge. Here the two
                        // share the label's slot, so the text wraps to whatever
                        // room the switch leaves, inside the row.
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(label, modifier = Modifier.weight(1f))
                            Spacer(Modifier.width(8.dp))
                            desktopSwitch()
                        }
                    } else {
                        Text(label)
                    }
                },
                onClick = viewModel::toggleDesktopSite,
                index = desktopIndex,
                count = toolCount,
                leadingIcon = { Icon(Icons.Outlined.Laptop, contentDescription = null) },
                trailingContent = if (largeText) null else desktopSwitch,
            )
            val zoomControls: @Composable () -> Unit = {
                ZoomControls(
                    zoom = state.pageZoom,
                    onZoomOut = viewModel::zoomOut,
                    onZoomIn = viewModel::zoomIn,
                    onReset = viewModel::resetPageZoom,
                    growsWithText = largeText,
                )
            }
            ZenMenuItem(
                text = {
                    if (largeText) {
                        // The stepper is wide and fixed; at large text it goes
                        // under its label rather than squeezing the readout to
                        // a clipped "1" and pushing the plus out of the card.
                        Column {
                            Text(stringResource(R.string.browser_page_zoom))
                            Spacer(Modifier.height(6.dp))
                            zoomControls()
                        }
                    } else {
                        Text(stringResource(R.string.browser_page_zoom))
                    }
                },
                // The readout is the reset; the whole row resets too, so the
                // row is a real menu item rather than an inert one.
                onClick = { if (MiniBrowserZoom.canReset(state.pageZoom)) viewModel.resetPageZoom() },
                index = zoomIndex,
                count = toolCount,
                leadingIcon = { Icon(Icons.Outlined.FormatSize, contentDescription = null) },
                trailingContent = if (largeText) null else zoomControls,
            )
        }

        Spacer(Modifier.height(MenuCardGap))

        // Its own group: destinations rather than tools, so it stays apart.
        ZenMenuGroup(index = siteGroup, count = groupCount) {
            ZenMenuItem(
                text = { Text(stringResource(R.string.browser_site_settings)) },
                onClick = viewModel::openSiteSettings,
                index = 0,
                count = 2,
                leadingIcon = { Icon(Icons.Outlined.Tune, contentDescription = null) },
                trailingContent = {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                },
            )
            ZenMenuItem(
                text = { Text(stringResource(R.string.downloads_title)) },
                onClick = {
                    // The sheet takes the screen: the menu goes first.
                    viewModel.collapseMenu()
                    onOpenDownloads()
                },
                index = 1,
                count = 2,
                leadingIcon = { Icon(Icons.Outlined.Download, contentDescription = null) },
                trailingContent = {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                },
            )
        }

        // The page's quick actions. At large text a quarter of the menu is too
        // narrow for a label, so they reflow into two rows of two instead of
        // shrinking the text or cutting it off.
        val isDefaultBrowser by de.kjell.zencompanion.ui.components.rememberIsDefaultBrowser()
        val findTile = MenuTileSpec(
            icon = Icons.Outlined.Search,
            title = stringResource(R.string.browser_find_short),
            description = stringResource(R.string.browser_find_on_page),
            tint = zen.ink,
            onClick = onFind,
        )
        val shareTile = MenuTileSpec(
            icon = Icons.Outlined.Share,
            title = stringResource(R.string.browser_share),
            description = stringResource(R.string.browser_share),
            tint = zen.ink,
            onClick = onShare,
        )
        // As the default browser, "open in the browser" would only come back
        // here, so the tile goes and the others share the width. Read again on
        // resume, so a role change in Settings shows at once.
        val openTile = if (isDefaultBrowser) {
            null
        } else {
            MenuTileSpec(
                icon = Icons.AutoMirrored.Outlined.OpenInNew,
                title = stringResource(R.string.browser_open_short),
                description = stringResource(R.string.browser_open_in_browser),
                tint = zen.ink,
                onClick = onOpenExternal,
            )
        }
        // Without the capability the save lands as a pin, whatever the setting
        // says. Signed out there is no space to save into, so the tile is gone
        // and the row's other tiles share the width.
        val pinTile = if (signedIn) {
            val effectiveKind = if (viewModel.allowsNormalTabs) state.saveKind else SaveKind.PINNED
            MenuTileSpec(
                icon = Icons.Outlined.PushPin,
                title = stringResource(
                    if (effectiveKind == SaveKind.NORMAL) R.string.browser_save_short else R.string.browser_pin_short,
                ),
                description = stringResource(
                    if (effectiveKind == SaveKind.NORMAL) R.string.browser_save_to_space else R.string.browser_pin_to_space,
                ),
                tint = if (canPin) zen.ink else zen.ink.copy(alpha = 0.38f),
                onClick = onPin,
                enabled = canPin,
            )
        } else {
            null
        }
        val pageTiles = listOfNotNull(findTile, shareTile, openTile, pinTile)
        if (largeText) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = MenuCardGap),
                verticalArrangement = Arrangement.spacedBy(RowGap),
            ) {
                pageTiles.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        pair.forEach { tile ->
                            MenuTile(
                                icon = tile.icon,
                                title = tile.title,
                                description = tile.description,
                                tint = tile.tint,
                                onClick = tile.onClick,
                                enabled = tile.enabled,
                            )
                        }
                        // An odd last tile keeps the width of half a row and
                        // stays where it was above.
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = MenuCardGap),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                pageTiles.forEach { tile ->
                    MenuTile(
                        icon = tile.icon,
                        title = tile.title,
                        description = tile.description,
                        tint = tile.tint,
                        onClick = tile.onClick,
                        enabled = tile.enabled,
                    )
                }
            }
        }

        // Minimal mode: the upper row's navigation, last and nearest the bar.
        // It is the real upper bar, container and all — same pill, same fill
        // and rim, same loading fill — so the page's own bar simply moves down
        // here instead of the menu growing a differently styled row.
        // Back, forward and reload act and close the menu like the other rows;
        // the address opens the composer (which closes the menu itself).
        if (hidesTopBar) {
            NavBar(
                canGoBack = canGoBack,
                canGoForward = canGoForward,
                effectiveUrl = effectiveUrl,
                pageFailed = pageFailed,
                title = title,
                isLoading = isLoading,
                progress = state.progress,
                onBack = {
                    viewModel.collapseMenu()
                    onBack()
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
                // The composer is never a live field inside the menu: this is
                // the same `beginAddressEdit` the bar's address tap makes, and
                // it closes the menu so the composer opens in its own slot.
                onBeginAddressEdit = onBeginAddressEdit,
                barColor = barColor,
                modifier = Modifier.padding(top = RowGap),
            )
        }
    }
}

/** How long the menu's two pages take to cross-fade. */
private const val MenuPageFadeMs = 160

/**
 * The menu's second page: the site's own blocking switches, in the same
 * Expressive menu groups as the tools page. Its first row goes back, so the
 * sub-page reads as one step inside the menu instead of a sheet on top of it.
 * A switch that is off in Settings stays off here, with a note saying so.
 */
@Composable
private fun SiteSettingsMenuPage(
    host: String,
    settings: ContentBlockingSettings,
    onBack: () -> Unit,
    onChange: (BlockCategory, Boolean) -> Unit,
    permissions: SitePermissionStore,
    translationRules: SiteTranslationRules,
    /** The WebView can translate this page at all. */
    showsTranslation: Boolean,
    onTranslationRuleChange: (SiteTranslationRule) -> Unit,
) {
    val zen = LocalZenColors.current
    val site = blockingSiteKey(host)
    // Header, the site's switches, the site's permissions, its translation.
    val translationGroup = 3
    val groupCount = if (showsTranslation) translationGroup + 1 else translationGroup

    Column(
        modifier = Modifier.fillMaxWidth(),
    ) {
        ZenMenuGroup(index = 0, count = groupCount) {
            ZenMenuItem(
                text = { Text(stringResource(R.string.browser_site_settings)) },
                onClick = onBack,
                index = 0,
                count = 1,
                leadingIcon = {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = stringResource(R.string.browser_back),
                    )
                },
                supportingText = { Text(site) },
            )
        }

        Spacer(Modifier.height(MenuCardGap))

        ZenMenuGroup(index = 1, count = groupCount) {
            BlockCategory.entries.forEachIndexed { index, category ->
                SiteBlockingItem(
                    category = category,
                    host = host,
                    settings = settings,
                    onChange = onChange,
                    index = index,
                    count = BlockCategory.entries.size,
                )
            }
        }

        Spacer(Modifier.height(MenuCardGap))

        ZenMenuGroup(index = 2, count = groupCount) {
            SitePermissionRows(host, permissions)
        }

        if (showsTranslation) {
            Spacer(Modifier.height(MenuCardGap))

            ZenMenuGroup(index = translationGroup, count = groupCount) {
                SiteTranslationRow(host, translationRules, onTranslationRuleChange)
            }
        }

        Text(
            text = stringResource(R.string.site_settings_footer, site),
            style = ZenType.rounded(13, FontWeight.Normal),
            color = zen.ink.copy(alpha = 0.6f),
            // Inset from the card's rounded bottom, so the last line clears the curve.
            modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = RowGap, bottom = 8.dp),
        )
    }
}

/** What the site may ask for. Ask lets the site's question come back. */
@Composable
private fun SitePermissionRows(host: String, store: SitePermissionStore) {
    val choices by store.choices.collectAsState()
    val count = SitePermission.entries.size
    SitePermission.entries.forEachIndexed { index, kind ->
        // Read through the collected map, so a change redraws the row.
        val current = choices.let { store.choice(kind, host) }
        var expanded by remember { mutableStateOf(false) }
        ZenMenuItem(
            text = { Text(stringResource(kind.title)) },
            onClick = { expanded = true },
            index = index,
            count = count,
            leadingIcon = { Icon(kind.icon, contentDescription = null) },
            trailingContent = {
                // Anchored to the value, the way the chooser sits on its row.
                Box {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(choiceTitle(current)))
                        Icon(
                            imageVector = Icons.Outlined.ArrowDropDown,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    ZenMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        val options = listOf(null, SitePermissionChoice.ALLOW, SitePermissionChoice.BLOCK)
                        ZenMenuGroup(index = 0, count = 1) {
                            options.forEachIndexed { optionIndex, choice ->
                                ZenSelectableMenuItem(
                                    selected = choice == current,
                                    onClick = {
                                        expanded = false
                                        store.set(choice, listOf(kind), host)
                                    },
                                    text = { Text(stringResource(choiceTitle(choice))) },
                                    index = optionIndex,
                                    count = options.size,
                                    selectedLeadingIcon = { ZenMenuCheck() },
                                )
                            }
                        }
                    }
                }
            },
        )
    }
}

private fun choiceTitle(choice: SitePermissionChoice?): Int = when (choice) {
    SitePermissionChoice.ALLOW -> R.string.site_permission_allow
    SitePermissionChoice.BLOCK -> R.string.site_permission_block
    null -> R.string.site_permission_ask
}

/** What this site says about being translated on its own. */
@Composable
private fun SiteTranslationRow(
    host: String,
    store: SiteTranslationRules,
    /** The page that is open follows the new rule; the menu only saves it. */
    onRuleChange: (SiteTranslationRule) -> Unit,
) {
    // The answer is read once per site: the menu is short-lived, and the
    // choice made on it is the one drawn until it closes.
    var rule by remember(host) { mutableStateOf(store.rule(host)) }
    var expanded by remember { mutableStateOf(false) }
    ZenMenuItem(
        text = { Text(stringResource(R.string.browser_translate_site)) },
        onClick = { expanded = true },
        index = 0,
        count = 1,
        leadingIcon = { Icon(Icons.Outlined.Translate, contentDescription = null) },
        trailingContent = {
            Box {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(rule.title))
                    Icon(
                        imageVector = Icons.Outlined.ArrowDropDown,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                }
                ZenMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    val options = SiteTranslationRule.entries
                    ZenMenuGroup(index = 0, count = 1) {
                        options.forEachIndexed { index, option ->
                            ZenSelectableMenuItem(
                                selected = option == rule,
                                onClick = {
                                    expanded = false
                                    rule = option
                                    store.set(host, option)
                                    onRuleChange(option)
                                },
                                text = { Text(stringResource(option.title)) },
                                index = index,
                                count = options.size,
                                selectedLeadingIcon = { ZenMenuCheck() },
                            )
                        }
                    }
                }
            }
        },
    )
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

/** One site switch, as a menu item with the native switch on its right. */
@Composable
private fun SiteBlockingItem(
    category: BlockCategory,
    host: String,
    settings: ContentBlockingSettings,
    onChange: (BlockCategory, Boolean) -> Unit,
    index: Int,
    count: Int,
) {
    val enabled = settings.isOn(category)
    val on = settings.isOn(category, host)
    ZenMenuItem(
        text = { Text(stringResource(category.title)) },
        onClick = { onChange(category, !on) },
        index = index,
        count = count,
        leadingIcon = { Icon(category.icon, contentDescription = null) },
        supportingText = if (!enabled) {
            ({ Text(stringResource(R.string.blocking_off_in_settings)) })
        } else {
            null
        },
        trailingContent = {
            Switch(
                checked = on,
                onCheckedChange = { onChange(category, it) },
                enabled = enabled,
            )
        },
        enabled = enabled,
    )
}

/** The blocked count, or what blocking does on this page, with what a tap does. */
@Composable
private fun BlockingCardItem(card: BlockingCard, onClick: () -> Unit) {
    val (icon, title, detail) = when (card) {
        is BlockingCard.Blocked -> {
            val text = pluralStringResource(R.plurals.blocking_card_blocked, card.count, card.count)
            val number = card.count.toString()
            val start = text.indexOf(number)
            Triple(
                Icons.Outlined.Shield,
                buildAnnotatedString {
                    if (start < 0) {
                        append(text)
                    } else {
                        append(text.substring(0, start))
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(number) }
                        append(text.substring(start + number.length))
                    }
                },
                stringResource(R.string.blocking_card_restore),
            )
        }
        BlockingCard.ShowingOriginal -> Triple(
            Icons.Outlined.Restore,
            buildAnnotatedString { append(stringResource(R.string.blocking_card_original)) },
            stringResource(R.string.blocking_card_block_again),
        )
        is BlockingCard.OffForSite -> Triple(
            Icons.Outlined.Tune,
            buildAnnotatedString { append(stringResource(R.string.blocking_card_off_for_site, card.site)) },
            stringResource(R.string.blocking_card_open_site_settings),
        )
        BlockingCard.Hidden -> return
    }
    ZenMenuItem(
        text = { Text(title) },
        onClick = onClick,
        index = 0,
        count = 1,
        leadingIcon = { Icon(imageVector = icon, contentDescription = null) },
        supportingText = { Text(detail) },
    )
}

/** Minus, the readout that resets, plus: the menu's one inline control. */
@Composable
private fun ZoomControls(
    zoom: Float,
    onZoomOut: () -> Unit,
    onZoomIn: () -> Unit,
    onReset: () -> Unit,
    /** Large system text: the readout may grow to keep the percentage whole. */
    growsWithText: Boolean = false,
) {
    val zen = LocalZenColors.current
    val resetLabel = stringResource(R.string.browser_zoom_reset)
    val canReset = MiniBrowserZoom.canReset(zoom)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        ZoomStep(
            icon = Icons.Outlined.Remove,
            description = stringResource(R.string.browser_zoom_out),
            enabled = MiniBrowserZoom.canZoomOut(zoom),
            onClick = onZoomOut,
        )
        // The readout is the reset: same gesture as a browser's zoom
        // percentage, and it keeps the row to one control.
        Surface(
            onClick = onReset,
            enabled = canReset,
            shape = CircleShape,
            color = Color.Transparent,
            modifier = Modifier
                // The control's own 56×40 at any normal text size; at a large
                // one it is allowed to grow (never to shrink) so the percentage
                // is never clipped to its first digit.
                .then(
                    if (growsWithText) {
                        Modifier.widthIn(min = 56.dp).heightIn(min = 40.dp)
                    } else {
                        Modifier.width(56.dp).height(40.dp)
                    },
                )
                // At 100% the readout is plain text and announces itself;
                // zoomed, it is the reset button.
                .semantics {
                    if (canReset) contentDescription = resetLabel
                },
        ) {
            Box(
                // As wide as the percentage needs, as tall as the readout
                // itself: filling the width would eat the row's room and push
                // the plus out of the card.
                modifier = Modifier.fillMaxHeight().padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = MiniBrowserZoom.percentLabel(zoom),
                    style = ZenType.rounded(15, FontWeight.SemiBold),
                    color = zen.ink,
                    textAlign = TextAlign.Center,
                    softWrap = false,
                )
            }
        }
        ZoomStep(
            icon = Icons.Outlined.Add,
            description = stringResource(R.string.browser_zoom_in),
            enabled = MiniBrowserZoom.canZoomIn(zoom),
            onClick = onZoomIn,
        )
    }
}

/** One zoom step: a tonal Material icon button. It sits on the menu's card,
 *  so it takes the tonal container a step above it rather than the card fill. */
@Composable
private fun ZoomStep(
    icon: ImageVector,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val zen = LocalZenColors.current
    IconButton(
        onClick = onClick,
        enabled = enabled,
        shapes = IconButtonDefaults.shapes(shape = CircleShape),
        modifier = Modifier.size(40.dp),
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = zen.ink.copy(alpha = 0.9f),
            disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            disabledContentColor = zen.ink.copy(alpha = 0.3f),
        ),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            modifier = Modifier.size(20.dp),
        )
    }
}

/**
 * The page menu's inner cards and quick-action tiles: the Settings card's own
 * container, `ZenColors.cell` — the opaque fill every grouped card in the app
 * uses (`ZenListGroup`). Inside the panel the cards used to be a thin wash plus
 * a hairline rim to hold their shape; with the rim gone a wash has no edge to
 * stand on, so the cells are the app's real card fill again.
 *
 * Opaque on purpose: it keeps the cards legible over any page under the glass,
 * white ones in light and the grouped list's dark cell in dark, exactly as
 * Settings draws them.
 */
@Composable
private fun pageMenuCardFill(): Color = LocalZenColors.current.cell

/** One of the menu's quick actions, as data so the row can reflow. */
private class MenuTileSpec(
    val icon: ImageVector,
    val title: String,
    val description: String,
    val tint: Color,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
)

@Composable
private fun RowScope.MenuTile(
    icon: ImageVector,
    title: String,
    description: String,
    tint: Color,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .weight(1f)
            // A label that needs a second line (or larger text) makes its tile
            // taller instead of cutting the label off.
            .heightIn(min = TileHeight),
        shape = TileShape,
        color = pageMenuCardFill(),
        // Flat like the cards above them: Settings cards sit on their page
        // with no shadow, and the panel's glass is the only ground here.
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = description,
                tint = tint,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = title,
                style = ZenType.rounded(11, FontWeight.SemiBold),
                color = tint,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

