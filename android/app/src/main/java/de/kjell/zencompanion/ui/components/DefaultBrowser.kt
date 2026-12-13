package de.kjell.zencompanion.ui.components

import android.app.Activity
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

/**
 * The system's browser role: whether Tara Browser holds it and how to ask for it.
 * Android 10 and later has a role prompt; 8 and 9 only have a default-apps
 * settings page, where the default browser is the app that resolves web links.
 */
object DefaultBrowser {
    /** True while Tara Browser is the system's default browser. */
    fun isDefault(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roleManager = context.getSystemService(RoleManager::class.java)
            if (roleManager?.isRoleAvailable(RoleManager.ROLE_BROWSER) == true) {
                return roleManager.isRoleHeld(RoleManager.ROLE_BROWSER)
            }
        }
        // Before the browser role existed (or where a device has no role
        // prompt), the default browser is the app the system resolves a web
        // link to.
        val probe = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com"))
            .addCategory(Intent.CATEGORY_BROWSABLE)
        return resolvePackage(context, probe) == context.packageName
    }

    /**
     * The role prompt on Android 10 and later, or null where the device has
     * no browser role (Android 8 and 9, and the odd build that strips it).
     */
    fun roleRequestIntent(context: Context): Intent? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val roleManager = context.getSystemService(RoleManager::class.java) ?: return null
        if (!roleManager.isRoleAvailable(RoleManager.ROLE_BROWSER)) return null
        return roleManager.createRequestRoleIntent(RoleManager.ROLE_BROWSER)
    }

    /**
     * Where the browser can be picked by hand, best first: the default-apps
     * page, then Tara Browser's own app info (which carries "Set as default" or
     * "Open by default" on most makers' builds), then the Settings app itself.
     * Some makers drop or rename the default-apps page, so each is tried in
     * turn until one opens.
     */
    fun openSystemSettings(context: Context): Boolean {
        val candidates = listOf(
            Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS),
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null),
            ),
            Intent(Settings.ACTION_SETTINGS),
        )
        for (intent in candidates) {
            if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(intent)
                return true
            } catch (_: ActivityNotFoundException) {
                // Not on this device; try the next one.
            } catch (_: SecurityException) {
                // Present but not exported to other apps on this build.
            }
        }
        return false
    }

    @Suppress("DEPRECATION")
    private fun resolvePackage(context: Context, intent: Intent): String? =
        context.packageManager
            .resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo
            ?.packageName
}

/**
 * Whether Tara Browser is the default browser, read again every time the screen
 * resumes: the role changes in the role dialog or the Settings app, and the
 * user comes back here from either. While it is true, "open in the default
 * browser" would only come back to Tara Browser, so callers hide that option.
 */
@Composable
fun rememberIsDefaultBrowser(): MutableState<Boolean> {
    val context = LocalContext.current
    val isDefault = remember(context) { mutableStateOf(DefaultBrowser.isDefault(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        isDefault.value = DefaultBrowser.isDefault(context)
    }
    return isDefault
}

/**
 * What a "Set as default browser" tap does, on every Android version and
 * maker's build:
 *
 * - Android 10 and later: the system's role prompt, one tap to accept.
 * - Once the reader cancelled that prompt, or the system no longer shows it
 *   (after two cancels, or "Don't ask again", it answers "no" at once without
 *   showing anything), the next tap goes to the default-apps page instead, so
 *   a tap never does nothing.
 * - Android 8 and 9, and builds without the role: the default-apps page.
 * - Already the default: the default-apps page, to change it back.
 *
 * [onChanged] runs when the prompt returns, so the caller reads the role again;
 * pages opened in the Settings app are caught by the caller's ON_RESUME read.
 */
@Composable
fun rememberDefaultBrowserRequest(onChanged: () -> Unit): () -> Unit {
    val context = LocalContext.current
    var promptShownAt by remember { mutableLongStateOf(0L) }
    // Saved, so a rotation does not bring back a prompt the reader just closed.
    var promptDeclined by rememberSaveable { mutableStateOf(false) }
    val roleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        if (!DefaultBrowser.isDefault(context)) {
            promptDeclined = true
            // Back faster than anyone can read and cancel a dialog: the system
            // refused without showing it. Go where the reader can still choose.
            if (SystemClock.elapsedRealtime() - promptShownAt < PROMPT_SUPPRESSED_MS) {
                DefaultBrowser.openSystemSettings(context)
            }
        }
        onChanged()
    }
    return request@{
        val prompt = DefaultBrowser.roleRequestIntent(context)
        if (prompt != null && !promptDeclined && !DefaultBrowser.isDefault(context)) {
            try {
                promptShownAt = SystemClock.elapsedRealtime()
                roleLauncher.launch(prompt)
                return@request
            } catch (_: ActivityNotFoundException) {
                // The role exists but its prompt was stripped; use Settings.
            }
        }
        DefaultBrowser.openSystemSettings(context)
    }
}

/** A role prompt that comes back sooner than this was never on screen. */
private const val PROMPT_SUPPRESSED_MS = 500L
