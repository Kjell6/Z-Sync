package de.kjell.zencompanion.ui.browser

import androidx.compose.ui.input.key.Key

/**
 * Whether a key event is the Go a soft keyboard sends.
 *
 * A soft keyboard answers the field's IME action instead of sending a key: it
 * calls `performEditorAction`, and Compose runs the field's `KeyboardActions`
 * for it. A hardware keyboard (a phone's own keys, a tablet's cover, an
 * emulator's PC keyboard, a numpad) sends Enter as a key event, down and then
 * up. Both Enters mean the same thing here, and only the press counts: a
 * release that submitted too would open the page twice.
 */
internal fun submitOnEnter(key: Key, keyDown: Boolean): Boolean =
    keyDown && (key == Key.Enter || key == Key.NumPadEnter)
