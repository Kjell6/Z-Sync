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
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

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

/**
 * ML Kit translates one string at a time and takes a moment per call, so a
 * chunk runs several calls at once, [MlKitConcurrentCalls] at most. Answers go
 * back in the order of the texts, in groups of [MlKitStreamGroup], so the page
 * changes while the rest of the chunk is still going.
 */
internal const val MlKitConcurrentCalls = 4
internal const val MlKitStreamGroup = 6

/** One string, translated through [translate], for the concurrent runner. */
internal suspend fun translateTextsConcurrently(
    texts: List<String>,
    each: suspend (List<Pair<Int, String>>) -> Unit,
    limit: Int = MlKitConcurrentCalls,
    translate: suspend (String) -> String,
) {
    coroutineScope {
        val gate = Semaphore(limit)
        val answers = texts.mapIndexed { index, text ->
            async { index to gate.withPermit { translate(text) } }
        }
        var group = ArrayList<Pair<Int, String>>(MlKitStreamGroup)
        for (answer in answers) {
            group += answer.await()
            if (group.size == MlKitStreamGroup) {
                each(group)
                group = ArrayList(MlKitStreamGroup)
            }
        }
        if (group.isNotEmpty()) each(group)
    }
}

/** Runs the translator, several calls at once, answers in input order. */
private class MlKitPageTextTranslating(source: String, target: String) : PageTextTranslating {
    private val translator: Translator = Translation.getClient(
        TranslatorOptions.Builder()
            .setSourceLanguage(mlKitLanguage(source))
            .setTargetLanguage(mlKitLanguage(target))
            .build(),
    )

    override suspend fun translate(texts: List<String>, each: suspend (List<Pair<Int, String>>) -> Unit) {
        translateTextsConcurrently(texts, each) { translator.translate(it).await() }
    }

    override fun close() {
        runCatching { translator.close() }
    }
}

/** The translation models on the device; downloads only when asked. */
private class MlKitLanguagePacks : LanguagePacks {
    // Looked up on first use: ML Kit is not set up where no page is translated.
    private val manager by lazy { RemoteModelManager.getInstance() }

    override suspend fun isDownloaded(lang: String): Boolean =
        // English is built in: a TranslateRemoteModel may not be made for it.
        mlKitLanguage(lang) == TranslateLanguage.ENGLISH ||
            manager.isModelDownloaded(model(lang)).await()

    override suspend fun download(lang: String) {
        // English is built in and cannot be downloaded or deleted.
        if (mlKitLanguage(lang) == TranslateLanguage.ENGLISH) return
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
    private val client by lazy { LanguageIdentification.getClient() }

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
