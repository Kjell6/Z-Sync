package de.kjell.zencompanion.ui.browser.translation

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Google's on-device translation, through ML Kit: the language id is the
 * unbundled Play-services model (a small APK), the translation models are
 * downloaded per language when the reader agrees to it. Nothing here sends
 * page text anywhere.
 */
class MlKitPageTranslation(context: Context) {
    /** The application's context: the packs outlive the screen that made them. */
    private val appContext = context.applicationContext

    val packs: LanguagePacks = MlKitLanguagePacks(appContext)
    val detecting: LanguageDetecting = MlKitLanguageDetecting()

    /** Whether ML Kit translates [language] at all. */
    fun supports(language: String): Boolean =
        TranslateLanguage.fromLanguageTag(language) != null

    /** A translator for one language pair; [PageTranslator] keeps it per page. */
    fun translator(source: String, target: String): PageTextTranslating =
        MlKitPageTextTranslating(source, target)
}

/** One string per call; the translator keeps the calls in flight, not the engine. */
private class MlKitPageTextTranslating(source: String, target: String) : PageTextTranslating {
    private val translator: Translator = Translation.getClient(
        TranslatorOptions.Builder()
            .setSourceLanguage(mlKitLanguage(source))
            .setTargetLanguage(mlKitLanguage(target))
            .build(),
    )

    override suspend fun translate(text: String): String = translator.translate(text).await()

    override fun close() {
        runCatching { translator.close() }
    }
}

/** The translation models on the device; downloads only when asked. */
private class MlKitLanguagePacks(private val context: Context) : LanguagePacks {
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
        // Offline, Play services hands back a download task that stays pending
        // instead of failing, so waiting for it would leave the menu on
        // "Cancel translation" for ever. A device with no usable network gets
        // the failure at once instead; the run's own safety timeout covers a
        // network that drops mid-download.
        if (!hasUsableNetwork()) {
            throw IOException("No network to download the $lang language pack.")
        }
        // No Wi-Fi requirement: about 30 MB is the reader's call, on whatever
        // connection they are on.
        manager.download(model, DownloadConditions.Builder().build()).await()
    }

    /**
     * Whether the phone has a network at all. Only a missing network fails
     * here: a network the system has not validated (a strict DNS, some VPNs)
     * may still download, so ML Kit is left to answer, under the run's
     * safety timeout. Without the service, ML Kit is left to answer too.
     */
    private fun hasUsableNetwork(): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return true
        val network = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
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
