package de.kjell.zencompanion.util

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View

/**
 * The iOS feedback generators, mapped onto the system's own haptics:
 *  - UISelectionFeedbackGenerator.selectionChanged → CLOCK_TICK
 *  - UINotificationFeedbackGenerator(.success)     → CONFIRM
 *  - UINotificationFeedbackGenerator(.error)       → REJECT
 *  - a medium impact (a long press)                → LONG_PRESS
 *
 * The feedback goes through a [View] rather than the [Vibrator] so the phone's
 * "touch feedback" setting and its haptic strength decide whether and how the
 * buzz feels — a raw vibration ignored both, and could not be muted the way
 * every other tick on the phone can. It also lands in the frame it belongs to
 * instead of through a binder round trip, which is what made a tick feel a
 * beat late next to the thing it acknowledged.
 *
 * Kept as `perform(context, kind)` so the call sites read the same as before.
 */
object Haptics {
    enum class Kind { SELECTION, CONFIRM, LONG_PRESS, REJECT }

    fun perform(context: Context, kind: Kind) {
        perform(context.findActivity()?.window?.decorView, kind)
    }

    fun perform(view: View?, kind: Kind) {
        val target = view ?: return
        if (!target.isAttachedToWindow) return
        runCatching { target.performHapticFeedback(kind.constant()) }
    }

    private fun Kind.constant(): Int = when (this) {
        // A tick between segments is the closest thing the platform has to a
        // selection change; CLOCK_TICK where the phone predates it.
        Kind.SELECTION -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            HapticFeedbackConstants.SEGMENT_TICK
        } else {
            HapticFeedbackConstants.CLOCK_TICK
        }
        Kind.CONFIRM -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.CONFIRM
        } else {
            HapticFeedbackConstants.VIRTUAL_KEY
        }
        // The medium impact of a long press.
        Kind.LONG_PRESS -> HapticFeedbackConstants.LONG_PRESS
        Kind.REJECT -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.REJECT
        } else {
            HapticFeedbackConstants.LONG_PRESS
        }
    }
}

/** The activity behind a themed or wrapped context, for its window's view. */
private fun Context.findActivity(): Activity? {
    var context: Context? = this
    while (context is ContextWrapper) {
        if (context is Activity) return context
        context = context.baseContext
    }
    return context as? Activity
}
