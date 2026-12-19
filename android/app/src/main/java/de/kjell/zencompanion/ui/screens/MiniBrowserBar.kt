package de.kjell.zencompanion.ui.screens

import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectTapGestures
import android.content.ClipData
import java.text.BreakIterator
import android.content.ClipboardManager
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.tappableElement
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.lerp
import de.kjell.zencompanion.ui.browser.BarGlowLook
import de.kjell.zencompanion.ui.components.EyesIcons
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
import androidx.compose.animation.scaleOut
import androidx.compose.animation.scaleIn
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
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.insert
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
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
import androidx.compose.material.icons.outlined.WarningAmber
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
import androidx.compose.runtime.SideEffect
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
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import de.kjell.zencompanion.ui.theme.zenListSegmentColor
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
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import de.kjell.zencompanion.ui.browser.submitOnEnter
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.ui.unit.IntOffset
import androidx.compose.animation.core.Spring
import androidx.compose.ui.graphics.compositeOver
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
import androidx.compose.ui.platform.LocalContext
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
import androidx.compose.ui.text.coerceIn
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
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
import de.kjell.zencompanion.ui.theme.chrome
import de.kjell.zencompanion.ui.browser.LocalBarGlow
import de.kjell.zencompanion.ui.browser.barPane
import de.kjell.zencompanion.ui.theme.ZenListItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.animation.core.animateDpAsState
import de.kjell.zencompanion.ui.theme.rowPressFeedback
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first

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
private val DockShape = CircleShape

/** The page's rows: slimmer than iOS's 44 and M3's 48dp touch target. Compose
 *  still answers a finger within 48dp of a smaller button, so only the look
 *  shrinks and the bar takes less of the page. */
private val BarHeight = 38.dp
private val PageDockSide = 40.dp
/** The search field keeps M3's full 48: it is typed into, not glanced at. */
private val ComposerHeight = 48.dp
/** A long address wraps instead of scrolling sideways, up to this many lines;
 *  past them the field scrolls inside itself. */
private const val ComposerMaxLines = 5
/** The field's ends stay round as it grows: one line still looks like the pill. */
private val ComposerShape = RoundedCornerShape(ComposerHeight / 2)
/** Air above and below the text once it runs to more than one line. */
private val ComposerTextPadding = 12.dp
/** Glyphs in the page's slimmer rows: smaller than M3's 24, so they keep the
 *  air around them that the full-size buttons give theirs. */
private val PageDockIcon = 20.dp
/**
 * The overview's dock stands in for the page's while one morphs into the
 * other: the page's own dock keeps out of sight meanwhile.
 */
internal val LocalDockStandIn = compositionLocalOf { false }

/** The dock's wide plus: a touch lower than the round buttons beside it, so
 *  its broad shape does not read heavier than the address bar above. */
