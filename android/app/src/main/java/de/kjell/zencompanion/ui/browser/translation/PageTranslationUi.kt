package de.kjell.zencompanion.ui.browser.translation

import android.content.Context
import android.widget.Toast
import de.kjell.zencompanion.R
import java.util.Locale

/** "German" for "de": the app is English-only, so a language is named in English. */
fun translationLanguageName(tag: String): String {
    val code = translationLanguageCode(tag)
    if (code.isEmpty()) return tag
    return Locale.forLanguageTag(code).getDisplayLanguage(Locale.ENGLISH).ifEmpty { tag }
}

/**
 * The same name in English, so every language in the picker is named the same
 * way on every phone.
 */
fun translationLanguageEnglishName(tag: String): String {
    val code = translationLanguageCode(tag)
    if (code.isEmpty()) return tag
    return Locale.forLanguageTag(code).getDisplayLanguage(Locale.ENGLISH).ifEmpty { tag }
}

/**
 * One short line for a translation that did not happen. The browser's notice
 * banner carries no arguments, and these say which language is in the way, so
 * a toast says it instead.
 */
fun showTranslationFailure(context: Context, failure: PageTranslationFailure) {
    val message = when (failure) {
        PageTranslationFailure.SAME_LANGUAGE -> context.getString(
            R.string.browser_translate_same_language,
            translationLanguageName(pageTranslationTarget()),
        )
        PageTranslationFailure.UNKNOWN_LANGUAGE ->
            context.getString(R.string.browser_translate_unknown_language)
        PageTranslationFailure.UNSUPPORTED_PAIR ->
            context.getString(R.string.browser_translate_unsupported)
        PageTranslationFailure.ENGINE ->
            context.getString(R.string.browser_translate_failed)
    }
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}
