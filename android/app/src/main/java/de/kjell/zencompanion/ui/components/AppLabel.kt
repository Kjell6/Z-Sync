package de.kjell.zencompanion.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/**
 * The app's short launcher label (the manifest's `android:label`), for lines
 * that must stay on one row, such as the not-affiliated note.
 *
 * iOS: `AppBrand.shortName` in `Shared/Data/AppBrand.swift`.
 */
@Composable
internal fun appShortName(): String {
    val context = LocalContext.current
    return remember(context) {
        context.applicationInfo.loadLabel(context.packageManager).toString()
    }
}