private val PagePlusHeight = 34.dp
private val PagePlusWidth = 76.dp
private val NavIcon = 22.dp
/** The overview's buttons keep the full 48, as iOS's overview dock does. */
private val DockSide = 48.dp
private val CloseWidth = 88.dp
private val CloseHeight = 48.dp
/** The overview's plus: the same 100×46 as iOS. */
private val OverviewPlusWidth = 96.dp
private val OverviewPlusHeight = 48.dp
private val RowGap = 8.dp
/** Between the address row and the dock: a little tighter than [RowGap]. */
private val BetweenRows = 5.dp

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
    /**
     * Runs before the page menu opens: a locked private page opens it only
     * once the system prompt has opened the page.
     */
    beforeMenu: (open: () -> Unit) -> Unit = { it() },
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
    /**
     * Scrolled away in standard mode: the dock folds down and the address bar
     * shrinks into a small pill with the domain, low on the screen. A tap on
     * the pill calls [onExpand].
     */
    minimized: Boolean = false,
    onExpand: () -> Unit = {},
    /** A new page still flying in: its search sheet waits below the screen. */
    searchHeld: Boolean = false,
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
    /** Where the controls begin in the window: the page is read above it. */
    onControlsTop: (Float) -> Unit = {},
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
    // 0 with the full bar, 1 with the pill. One spring drives the pill's
    // size, the label's scale, the glyphs' fade and the dock folding away, so
    // they move as one piece and a tap halfway turns it around smoothly.
    val miniProgress = remember { Animatable(if (minimized) 1f else 0f) }
    val miniSpec = if (rememberReducedMotion()) snap() else motion.defaultSpatialSpec<Float>()
    LaunchedEffect(minimized) { miniProgress.animateTo(if (minimized) 1f else 0f, miniSpec) }
    val mini = { miniProgress.value }
    val dockGone by remember { derivedStateOf { miniProgress.value >= 0.999f } }
    val barFull by remember { derivedStateOf { miniProgress.value <= 0.001f } }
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
    // The address panel: its own raised surface, a clear step up from the
    // dark backdrop the page recedes into, in either mode.
    val sheetColor = if (zen.isDark) {
        MaterialTheme.colorScheme.surfaceContainerHigh
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    // A blank page has no address to morph from: its search sheet slides up
    // from below the screen with the field on it, like a system sheet, while
    // the dock fades where it stands. 0 is below the screen, 1 in place.
    val blank = effectiveUrl.isEmpty()
    val rise = remember { Animatable(if (state.isAddressFocused && blank) 0f else 1f) }
    val riseSpec = if (rememberReducedMotion()) snap() else spring<Float>(dampingRatio = 0.9f, stiffness = 260f)
    // The focus the rise last saw: a field that just opened starts below.
    var riseSawFocus by remember { mutableStateOf(state.isAddressFocused) }
    LaunchedEffect(state.isAddressFocused, searchHeld, blank) {
        val opening = state.isAddressFocused && !riseSawFocus
        riseSawFocus = state.isAddressFocused
        when {
            !state.isAddressFocused || !blank -> rise.snapTo(1f)
            searchHeld -> rise.snapTo(0f)
            else -> {
                if (opening) rise.snapTo(0f)
                rise.animateTo(1f, riseSpec)
            }
        }
    }
    val rising = state.isAddressFocused && blank
    // Read while drawing: the frame the field opens is already below, before
    // the effect above has run.
    val riseNow = {
        if (rising && (searchHeld || !riseSawFocus)) 0f else rise.value
    }
    var columnHeight by remember { mutableIntStateOf(0) }
    val sheetInset = with(LocalDensity.current) { SuggestionSheetTopInset.toPx() }
    val riseOffset = { (1f - riseNow()) * (columnHeight + sheetInset) }
    val barGlow = LocalBarGlow.current
    // Under the open menu the bar takes on the sheet: its ground the sheet's
    // colour without the rim, its buttons the white of the sheet's rows. While
    // the address is edited the ground steps aside instead: the address panel
    // is its own rounded surface over the backdrop.
    if (barGlow != null) {
        val menuGround = zen.grouped
        val menuPane = zenListSegmentColor()
        SideEffect {
            barGlow.menuGround = menuGround
            barGlow.menuPane = menuPane
        }
        val reduced = rememberReducedMotion()
        LaunchedEffect(barGlow, state.menuExpanded) {
            Animatable(barGlow.menu).animateTo(
                targetValue = if (state.menuExpanded) 1f else 0f,
                animationSpec = tween(if (reduced) 0 else MenuCoverMs),
            ) { barGlow.menu = value }
        }
        LaunchedEffect(barGlow, state.isAddressFocused, rising, searchHeld) {
            // A rising sheet slides over the bar's ground, which stays until
            // it is covered: only the buttons on it fade. A page still flying
            // in from the deck has no ground to show at all.
            if (rising && !searchHeld) {
                snapshotFlow { riseNow() }.first { it >= 0.999f }
                barGlow.away = 1f
                return@LaunchedEffect
            }
            Animatable(barGlow.away).animateTo(
                targetValue = if (state.isAddressFocused) 1f else 0f,
                animationSpec = tween(if (reduced || searchHeld) 0 else BarMorphMs),
            ) { barGlow.away = value }
        }
    }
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
            .onSizeChanged { columnHeight = it.height }
            .drawBehind {
                // Rising, the sheet is whole from the start: the motion is
                // what brings it, not a fade.
                val alpha = if (rising) 1f else sheetAlpha
                if (alpha <= 0f) return@drawBehind
                val top = -SuggestionSheetTopInset.toPx() + riseOffset()
                // Down past the bar and off the screen: the sheet never shows
                // a bottom edge.
                drawRoundRect(
                    color = sheetColor.copy(alpha = sheetColor.alpha * alpha),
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
        // The open menu is a sheet that slides up out of the bar and rests on
        // it: the bar's own buttons stay below it, unchanged and usable. It
        // shows only above the bar's top edge, never over the buttons.
        AnimatedVisibility(
            visible = state.menuExpanded,
            modifier = Modifier.weight(1f, fill = false).clipToBounds(),
            // No overshoot: a bounce would lift the sheet off the bar for a
            // moment and let the page show through the gap.
            enter = slideInVertically(
                spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                    visibilityThreshold = IntOffset.VisibilityThreshold,
                ),
            ) { it },
            exit = slideOutVertically(motion.fastSpatialSpec()) { it },
        ) {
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
            )
        }

        // Part of the address editing state, on the same sheet as the bar: the
        // list grows up out of it and goes away with the field. Its rows stay
        // in place while their text changes, so an answer that arrives only
        // adds rows to what is already on screen.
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
                    // On the browser's own bar the ground under the strip
                    // (`barGround`) shows through instead.
                    if (fade > 0f && barGlow == null) drawRect(zen.background, alpha = fade)
                    // Under the open menu the controls stand on the sheet's
                    // colour themselves, reaching a hair up under the sheet:
                    // the ground below is laid out in dp and the rows in
                    // rounded pixels, and the page's scrim must not show
                    // through a pixel left between them. In minimal mode the
                    // upper row stands over the page anyway.
                    if (barGlow != null && barGlow.menu > 0f) {
                        val overlap = 1.dp.toPx()
                        drawRect(
                            barGlow.menuGround,
                            topLeft = Offset(0f, -overlap),
                            size = Size(size.width, size.height + overlap),
                            alpha = barGlow.menu,
                        )
                    }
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
                .padding(start = 16.dp, end = 16.dp, top = TopGap)
                .onGloballyPositioned { onControlsTop(it.boundsInWindow().top) },
        ) {
            // The bar turns into the composer in place. In minimal mode the
            // upper slot comes back while the address is edited, and while the
            // menu is open: the bar then reads as in standard mode, over the
            // page rather than taking room from it.
            AnimatedVisibility(
                visible = !hidesTopBar || state.menuExpanded,
                enter = fadeIn(motion.fastEffectsSpec()) +
                    expandVertically(motion.defaultSpatialSpec(), expandFrom = Alignment.Bottom),
                exit = fadeOut(motion.fastEffectsSpec()) +
                    shrinkVertically(motion.fastSpatialSpec(), shrinkTowards = Alignment.Bottom),
            ) {
                // The row gap goes and comes with the row, so the hidden row
                // leaves no gap above the dock.
                // A blank page's field rides up on its sheet; the empty bar it
                // replaces is never seen on the way.
                Crossfade(
                    targetState = state.isAddressFocused,
                    animationSpec = if (blank) snap() else tween(BarMorphMs),
                    modifier = Modifier
                        .padding(bottom = BetweenRows)
                        .graphicsLayer { translationY = riseOffset() },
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
                        SwipeableNavBar(swipe = swipe, peeks = barFull, swipes = !minimized) {
                            NavBar(
                                canGoBack = state.canGoBack || canReturnToOpener,
                                canGoForward = state.canGoForward,
                                effectiveUrl = effectiveUrl,
                                pageFailed = state.pageError != null,
                                certificateException = state.loadedUnderCertificateException,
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
                                mini = mini,
                                minimized = minimized,
                                onExpand = onExpand,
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
                    // The dock stands as high as the overview's (a row gap over the
                    // bottom gap), and `collapsedBarHeight` reserves exactly this:
                    // any more and the controls would ride up over the page.
                    val full = (PageDockSide + RowGap + barBottomGap(navigationInset)).roundToPx()
                    // Under the pill only the bottom gap stays, a little
                    // lower still: the pill sits just above the handle.
                    val folded = miniBottomGap(navigationInset).roundToPx()
                    val resting = (full + (folded - full) * mini()).roundToInt()
                    val lifted = if (ridesKeyboard) keyboard.getBottom(this) else 0
                    val height = if (lifted > 0) maxOf(resting - lifted, 8.dp.roundToPx()) else resting
                    layout(constraints.maxWidth, height) { placeable.place(0, 0) }
                },
            ) {
                if (dockAlpha > 0f && !dockGone) {
                    val standIn = LocalDockStandIn.current
                    val dock: @Composable () -> Unit = {
                        Dock(
                            modifier = Modifier.graphicsLayer {
                                // Fades out in the first part of the fold, and
                                // sinks a little as it goes.
                                val fold = mini()
                                alpha = if (standIn) 0f else dockAlpha * (1f - fold * 1.6f).coerceIn(0f, 1f)
                                translationY = PageDockSide.toPx() * 0.35f * fold
                            },
                            ink = zen.ink,
                            pageCount = pageCount,
                            onOpenPages = onOpenPages,
                            onNewPage = onNewPage,
                            onClose = onClose,
                            leavesToSpaces = leavesToSpaces,
                            menuOpen = state.menuExpanded,
                            onToggleMenu = {
                                if (state.menuExpanded) {
                                    viewModel.collapseMenu()
                                } else {
                                    beforeMenu { viewModel.toggleMenu() }
                                }
                            },
                        )
                    }
                    if (hidesTopBar) {
                        // Minimal controls: the dock is the only chrome, so the page
                        // switch and the pull up to the pages are dragged on it.
                        // It stays still — only the page moves — and its touch
                        // area starts a little above it, where the bar would be;
                        // not while the menu's row is back right above it.
                        val reach = if (state.menuExpanded) 0.dp else DockSwipeReach
                        SwipeTouchArea(
                            swipe = swipe,
                            allowsUp = true,
                            modifier = Modifier.reachingUp(reach),
                        ) {
                            Box(Modifier.padding(top = reach)) { dock() }
                        }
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

/**
 * A pane in the bar: the glass the dock buttons wear too, with no shadow.
 */
@Composable
private fun Modifier.pane(shape: Shape, pageColor: Color, onGlass: Boolean = false): Modifier {
    // On the browser's bar: a plain see-through fill over the tinted ground
    // (see `BarGlow`). Elsewhere the milky fill.
    val glow = LocalBarGlow.current
    if (glow != null && !onGlass) return barPane({ shape }, LocalZenColors.current.isDark)
    // Opaque, unlike the see-through lift: the bar sits right over page text.
    return clip(shape).background(LocalZenColors.current.chrome, shape)
}

/** Height of the chrome's rows, without the air below the dock. */
internal fun pageBottomBand(navigationInset: Dp, minimal: Boolean = false): Dp =
    collapsedBarHeight(minimal) + barBottomGap(navigationInset)

/** The page's room under the pill, without the bottom gap: the pill with
 *  its air above and below, [MiniDrop] lower than the dock would sit. */
internal fun minimizedBarHeight(): Dp = TopGap + MiniPillHeight + BetweenRows - MiniDrop

/** Under the pill: the bottom gap, [MiniDrop] lower. */
private fun miniBottomGap(navigationInset: Dp): Dp =
    (barBottomGap(navigationInset) - MiniDrop).coerceAtLeast(0.dp)

/**
 * Height of the browser's chrome at rest, without the air below the dock: the
 * upper row and its gap normally, the dock alone in minimal mode.
 */
internal fun collapsedBarHeight(minimal: Boolean): Dp =
    if (minimal) TopGap + PageDockSide + RowGap else TopGap + BarHeight + BetweenRows + PageDockSide + RowGap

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
private fun SwipeableNavBar(
    swipe: PageSwipe,
    /** Only the full bar swipes between pages; the pill and the way to it
     *  carry no neighbours, which would hold the row at the full height. */
    peeks: Boolean = true,
    /** False for the pill: the row is as wide as the screen, and the page
     *  beside the pill must keep its touches (a banner's buttons). */
    swipes: Boolean = true,
    bar: @Composable () -> Unit,
) {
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
        enabled = swipes,
        modifier = Modifier.onSizeChanged { barWidth = it.width },
    ) {
        if (peeks) swipe.previous?.let { peek ->
            PeekNavBar(
                peek,
                Modifier.graphicsLayer {
                    translationX = barOffset() - (barWidth + gap)
                    alpha = if (current.offset() == 0f) 0f else 1f
                },
            )
        }
        if (peeks) swipe.next?.let { peek ->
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

/** How far above the dock its swipes start in minimal mode. */
private val DockSwipeReach = 24.dp

/**
 * Lays the content out [reach] taller than it takes room for, the extra above:
 * a touch area that starts above the chrome it belongs to. The content must
 * pad its own top by [reach].
 */
private fun Modifier.reachingUp(reach: Dp): Modifier = layout { measurable, constraints ->
    val extra = reach.roundToPx()
    val maxHeight = if (constraints.hasBoundedHeight) constraints.maxHeight + extra else Constraints.Infinity
    val placeable = measurable.measure(constraints.copy(maxHeight = maxHeight))
    layout(placeable.width, (placeable.height - extra).coerceAtLeast(0)) { placeable.place(0, -extra) }
}

/**
 * The touch target the page switch and the pull up to the pages are dragged
 * on: the upper row normally, the dock in minimal mode. A pull upwards is only
 * read where [allowsUp]. The chrome under the finger never moves itself.
 */
@Composable
private fun SwipeTouchArea(
    swipe: PageSwipe,
    allowsUp: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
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
            .then(if (!enabled) Modifier else Modifier.pointerInput(allowsUp) {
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
            }),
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
                drawRoundRect(zen.chrome, size = Size(width(), size.height), cornerRadius = radius)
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
    Box(modifier, contentAlignment = Alignment.BottomCenter) {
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
            barColor = zen.chrome,
        )
    }
}

/** Space between two bars while they slide past each other. */
private val BarPeekGap = 12.dp

/** The page count in a rounded square, the way Safari shows open tabs. */
@Composable
internal fun PageCountBadge(count: Int, color: Color, small: Boolean = false) {
    val shape = RoundedCornerShape(if (small) 6.dp else 7.dp)
    val side = if (small) 20.dp else 23.dp
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = side, minHeight = side)
            .border(if (small) 1.75.dp else 2.dp, color, shape)
            .padding(horizontal = if (small) 3.dp else 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (count > 99) "99+" else count.toString(),
            style = if (small) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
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
    /** The document loaded under the reader's certificate exception: not secure. */
    certificateException: Boolean = false,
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
    /** 0 for the full bar, 1 for the pill (see `MiniBrowserBar`). Read while laying out. */
    mini: () -> Float = { 0f },
    minimized: Boolean = false,
    onExpand: () -> Unit = {},
) {
    val zen = LocalZenColors.current
    // The pill's width follows the domain, at the pill's text size.
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.titleMedium
    val domain = if (effectiveUrl.isNotEmpty()) addressDisplay(effectiveUrl) else ""
    val labelWidth = remember(domain, labelStyle) {
        measurer.measure(domain, labelStyle, softWrap = false, maxLines = 1).size.width
    }
    // However the load ends, the fill first reaches the end of the bar and
    // only then fades away.
    val fillWidth = remember { Animatable(0f) }
    val fillAlpha = remember { Animatable(0f) }
    val fillTint = MaterialTheme.colorScheme.onSurface.copy(alpha = LoadingFillAlpha)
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
    // The full bar is laid out at its own size under the pill and clipped to
    // it: the pane morphs between the two, the controls inside stay put.
    val full = remember { IntArray(2) }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .layout { measurable, constraints ->
                val p = mini()
                val fullW = constraints.maxWidth
                val fullH = BarHeight.roundToPx()
                full[0] = fullW
                full[1] = fullH
                val pillW = (labelWidth * MiniTextScale + 2 * MiniPillPadding.toPx())
                    .roundToInt()
                    .coerceIn(MiniPillHeight.roundToPx() * 2, fullW)
                val w = (fullW + (pillW - fullW) * p).roundToInt()
                val h = (fullH + (MiniPillHeight.roundToPx() - fullH) * p).roundToInt()
                val placeable = measurable.measure(Constraints.fixed(w, h))
                layout(fullW, h) { placeable.place((fullW - w) / 2, 0) }
            }
            .pane(DockShape, barColor)
            // Loading fills the whole bar from its left edge, as on iOS: a
            // line inside would never sit right against the capsule's curve.
            .drawBehind {
                val a = fillAlpha.value
                if (a > 0f) drawRect(
                    fillTint,
                    size = Size(size.width * fillWidth.value, size.height),
                    alpha = a,
                )
            },
    ) {
        Box(
            // Folded into the pill, the full row's actions are out of reach:
            // the pill is the one button, for touch and TalkBack alike.
            (if (minimized) Modifier.clearAndSetSemantics {} else Modifier)
            .layout { measurable, constraints ->
                val placeable = measurable.measure(Constraints.fixed(full[0], full[1]))
                layout(constraints.maxWidth, constraints.maxHeight) {
                    placeable.place(
                        (constraints.maxWidth - full[0]) / 2,
                        (constraints.maxHeight - full[1]) / 2,
                    )
                }
            },
        ) {
        NavControls(
            canGoBack = canGoBack,
            canGoForward = canGoForward,
            effectiveUrl = effectiveUrl,
            pageFailed = pageFailed,
            certificateException = certificateException,
            title = title,
            isLoading = isLoading,
            onBack = onBack,
            onForward = onForward,
            onReload = onReload,
            onStop = onStop,
            onHardReload = onHardReload,
            onReloadWithoutBlocking = onReloadWithoutBlocking,
            onBeginAddressEdit = onBeginAddressEdit,
            mini = mini,
        )
        }
        // The pill is one button: a tap anywhere on it brings the bar back.
        if (minimized) {
            Box(
                Modifier
                    .matchParentSize()
                    .clickable(
                        interactionSource = null,
                        indication = null,
                        onClickLabel = "Show toolbar",
                        role = Role.Button,
                        onClick = onExpand,
                    )
                    .semantics { contentDescription = "Show toolbar" },
            )
        }
    }
}

/** The pill: slimmer than iOS's, the domain at 13 of the bar's 16. */
private val MiniPillHeight = 28.dp
private val MiniPillPadding = 12.dp
/** The loading fill's tint over the bar, as light as iOS's. */
private const val LoadingFillAlpha = 0.1f
/** How much lower the pill sits than the dock it replaces. */
private val MiniDrop = 2.dp
private const val MiniTextScale = 13f / 16f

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
    certificateException: Boolean,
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
    /** Toward the pill: the glyphs fade, the domain shrinks. Read while drawing. */
    mini: () -> Float = { 0f },
) {
    val zen = LocalZenColors.current
    // Pressing the address answers as on iOS: the domain pales under the
    // finger. No ripple or hover plate: it could only fill the strip between
    // the glyphs, a box inside the bar's own shape.
    val addressPress = remember { MutableInteractionSource() }
    val addressPressed by addressPress.collectIsPressedAsState()
    val domainAlpha by animateFloatAsState(
        targetValue = if (addressPressed) PressedDomainAlpha else 1f,
        animationSpec = tween(if (addressPressed) 60 else 220),
        label = "domainPress",
    )
    // The row is at least the bar's own height, and taller when the domain's
    // line is: the label is the tallest thing in it, and at large text sizes it
    // must grow the bar rather than be drawn out of it.
    Box(modifier = modifier.fillMaxWidth().heightIn(min = BarHeight)) {
        // Back and forward only while they lead somewhere: most pages never
        // go forward, and the domain gets the room instead.
        Row(
            modifier = Modifier
                .matchParentSize()
                .graphicsLayer { alpha = (1f - mini() * 2f).coerceIn(0f, 1f) }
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
            val connection = connectionDescription(effectiveUrl, pageFailed, certificateException)
            val name = when {
                title.isNotBlank() -> title
                effectiveUrl.isNotEmpty() -> addressDisplay(effectiveUrl)
                else -> stringResource(R.string.browser_search_placeholder)
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(BarHeight - 8.dp)
                    .clickable(
                        interactionSource = addressPress,
                        indication = null,
                        role = Role.Button,
                        onClick = onBeginAddressEdit,
                    )
                    // TalkBack hears the page's own name and the connection,
                    // while the eye gets the domain.
                    .semantics { contentDescription = listOfNotNull(name, connection).joinToString(", ") },
            )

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
            symbol = domainSymbol(effectiveUrl, pageFailed, certificateException),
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
                .heightIn(min = BarHeight)
                .graphicsLayer {
                    val scale = 1f - (1f - MiniTextScale) * mini()
                    scaleX = scale
                    scaleY = scale
                    alpha = domainAlpha
                },
        )
    }
}

/** The domain under a finger on the address, as iOS dims it. */
private const val PressedDomainAlpha = 0.4f

/** The bar's side padding and the width of one glyph slot in it. */
private val BarPadding = 8.dp
private val GlyphWidth = 40.dp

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
                    style = MaterialTheme.typography.titleMedium,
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

/**
 * An open padlock for an unencrypted page, a warning for one that only loaded
 * past a certificate error, the magnifier for an empty one, nothing otherwise.
 */
private fun domainSymbol(
    effectiveUrl: String,
    pageFailed: Boolean,
    certificateException: Boolean,
): ImageVector? = when {
    effectiveUrl.isEmpty() -> Icons.Outlined.Search
    certificateException && effectiveUrl.startsWith("https://") && !pageFailed ->
        Icons.Outlined.WarningAmber
    effectiveUrl.startsWith("http://") && !pageFailed -> Icons.Outlined.LockOpen
    else -> null
}

/** What the connection is, for TalkBack. A search or an error page says nothing. */
@Composable
private fun connectionDescription(
    effectiveUrl: String,
    pageFailed: Boolean,
    certificateException: Boolean,
): String? = when {
    pageFailed -> null
    effectiveUrl.startsWith("https://") && certificateException ->
        stringResource(R.string.browser_connection_insecure)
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
    val contentColor = MaterialTheme.colorScheme.onSurface
    if (onLongClick == null) {
        IconButton(
            onClick = onClick,
            shapes = IconButtonDefaults.shapes(shape = CircleShape),
            enabled = enabled,
            // The bar's ink, like the reload next to it: the inherited
            // content colour is black even on the dark bar.
            colors = IconButtonDefaults.iconButtonColors(contentColor = contentColor),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = description,
                modifier = Modifier.size(NavIcon),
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
                    .size(40.dp)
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
                    tint = if (enabled) contentColor else contentColor.copy(alpha = 0.38f),
                    modifier = Modifier.size(NavIcon),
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

/** How long the bar takes to turn into the open menu's colours and back. */
private const val MenuCoverMs = 220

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
        DockButton(
            icon = Icons.Outlined.Add,
            description = pagesDescription,
            tint = ink,
            width = PageDockSide,
            height = PageDockSide,
            onClick = onOpenPages,
            modifier = Modifier.semantics { contentDescription = pagesDescription },
            face = { color -> PageCountBadge(count = pageCount, color = color, small = true) },
        )

        Spacer(Modifier.weight(1f))

        // A new page, on a page and over the overview alike: the dock reads
        // the same in both, so nothing trades places. Without the drawer there
        // is no way out elsewhere: the middle stays the way out.
        if (leavesToSpaces) {
            DockButton(
                icon = Icons.Outlined.Add,
                description = stringResource(R.string.kept_new_page),
                tint = ink,
                width = PagePlusWidth,
                height = PagePlusHeight,
                iconSize = PageDockIcon,
                emphasized = true,
                onClick = onNewPage,
            )
        } else {
            LeaveBrowserButton(ink = ink, side = PageDockSide, iconSize = PageDockIcon, onClick = onClose)
        }

        Spacer(Modifier.weight(1f))

        // The page's own menu, as iOS keeps it in the dock: the address bar
        // hands the ellipsis over so the address gets the room. A browser
        // without the spaces behind it still ends on its way out.
        if (leavesToSpaces) {
            // Open, it closes the menu: the ellipsis turns into a cross.
            DockButton(
                icon = if (menuOpen) Icons.Outlined.Close else Icons.Outlined.MoreVert,
                description = stringResource(
                    if (menuOpen) R.string.browser_close_menu else R.string.browser_more,
                ),
                tint = ink,
                width = PageDockSide,
                height = PageDockSide,
                onClick = onToggleMenu,
                face = { color ->
                    Crossfade(targetState = menuOpen, animationSpec = tween(MenuCoverMs), label = "menuGlyph") { open ->
                        Icon(
                            imageVector = if (open) Icons.Outlined.Close else Icons.Outlined.MoreVert,
                            contentDescription = null,
                            tint = color,
                            modifier = Modifier.size(PageDockIcon),
                        )
                    }
                },
            )
        } else {
            LeaveBrowserButton(ink = ink, side = PageDockSide, iconSize = PageDockIcon, onClick = onClose)
        }
    }
}

/** The way out of the browser, under the right thumb. */
@Composable
private fun LeaveBrowserButton(ink: Color, side: Dp = DockSide, iconSize: Dp = 24.dp, onClick: () -> Unit) {
    DockButton(
        icon = Icons.Outlined.Close,
        description = stringResource(R.string.browser_close),
        tint = ink,
        width = side,
        height = side,
        iconSize = iconSize,
        onClick = onClick,
    )
}

/**
 * The overview's controls, drawn exactly where the browser's dock has its own.
 * A long press on the archive closes everything. With the spaces behind the
 * browser the row ends on them, where a browser without one ends on its close.
 */
@Composable
internal fun OverviewDock(
    onNewPage: () -> Unit,
    onOpenHistory: () -> Unit,
    onArchiveLongPress: () -> Unit,
    onLeave: () -> Unit,
    /** The spaces lie behind the browser: the way out goes to them. */
    leavesToSpaces: Boolean = false,
    archiveMenu: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    /**
     * 0 the overview's own dock, 1 the page's: sizes and glyphs morph between
     * the two, so a card growing into its page carries one dock into the other.
     */
    morph: Float = 0f,
    pageCount: Int = 0,
) {
    val zen = LocalZenColors.current
    val navigationInset = dockNavigationInset()
    val p = morph.coerceIn(0f, 1f)
    // The page's buttons are its see-through pane over the bar's ground, and
    // that ground lies under this dock while it stands in: the fill turns
    // into the same pane as the shapes morph, so nothing switches when the
    // page's own dock takes over.
    // The page's pane is a translucent ink; blending towards it as it is would
    // drag the colour through grey while its alpha catches up. Its look over
    // the bar's ground is the opaque end of the blend.
    val pageFill = BarGlowLook.pane(zen.isDark).compositeOver(BarGlowLook.ground(zen.isDark))
    val fill = androidx.compose.ui.graphics.lerp(zen.chrome, pageFill, p)
    val side = lerp(DockSide, PageDockSide, p)
    val glyph = lerp(24.dp, PageDockIcon, p)

    /** A tap opens a new page. */
    val plus: @Composable () -> Unit = {
        DockButton(
            icon = Icons.Outlined.Add,
            description = stringResource(R.string.kept_new_page),
            tint = zen.ink,
            width = lerp(OverviewPlusWidth, PagePlusWidth, p),
            height = lerp(OverviewPlusHeight, PagePlusHeight, p),
            iconSize = glyph,
            container = fill,
            emphasized = true,
            onClick = onNewPage,
        )
    }

    // Morphing into the page's dock, the buttons look like the page's but
    // would still act as the overview's: while the dock stands in it takes
    // no taps and offers no actions.
    Box(modifier, contentAlignment = Alignment.BottomCenter) {
    Row(
        modifier = Modifier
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
        // A tap opens the archive, a long press closes everything.
        Box {
            DockButton(
                icon = Icons.Outlined.Inventory2,
                description = stringResource(R.string.archive_title),
                tint = zen.ink,
                width = side,
                height = side,
                container = fill,
                onClick = onOpenHistory,
                // With no pages there is nothing to close: no long press and
                // no TalkBack action.
                onLongClick = if (pageCount > 0) onArchiveLongPress else null,
                longPressStyle = true,
                // The same label the custom action carries: a long press is
                // invisible to TalkBack, so the action has to be listed.
                onLongClickLabel = stringResource(R.string.kept_close_all_label),
                face = { color ->
                    Box(contentAlignment = Alignment.Center) {
                        if (p < 1f) {
                            Icon(
                                Icons.Outlined.Inventory2,
                                // The face takes the icon's place, so it carries the label.
                                contentDescription = stringResource(R.string.archive_title),
                                tint = color,
                                modifier = Modifier.size(glyph).graphicsLayer { alpha = 1f - p },
                            )
                        }
                        if (p > 0f) {
                            Box(Modifier.graphicsLayer { alpha = p }) {
                                PageCountBadge(count = pageCount, color = color, small = true)
                            }
                        }
                    }
                },
            )
            archiveMenu()
        }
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
                width = side,
                height = side,
                container = fill,
                onClick = onLeave,
                face = { color ->
                    Box(contentAlignment = Alignment.Center) {
                        if (p < 1f) {
                            Icon(
                                Icons.Outlined.Laptop,
                                contentDescription = null,
                                tint = color,
                                modifier = Modifier.size(glyph).graphicsLayer { alpha = 1f - p },
                            )
                        }
                        if (p > 0f) {
                            Icon(
                                Icons.Outlined.MoreVert,
                                contentDescription = null,
                                tint = color,
                                modifier = Modifier.size(PageDockIcon).graphicsLayer { alpha = p },
                            )
                        }
                    }
                },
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
    if (p > 0f) {
        Box(
            Modifier
                .matchParentSize()
                .clearAndSetSemantics {}
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                                .changes.forEach { it.consume() }
                        }
                    }
                },
        )
    }
    }
}

/**
 * One dock action as a Material 3 Expressive tonal icon button on the neutral
 * grey fill (`emphasized` is kept for its call sites and changes nothing). Round
 * at rest; the shape morphs on press. A long press falls back to a tonal
 * surface with the same shape, since the icon buttons expose no long click.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DockButton(
    icon: ImageVector,
    description: String,
    @Suppress("UNUSED_PARAMETER") tint: Color,
    width: Dp = DockSide,
    height: Dp = DockSide,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    emphasized: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** Drawn instead of [icon] (the page count), in the content colour. */
    face: (@Composable (Color) -> Unit)? = null,
    iconSize: Dp = 24.dp,
    /** A fill of its own instead of the chrome's (the overview's dock morphing). */
    container: Color? = null,
    /**
     * The press look of a button with a long press, also while that long
     * press is off for now: the look does not switch as it comes and goes.
     */
    longPressStyle: Boolean = onLongClick != null,
) {
    val glow = LocalBarGlow.current
    if (!longPressStyle && glow == null) {
        FilledTonalIconButton(
            onClick = onClick,
            modifier = modifier.size(width, height),
            shapes = IconButtonDefaults.shapes(),
            colors = if (container != null) {
                IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = container,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                )
            } else {
                dockButtonColors()
            },
        ) {
            if (face != null) face(LocalContentColor.current) else Icon(imageVector = icon, contentDescription = description, modifier = Modifier.size(iconSize))
        }
    } else {
        val scheme = MaterialTheme.colorScheme
        val fill = container ?: LocalZenColors.current.chrome
        val content = scheme.onSurface
        val source = remember { MutableInteractionSource() }
        val pressed by source.collectIsPressedAsState()
        // The Expressive press: the round shape squares off while held.
        val corner by animateDpAsState(
            targetValue = if (pressed) 16.dp else height / 2,
            animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
            label = "dockPressCorner",
        )
        val shape = RoundedCornerShape(corner)
        Box(
            modifier = modifier
                .size(width, height)
                .then(
                    if (glow != null) {
                        Modifier.barPane({ RoundedCornerShape(corner) }, LocalZenColors.current.isDark)
                    } else {
                        Modifier.clip(shape).background(fill, shape)
                    },
                )
                .combinedClickable(
                    interactionSource = source,
                    indication = ripple(color = content),
                    onClick = onClick,
                    onLongClick = onLongClick,
                    onLongClickLabel = onLongClickLabel,
                )
                // TalkBack only finds a long press by holding the finger
                // down. The same action as its own entry makes it reachable
                // from the actions list as well.
                .then(
                    if (onLongClickLabel != null && onLongClick != null) {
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
            if (face != null) face(content) else Icon(imageVector = icon, contentDescription = description, tint = content, modifier = Modifier.size(iconSize))
        }
    }
}

/** The dock's milky chrome fill, opaque: it floats over the live page. */
@Composable
private fun dockButtonColors() = IconButtonDefaults.filledTonalIconButtonColors(
    containerColor = LocalZenColors.current.chrome,
    contentColor = MaterialTheme.colorScheme.onSurface,
)

// MARK: - Suggestions

/**
 * The address list on the sheet the bar sits on: only the rows, in the app's
 * own row metrics.
 *
 * One list, keyed by each row's place: the model puts the pages from the
 * history first and appends the engine's phrases, and each keystroke only
 * rewrites the text in rows already on screen.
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
            // Keyed by place, not by text: a new letter rewrites the rows
            // where they stand instead of one list fading out and another in.
            // Only a row the list did not have before fades in.
            key(index) {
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
 * One Material list item per row: a page prints only its name, a search its
 * phrase. The arrow on the right puts the row into the field without opening
 * it, as in most browsers.
 */
@Composable
private fun SuggestionRow(
    row: AddressSuggestion,
    @Suppress("UNUSED_PARAMETER") last: Boolean,
    onSelectVisit: (BrowserVisit) -> Unit,
    onSelect: (String) -> Unit,
    onComplete: (String) -> Unit,
) {
    val visit = row.visit
    ZenListItem(
        headline = row.text,
        singleLine = true,
        onClick = { if (visit != null) onSelectVisit(visit) else onSelect(row.text) },
        leadingContent = {
            if (visit != null) {
                Favicon(urlString = visit.url, size = 22.dp)
            } else {
                Icon(imageVector = Icons.Outlined.Search, contentDescription = null)
            }
        },
        trailingContent = {
            IconButton(
                onClick = { onComplete(visit?.displayAddress ?: row.text) },
                shapes = IconButtonDefaults.shapes(),
            ) {
                Icon(
                    imageVector = Icons.Outlined.ArrowOutward,
                    contentDescription = stringResource(R.string.browser_complete_suggestion),
                )
            }
        },
    )
}

// MARK: - Composer

/**
 * Whether the composer writes the screen's [screen] value into its state-based
 * field. The field owns the text while the user types: the screen's echo of
 * [synced] (the value both sides last agreed on) is skipped, so it can never
 * revert characters typed in the meantime or move the cursor. Only a real
 * programmatic change (opening the composer with the current URL, completing a
 * suggestion, clearing) differs and is applied. During an active composition
 * the echo is still skipped; a real programmatic change replaces the field and
 * ends the composition. An echo of an older value the field published
 * ([recentlyPublished]) is skipped too: it can arrive after the user typed on.
 */
internal fun addressShouldApplyToField(
    screen: TextFieldValue,
    fieldText: String,
    fieldSelection: TextRange,
    synced: TextFieldValue?,
    recentlyPublished: Collection<TextFieldValue> = emptyList(),
): Boolean {
    fun TextFieldValue.matches(other: TextFieldValue) = text == other.text && selection == other.selection
    if (screen.text == fieldText && screen.selection == fieldSelection) return false
    if (synced != null && screen.matches(synced)) return false
    if (recentlyPublished.any { screen.matches(it) }) return false
    return true
}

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
    // The state-based field scrolls when a selection is dragged to its edge;
    // the screen still holds a `TextFieldValue`, so the two are kept equal.
    // The field is the source of truth while the user types: the screen value
    // is written back only when it changed for another reason (opening the
    // composer, completing a suggestion, clearing), never as an echo of what
    // the field just sent, so a fast typist cannot lose characters to a stale
    // round trip.
    val fieldState = rememberTextFieldState(addressText.text, addressText.selection)
    val latestOnChange by rememberUpdatedState(onAddressTextChange)
    // The value both sides last agreed on: the field's last report to the
    // screen, or a programmatic screen value that was just applied to the
    // field. It starts at the initial value the field was seeded with.
    var synced by remember { mutableStateOf(addressText) }
    // The last few values the field sent: a recomposition can launch the
    // effect below with one of them after the user has already typed on.
    val published = remember { ArrayDeque<TextFieldValue>() }
    LaunchedEffect(addressText) {
        val incoming = addressText
        if (!addressShouldApplyToField(
                screen = incoming,
                fieldText = fieldState.text.toString(),
                fieldSelection = fieldState.selection,
                synced = synced,
                recentlyPublished = published,
            )
        ) {
            return@LaunchedEffect
        }
        fieldState.edit {
            if (toString() != incoming.text) replace(0, length, incoming.text)
            selection = incoming.selection.coerceIn(0, length)
        }
        synced = incoming
    }
    // The field's text now and just before its last change: a Cut takes the
    // text out of the field before its copy reaches the clipboard.
    val recentText = remember { RecentFieldText() }
    LaunchedEffect(fieldState) {
        snapshotFlow {
            TextFieldValue(
                text = fieldState.text.toString(),
                selection = fieldState.selection,
                composition = fieldState.composition,
            )
        }.collect { value ->
            recentText.update(value.text)
            if (value != synced) {
                synced = value
                published.addLast(value)
                if (published.size > 16) published.removeFirst()
                latestOnChange(value)
            }
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pane(ComposerShape, barColor, onGlass = true)
            .padding(horizontal = 6.dp)
            .heightIn(min = ComposerHeight),
        // The buttons stay in the middle of the field, however many lines the
        // address runs to.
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
        // The glue drawn into an address is not part of it: what is copied or
        // cut is the address as typed. Compose copies the text it draws, and
        // takes no stand-in clipboard, so a copy that carries the glue is put
        // back without it while the field is open.
        val context = LocalContext.current
        DisposableEffect(context) {
            val manager = context.getSystemService(ClipboardManager::class.java)
            val listener = ClipboardManager.OnPrimaryClipChangedListener {
                val clip = manager?.primaryClip ?: return@OnPrimaryClipChangedListener
                val text = clip.takeIf { it.itemCount == 1 }?.getItemAt(0)?.text
                if (text == null || !text.contains(WrapPoint)) return@OnPrimaryClipChangedListener
                // Only a copy out of this field: the text without the glue is
                // part of what the field holds. Anything else is left alone.
                val clean = withoutWrapPoints(text)
                if (!recentText.holds(clean, fieldState.text.toString())) {
                    return@OnPrimaryClipChangedListener
                }
                val label = clip.description?.label ?: ""
                manager.setPrimaryClip(ClipData.newPlainText(label, clean))
            }
            manager?.addPrimaryClipChangedListener(listener)
            onDispose { manager?.removePrimaryClipChangedListener(listener) }
        }
        BasicTextField(
            state = fieldState,
            // A long address wraps onto more lines, so all of it can be read.
            // It is still one line of text: Enter is Go, and line breaks that
            // come in with pasted or dictated text become spaces.
            lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 1, maxHeightInLines = ComposerMaxLines),
            inputTransformation = AddressLineTransformation,
            outputTransformation = AddressWrapTransformation,
            // Lines are filled one after the other, never balanced, and a long
            // run is never split with a hyphen.
            textStyle = MaterialTheme.typography.bodyLarge.copy(
                color = zen.ink,
                lineBreak = LineBreak.Simple,
                hyphens = Hyphens.None,
            ),
            cursorBrush = SolidColor(zen.ink),
            keyboardOptions = KeyboardOptions(
                imeAction = ImeAction.Go,
                keyboardType = KeyboardType.Uri,
                autoCorrectEnabled = false,
            ),
            onKeyboardAction = { onSubmitAddress(fieldState.text.toString()) },
            modifier = Modifier
                .weight(1f)
                .padding(vertical = ComposerTextPadding)
                .focusRequester(focusRequester)
                // Enter on a hardware keyboard means the same Go a soft
                // keyboard sends. It arrives as a key, so it is answered here
                // before the field sees it: an Enter the field takes as the
                // end of the edit closes the composer with the address still
                // unopened. The press counts, never the release.
                .onPreviewKeyEvent { event ->
                    val submit = submitOnEnter(event.key, event.type == KeyEventType.KeyDown)
                    if (submit) onSubmitAddress(fieldState.text.toString())
                    submit
                }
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
            decorator = { innerTextField ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (fieldState.text.isEmpty()) {
                        Text(
                            text = stringResource(R.string.browser_search_placeholder),
                            style = MaterialTheme.typography.bodyLarge,
                            color = zen.ink.copy(alpha = 0.5f),
                            maxLines = 1,
                        )
                    }
                    innerTextField()
                }
            },
        )
        if (fieldState.text.isNotEmpty()) {
            IconButton(
                onClick = {
                    fieldState.edit {
                        replace(0, length, "")
                        selection = TextRange.Zero
                    }
                },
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
 * The address is one line of text even when it wraps: line breaks that arrive
 * with pasted or dictated text become spaces, the way a single-line field
 * takes them. Enter itself never gets here; it is Go.
 */
internal val AddressLineTransformation = InputTransformation {
    // One space for each break character, so the text keeps its length and
    // the caret and selection stay where they are.
    for (index in 0 until length) {
        val char = charAt(index)
        if (char == '\n' || char == '\r') replace(index, index + 1, " ")
    }
}

/** Glue that takes no space: no line may break where it stands. */
private const val WrapPoint = '\u2060'

/**
 * How the address wraps on screen. A line may only end at a space: everything
 * between two spaces (a URL, a long run of letters) runs to the end of the
 * line and goes on with the next character, instead of breaking early at its
 * slashes, dashes and question marks and leaving the line short. A run longer
 * than a line then breaks at the line's last character. Only the drawing
 * changes: the field's text stays the address as typed.
 */
internal val AddressWrapTransformation = OutputTransformation {
    // Every glue is its own tracked change, and tracking them costs more the
    // more there are: a text far past any address keeps the usual breaks.
    if (length > MaxGluedLength) return@OutputTransformation
    for (index in wrapGluePositions(toString()).asReversed()) {
        insert(index, WrapPoint.toString())
    }
}

/** Past this many characters the field wraps the usual way. */
private const val MaxGluedLength = 2_000

/**
 * Where the glue goes: between two whole characters (never inside an emoji
 * or a letter with its accent) when neither is a space.
 */
internal fun wrapGluePositions(text: String): List<Int> {
    val positions = mutableListOf<Int>()
    val characters = BreakIterator.getCharacterInstance()
    characters.setText(text)
    var boundary = characters.next()
    while (boundary != BreakIterator.DONE && boundary < text.length) {
        if (!text[boundary - 1].isWhitespace() && !text[boundary].isWhitespace()) {
            positions.add(boundary)
        }
        boundary = characters.next()
    }
    return positions
}

/** The field's text now and before its last change, for the copy cleanup. */
internal class RecentFieldText {
    private var current = ""
    private var previous = ""

    fun update(text: String) {
        if (text == current) return
        previous = current
        current = text
    }

    /** Whether [clean] is part of what the field holds or just held. */
    fun holds(clean: String, now: String): Boolean {
        if (clean.isEmpty()) return false
        return listOf(now, current, previous).any { !it.contains(WrapPoint) && it.contains(clean) }
    }
}

/** Drops the wrap points from what the field copies or cuts. */
internal fun withoutWrapPoints(text: CharSequence): String = text.toString().replace(WrapPoint.toString(), "")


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
