package de.kjell.zencompanion.webapp

import android.webkit.CookieManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

/** A manifest and the address it came from in the end, which its relative addresses start from. */
internal class ManifestFile(val url: String, val text: String)

private const val MAX_BYTES = 512 * 1024
private const val MAX_REDIRECTS = 5
private const val MANIFEST_DEADLINE_MS = 5_000L

/** The manifest [facts] name, with the page's sign-in where the page asks for that. */
internal suspend fun loadManifest(pageUrl: String, facts: PageFacts): ManifestFile? {
    val url = facts.manifestUrl ?: return null
    return withinDeadline(MANIFEST_DEADLINE_MS) {
        download(url, cookies = { hop ->
            if (facts.manifestCredentials && sameOrigin(hop, pageUrl)) CookieManager.getInstance().getCookie(hop) else null
        })
    }
}

/**
 * [block] blocks on the network, which a coroutine's timeout cannot interrupt:
 * it runs on its own and is left behind when [millis] are over. Its download
 * has a deadline of its own and ends by itself.
 */
internal suspend fun <T : Any> withinDeadline(millis: Long, block: suspend () -> T?): T? {
    val work = CoroutineScope(Dispatchers.IO).async { runCatching { block() }.getOrNull() }
    try {
        return withTimeoutOrNull(millis) { work.await() }
    } finally {
        // Also when the dialog closes first: no further download starts.
        work.cancel()
    }
}

/** Follows redirects itself, so [cookies] are chosen again for every address on the way. */
private fun download(address: String, cookies: (String) -> String?): ManifestFile? {
    val end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(MANIFEST_DEADLINE_MS)
    fun left(): Int = TimeUnit.NANOSECONDS.toMillis(end - System.nanoTime()).toInt()
    var current = address
    repeat(MAX_REDIRECTS + 1) {
        if (left() <= 0) return null
        val connection = URL(current).openConnection() as? HttpURLConnection ?: return null
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = left().coerceAtLeast(1)
            connection.readTimeout = left().coerceAtLeast(1)
            cookies(current)?.let { connection.setRequestProperty("Cookie", it) }
            val code = connection.responseCode
            if (code in 300..399) {
                current = resolveUrl(current, connection.getHeaderField("Location") ?: return null) ?: return null
                return@repeat
            }
            if (code !in 200..299) return null
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            connection.inputStream.use { input ->
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (out.size() + count > MAX_BYTES || left() <= 0) return null
                    out.write(buffer, 0, count)
                }
            }
            return ManifestFile(current, out.toString("UTF-8").removePrefix("﻿"))
        } finally {
            connection.disconnect()
        }
    }
    return null
}
