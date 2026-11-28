package de.kjell.zencompanion.ui.browser.translation

import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Google's on-device translation, through ML Kit: the language id is the
 * unbundled Play-services model (a small APK), the translation models are
 * downloaded per language when the reader agrees to it. Nothing here sends
 * page text anywhere.
 */
class MlKitPageTranslation {
    val packs: LanguagePacks = MlKitLanguagePacks()
    val detecting: LanguageDetecting = MlKitLanguageDetecting()

    /** Whether ML Kit translates [language] at all. */
    fun supports(language: String): Boolean =
        TranslateLanguage.fromLanguageTag(language) != null

    /** A translator for one language pair; [PageTranslator] keeps it per page. */
    fun translator(source: String, target: String): PageTextTranslating =
        MlKitPageTextTranslating(source, target)
}

/** Loops the strings, as ML Kit translates one at a time. */
private class MlKitPageTextTranslating(source: String, target: String) : PageTextTranslating {
    private val translator: Translator = Translation.getClient(
        TranslatorOptions.Builder()
            .setSourceLanguage(mlKitLanguage(source))
            .setTargetLanguage(mlKitLanguage(target))
            .build(),
    )

    override suspend fun translate(texts: List<String>): List<String> =
        texts.map { translator.translate(it).await() }

    override fun close() {
        runCatching { translator.close() }
    }
}

/** The translation models on the device; downloads only when asked. */
private class MlKitLanguagePacks : LanguagePacks {
    private val manager = RemoteModelManager.getInstance()

    override suspend fun isDownloaded(lang: String): Boolean =
        manager.isModelDownloaded(model(lang)).await()

    override suspend fun download(lang: String) {
        val model = model(lang)
        if (manager.isModelDownloaded(model).await()) return
        // No Wi-Fi requirement: about 30 MB is the reader's call, on whatever
        // connection they are on.
        manager.download(model, DownloadConditions.Builder().build()).await()
    }

    private fun model(lang: String) =
        TranslateRemoteModel.Builder(mlKitLanguage(lang)).build()
}

private class MlKitLanguageDetecting : LanguageDetecting {
    private val client = LanguageIdentification.getClient()

    override suspend fun detect(sample: String): String? {
        if (sample.isBlank()) return null
        val language = client.identifyLanguage(sample).await()
        // ML Kit's "no idea" answer, the same token the page's `lang` uses.
        return language.takeIf { it != UndeterminedLanguage }
    }
}

/** ML Kit answers in its own language constants; anything unknown throws. */
private fun mlKitLanguage(lang: String): String =
    TranslateLanguage.fromLanguageTag(translationLanguageCode(lang))
        ?: error("ML Kit cannot translate $lang")

/** What ML Kit answers when the text says nothing about its language. */
private const val UndeterminedLanguage = "und"

/** One task, one suspend point: ML Kit answers with Play-services `Task`s. */
private suspend fun <T> Task<T>.await(): T =
    suspendCancellableCoroutine { continuation ->
        addOnSuccessListener { value -> if (continuation.isActive) continuation.resume(value) }
        addOnFailureListener { error ->
            if (continuation.isActive) continuation.resumeWithException(error)
        }
        addOnCanceledListener { continuation.cancel() }
    }
