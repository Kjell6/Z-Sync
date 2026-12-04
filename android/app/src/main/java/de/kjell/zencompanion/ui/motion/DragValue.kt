package de.kjell.zencompanion.ui.motion

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableFloatStateOf

/**
 * A number a finger moves directly.
 *
 * A drag writes it in the very event that carried the movement ([snap]), so
 * the next frame draws where the finger is: no coroutine hop between the two,
 * and no chance for two queued writes to land out of order. `Animatable` could
 * not do this from a pointer handler — every `snapTo` has to be launched, and
 * launches are not ordered, which showed as a snapped-back card on a busy
 * frame. This is the same shape iOS uses, where the drag writes `@State`
 * inline.
 *
 * A release hands the value to [animateTo]; a finger that comes back down
 * takes it over again, because [snap] bumps the generation an older animation
 * checks before every write. The animation is left to run out on its own (it
 * writes nothing more), so no job has to be cancelled.
 *
 * Read [value] in a layer or draw lambda: it is a `mutableFloatStateOf`, so a
 * drag repaints and never recomposes.
 *
 * [min] and [max] clamp both the finger and the animation, so a spring that
 * swings past its target cannot take the value out of bounds: it waits on the
 * edge, then comes back, as `Animatable.updateBounds` did.
 */
@Stable
class DragValue(
    initial: Float = 0f,
    private val min: Float = Float.NEGATIVE_INFINITY,
    private val max: Float = Float.POSITIVE_INFINITY,
) {
    private val state = mutableFloatStateOf(initial.coerceIn(min, max))

    /** Bumped by every write; an older animation stops writing when it no longer matches. */
    private var generation = 0

    val value: Float get() = state.floatValue

    /** The finger's position, applied now. Takes the value back from a running animation. */
    fun snap(value: Float) {
        generation++
        state.floatValue = value.coerceIn(min, max)
    }

    /** Springs to [target] from where the value stands, at the finger's own speed. */
    suspend fun animateTo(
        target: Float,
        animationSpec: AnimationSpec<Float>,
        initialVelocity: Float = 0f,
    ) {
        val mine = ++generation
        animate(
            initialValue = state.floatValue,
            targetValue = target.coerceIn(min, max),
            initialVelocity = initialVelocity,
            animationSpec = animationSpec,
        ) { value, _ ->
            if (mine == generation) state.floatValue = value.coerceIn(min, max)
        }
    }
}
