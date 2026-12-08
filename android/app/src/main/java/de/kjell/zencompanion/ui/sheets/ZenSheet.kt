package de.kjell.zencompanion.ui.sheets

import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.kjell.zencompanion.ui.theme.LocalZenColors

/**
 * Gap between a sheet's drag handle and its first line of content. The handle
 * block already carries its own breathing room (Material's handle is 4dp tall
 * inside a 48dp target), so this stays small: the title follows a normal
 * distance under the handle instead of leaving a dead band.
 */
internal val SheetContentTopSpacing: Dp = 0.dp

/** The dimmed screen left showing between the status bar and an open sheet. */
internal val SheetTopClearance: Dp = 12.dp

/** Bottom breathing room of a sheet page, above the navigation-bar inset. */
internal val SheetContentBottomSpacing: Dp = 24.dp

/**
 * Root modifier for a page inside the settings sheet.
 *
 * `ModalBottomSheet` sizes itself to its content, so a short page ("Advanced",
 * "Add search engine") collapsed the sheet into a small card at the bottom of
 * the screen. Filling the height keeps every settings page full height, which
 * is also what iOS does.
 *
 * The sheet stops below the status bar ([ZenSheet]) and applies the
 * navigation-bar inset to its content column (`contentWindowInsets`), so pages
 * must not pad for the system bars again. Pages only add
 * [SheetContentTopSpacing] under the handle and [SheetContentBottomSpacing] at
 * the bottom.
 */
internal fun Modifier.settingsSheetPage(): Modifier = fillMaxWidth().fillMaxHeight()

/**
 * Native Material 3 modal sheet wrapper. Every sheet gets the standard
 * Material drag handle and the standard sheet top corners, so all of them
 * look and drag the same; callers can still override either.
 *
 * The sheet itself is opaque, never glass, and sits on the grouped ground the
 * settings sheet uses: the light green-grey, not plain white. A sheet whose
 * content is a web page of its own (Mozilla sign-in) passes that page's
 * colour instead.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ZenSheet(
    onDismiss: () -> Unit,
    skipPartiallyExpanded: Boolean = false,
    dragHandle: @Composable (() -> Unit)? = { BottomSheetDefaults.DragHandle() },
    shape: Shape = BottomSheetDefaults.ExpandedShape,
    containerColor: Color = LocalZenColors.current.grouped,
    /**
     * Whether the system Back gesture dismisses the sheet. A sheet that holds
     * pages of its own turns this off and handles Back itself, so Back goes
     * one page back instead of throwing the whole sheet away.
     */
    dismissOnBackPress: Boolean = true,
    /**
     * Whether the sheet may be hidden by the reader (scrim, swipe, Back).
     * False while a write it started is still running.
     */
    dismissible: Boolean = true,
    content: @Composable () -> Unit,
) {
    // Sheets open to the expanded anchor and are shown by ModalBottomSheet;
    // a sheet that may rest half-open keeps the partial anchor available.
    val state = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = if (skipPartiallyExpanded) {
            setOf(SheetValue.Hidden, SheetValue.Expanded)
        } else {
            setOf(SheetValue.Hidden, SheetValue.PartiallyExpanded, SheetValue.Expanded)
        },
    )
    ModalBottomSheet(
        // A vetoed hide never reaches the reader: the state stays shown, so
        // a failed write keeps its draft on screen instead of stranding it.
        onDismissRequest = { if (dismissible) onDismiss() },
        // Fully open, a sheet stops short of the status bar with a little of
        // the dimmed screen showing above it, so it reads as a layer over the
        // app, never as a new screen with its corners under the clock.
        modifier = Modifier
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(top = SheetTopClearance),
        // The keyboard too: a field in the sheet rises above it.
        contentWindowInsets = { WindowInsets.navigationBars.union(WindowInsets.ime) },
        sheetState = state,
        sheetGesturesEnabled = dismissible,
        shape = shape,
        containerColor = containerColor,
        dragHandle = dragHandle,
        properties = ModalBottomSheetProperties(
            shouldDismissOnBackPress = dismissOnBackPress && dismissible,
            shouldDismissOnClickOutside = dismissible,
        ),
        content = { content() },
    )
}

