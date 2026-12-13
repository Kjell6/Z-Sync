package de.kjell.zencompanion.ui.browser

import android.content.Context
import android.content.ContextWrapper
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import de.kjell.zencompanion.R
import de.kjell.zencompanion.data.BrowserSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Keeps private tabs behind the phone's biometrics when "Lock with
 * biometrics" is on (iOS `PrivateTabLock`).
 *
 * An unlock opens one private tab while it is in front, and nothing else.
 * Leaving it locks it again at once: the tab switcher, a swipe to another
 * tab, or the app leaving the screen even for a moment. A tab made private
 * right here, or opened from the one in front, is open while it stays there.
 * Off by default. Android has no separate question for using biometrics: the
 * system prompt shown when the setting is turned on stands in for it, and the
 * screen lock (PIN, pattern, password) is always the way back.
 */
object PrivateTabLock {
    data class State(
        val enabled: Boolean = false,
        /** The profile of the tab open now, and of one opened from it. */
        val unlocked: Set<String> = emptySet(),
        /** Counts the locks, so a page asks by itself once each time it comes to the front. */
        val lockCount: Int = 0,
        val authenticating: Boolean = false,
        /**
         * "Unlock manually": the prompt never comes up by itself, only from
         * the cover's Unlock button. Off, a locked tab in front asks right away.
         */
        val manual: Boolean = false,
        /**
         * The app is the one in front. Recents keeps it resumed, so the
         * lifecycle alone cannot tell; a prompt started there is thrown away.
         */
        val inFront: Boolean = true,
    ) {
        fun isLocked(profile: String?): Boolean =
            enabled && profile != null && profile !in unlocked
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    private var loaded = false
    /** The prompt that is up when it is for opening a page, not for the setting. */
    private var pagePrompt: BiometricPrompt? = null

    /** Told by the activity as it comes to the front and leaves it. */
    fun setInFront(inFront: Boolean) {
        if (_state.value.inFront != inFront) _state.value = _state.value.copy(inFront = inFront)
    }

    /** Only asks less, never opens anything: no prompt needed to change it. */
    fun setUnlocksManually(context: Context, on: Boolean) {
        BrowserSettings.setUnlockPrivateTabsManually(context, on)
        _state.value = _state.value.copy(manual = on)
    }

    /** Faces and fingerprints the phone allows, then the screen lock. */
    private const val AUTHENTICATORS = BIOMETRIC_WEAK or DEVICE_CREDENTIAL

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        _state.value = _state.value.copy(
            enabled = BrowserSettings.getLockPrivateTabs(context),
            manual = BrowserSettings.getUnlockPrivateTabsManually(context),
        )
    }

    /** A tab was made private here, or opened from the open one. */
    fun didOpenPrivately(profile: String, opener: String? = null) {
        val current = _state.value
        if (!current.enabled || (opener != null && current.isLocked(opener))) return
        _state.value = current.copy(unlocked = current.unlocked + profile)
    }

    /** Another page came to the front: the open one locks, unless it is that page. */
    fun frontPageChanged(profile: String?) {
        // Another page in front: a prompt for the one before goes.
        cancelUnlockPrompt()
        val current = _state.value
        if (!current.enabled || current.unlocked.isEmpty()) return
        if (profile != null && profile in current.unlocked) {
            _state.value = current.copy(unlocked = setOf(profile))
            // The page left behind locked: whatever it plays stops too.
            onLock?.invoke()
        } else {
            lock()
        }
    }

    /** Told of every lock: the open pages stop the private ones' sound. */
    var onLock: (() -> Unit)? = null

    /**
     * The tab switcher, or the app leaving. A prompt that paused the app is
     * not leaving; `left` is the app really gone from the screen, which
     * locks even while a prompt is up.
     */
    fun lock(left: Boolean = false) {
        val current = _state.value
        if (!current.enabled || (current.authenticating && !left)) return
        cancelUnlockPrompt()
        _state.value = current.copy(unlocked = emptySet(), lockCount = current.lockCount + 1)
        onLock?.invoke()
    }

    /** Whether the phone has a screen lock to check its owner with. */
    fun isAvailable(context: Context): Boolean =
        BiometricManager.from(context).canAuthenticate(AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS

    suspend fun unlock(activity: FragmentActivity, profile: String?): Boolean {
        val current = _state.value
        if (!current.enabled || profile == null || profile in current.unlocked) return true
        val generation = current.lockCount
        val ok = authenticate(activity, activity.getString(R.string.private_lock_reason_unlock), opensPage = true)
        // The app left while the prompt was up: that lock stands.
        if (!ok || _state.value.lockCount != generation) return false
        _state.value = _state.value.copy(unlocked = setOf(profile))
        return true
    }

    /** Both ways need the owner: nobody holding the phone switches it away. */
    suspend fun setEnabled(activity: FragmentActivity, on: Boolean): Boolean {
        if (on == _state.value.enabled) return true
        // The screen lock was removed since: there is nothing left to check
        // the owner with, so turning it off cannot ask and need not.
        if (!on && !isAvailable(activity)) {
            BrowserSettings.setLockPrivateTabs(activity, false)
            _state.value = _state.value.copy(enabled = false, unlocked = emptySet(), lockCount = _state.value.lockCount + 1)
            return true
        }
        val reason = activity.getString(
            if (on) R.string.private_lock_reason_enable else R.string.private_lock_reason_disable,
        )
        if (!authenticate(activity, reason)) return false
        BrowserSettings.setLockPrivateTabs(activity, on)
        // A fresh lock: the page in front asks by itself again.
        _state.value = _state.value.copy(enabled = on, unlocked = emptySet(), lockCount = _state.value.lockCount + 1)
        // On: the private tabs open now lock as any lock does, sound and all.
        if (on) onLock?.invoke()
        return true
    }

    /** The page the prompt was for is no longer in front: the prompt goes at once. */
    fun cancelUnlockPrompt() {
        pagePrompt?.cancelAuthentication()
    }

    private suspend fun authenticate(activity: FragmentActivity, title: String, opensPage: Boolean = false): Boolean {
        if (_state.value.authenticating) return false
        _state.value = _state.value.copy(authenticating = true)
        try {
            return suspendCancellableCoroutine { continuation ->
                val prompt = BiometricPrompt(
                    activity,
                    ContextCompat.getMainExecutor(activity),
                    object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                            if (continuation.isActive) continuation.resume(true)
                        }

                        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                            if (continuation.isActive) continuation.resume(false)
                        }
                        // A face or finger not recognised: the prompt stays up
                        // for another try, so nothing ends here.
                    },
                )
                val info = BiometricPrompt.PromptInfo.Builder()
                    .setTitle(title)
                    .setAllowedAuthenticators(AUTHENTICATORS)
                    .build()
                if (opensPage) pagePrompt = prompt
                prompt.authenticate(info)
                continuation.invokeOnCancellation { prompt.cancelAuthentication() }
            }
        } finally {
            pagePrompt = null
            _state.value = _state.value.copy(authenticating = false)
        }
    }
}

/** The activity behind a composition, for the system's biometric prompt. */
internal tailrec fun Context.fragmentActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.fragmentActivity()
    else -> null
}
