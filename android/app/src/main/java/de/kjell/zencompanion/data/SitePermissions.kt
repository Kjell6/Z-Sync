package de.kjell.zencompanion.data

import android.Manifest
import android.content.Context
import android.content.SharedPreferences
import java.security.MessageDigest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * What a site can ask for. The browser asks first; the system's own question
 * only follows once the reader has allowed the site.
 */
enum class SitePermission(val storageValue: String, val systemPermissions: List<String>) {
    CAMERA("camera", listOf(Manifest.permission.CAMERA)),
    MICROPHONE("microphone", listOf(Manifest.permission.RECORD_AUDIO)),
    LOCATION(
        "location",
        listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
    ),
}

/** A remembered answer for one site. No entry means the browser asks. */
enum class SitePermissionChoice(val storageValue: String) {
    ALLOW("allow"),
    BLOCK("block"),
}

enum class SitePermissionDecision { GRANT, DENY, ASK }

/**
 * A leading `www.` is the same site as the bare host: one answer covers both.
 * Only that one prefix is folded, so maps.google.com keeps its own.
 */
internal fun foldedSiteHost(host: String): String {
    val lower = host.lowercase()
    return if (lower.startsWith("www.")) lower.removePrefix("www.") else lower
}

/**
 * The host a certificate exception names: only its case is normalized. Unlike
 * [foldedSiteHost], a leading `www.` stays, because `www.example.com` and
 * `example.com` are separate TLS hosts: approving one must not approve the
 * other.
 */
internal fun certificateHostKey(host: String): String = host.lowercase()

/**
 * Keys saved before `www.` folded into the bare host keep working: an answer
 * already stored for the bare host wins over the old `www.` one.
 */
internal fun foldedSitePermissionKeys(
    saved: Map<String, SitePermissionChoice>,
): Map<String, SitePermissionChoice> {
    val folded = mutableMapOf<String, SitePermissionChoice>()
    saved.forEach { (key, choice) ->
        val bare = if (key.startsWith("www.")) key.removePrefix("www.") else key
        if (folded[bare] == null || bare == key) folded[bare] = choice
    }
    return folded
}

/**
 * The SHA-256 of a certificate's DER bytes, as lowercase hex: the name the
 * reader's certificate exception is pinned to.
 */
internal fun certificateFingerprint(encoded: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(encoded)
        .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xFF) }

/**
 * Whether a committed document came in under the reader's certificate
 * exception: the certificate its own connection used is the one the reader
 * accepted for that host. Only the page's certificate decides, so a reload
 * (Chromium remembers the proceed and raises no SSL error) is judged the same
 * as the load that asked.
 */
internal fun documentLoadedUnderCertificateException(
    host: String?,
    fingerprint: String?,
    certificateExceptions: SitePermissionStore,
): Boolean {
    if (host.isNullOrEmpty() || fingerprint.isNullOrEmpty()) return false
    return certificateExceptions.isCertificateTrusted(host, fingerprint)
}

/**
 * One blocked kind blocks the whole request, and every kind must be allowed for
 * it to pass without asking.
 */
fun sitePermissionDecision(
    kinds: List<SitePermission>,
    choiceOf: (SitePermission) -> SitePermissionChoice?,
): SitePermissionDecision {
    val answers = kinds.map(choiceOf)
    return when {
        SitePermissionChoice.BLOCK in answers -> SitePermissionDecision.DENY
        answers.isNotEmpty() && answers.all { it == SitePermissionChoice.ALLOW } -> SitePermissionDecision.GRANT
        else -> SitePermissionDecision.ASK
    }
}

/**
 * Answers per site. Without [start] they live in memory only, as private
 * pages' do: see [PrivateBrowsing][de.kjell.zencompanion.ui.browser.PrivateBrowsing].
 *
 * iOS port: `SitePermissionStore` in `Browser/SitePermissions.swift`.
 */
open class SitePermissionStore {
    private var prefs: SharedPreferences? = null

    private val _choices = MutableStateFlow<Map<String, SitePermissionChoice>>(emptyMap())
    val choices: StateFlow<Map<String, SitePermissionChoice>> = _choices.asStateFlow()

    /**
     * The kinds each site has actually asked for, so Site Settings can hide
     * the permissions this site never wanted. A stored answer counts as asked.
     */
    private val _asked = MutableStateFlow<Map<String, Set<SitePermission>>>(emptyMap())
    val asked: StateFlow<Map<String, Set<SitePermission>>> = _asked.asStateFlow()

    /**
     * The certificate the reader chose to go past for a host, as the SHA-256
     * fingerprint of its leaf. As in Safari the exception names that one
     * certificate: the same host presenting another is asked about again. A
     * private page keeps its own only in memory.
     */
    private val _certificateExceptions = MutableStateFlow<Map<String, String>>(emptyMap())
    val certificateExceptions: StateFlow<Map<String, String>> = _certificateExceptions.asStateFlow()

    /**
     * The certificate each host last presented, kept for this store alone: the
     * reader's answer names that one when they go past the insecure page.
     */
    private val presentedCertificates = mutableMapOf<String, String>()

    /** Kinds whose question went unanswered this run: no until the app restarts. */
    private val unanswered = mutableSetOf<String>()

    /** Sites whose closed system access was already explained this run. */
    private val explainedSystemAccess = mutableSetOf<String>()

    /** Reads the saved answers, and from then on writes every change down. */
    fun start(context: Context) {
        val stored = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = stored
        val saved = stored.all.entries.mapNotNull { (key, value) ->
            SitePermissionChoice.entries.firstOrNull { it.storageValue == value }?.let { key to it }
        }.toMap()
        // Folding is a one-time move: run again on the next launch, it would
        // strip the second `www.` its own write left behind.
        val alreadyFolded = stored.getBoolean(FOLDED_KEYS, false)
        val folded = if (alreadyFolded) saved else foldedSitePermissionKeys(saved)
        if (!alreadyFolded) {
            val editor = stored.edit()
            if (folded != saved) editor.clear()
            folded.forEach { (key, choice) -> editor.putString(key, choice.storageValue) }
            editor.putBoolean(FOLDED_KEYS, true)
            editor.apply()
        }
        _choices.value = folded
        // The saved asked kinds, plus every answer: a site that answered a
        // question has asked it, even before this launch knew how to record it.
        val storedAsked: MutableMap<String, Set<SitePermission>> = stored.all.entries.mapNotNull { (key, value) ->
            if (value == true && key.startsWith(ASKED_PREFIX)) {
                key.removePrefix(ASKED_PREFIX).toAskedEntry()
            } else {
                null
            }
        }.groupBy({ it.first }, { it.second }).mapValues { it.value.toSet() }.toMutableMap()
        val migrated = mutableMapOf<String, Set<SitePermission>>()
        folded.keys.forEach { key ->
            val (host, kind) = key.toAskedEntry() ?: return@forEach
            if (kind !in storedAsked[host].orEmpty()) {
                storedAsked[host] = storedAsked[host].orEmpty() + kind
                migrated[host] = migrated[host].orEmpty() + kind
            }
        }
        if (migrated.isNotEmpty()) {
            val editor = stored.edit()
            migrated.forEach { (host, kinds) ->
                kinds.forEach { editor.putBoolean(askedKey(it, host), true) }
            }
            editor.apply()
        }
        _asked.value = storedAsked
        // The exceptions name the certificate itself: a host saved by an older
        // version (a bare boolean) grants nothing, so it asks again.
        _certificateExceptions.value = stored.all.entries.mapNotNull { (key, value) ->
            val fingerprint = value as? String
            if (!fingerprint.isNullOrEmpty() && key.startsWith(CERTIFICATE_PREFIX)) {
                key.removePrefix(CERTIFICATE_PREFIX).takeIf { it.isNotEmpty() }?.let { it to fingerprint }
            } else {
                null
            }
        }.toMap()
    }

    fun decision(kinds: List<SitePermission>, host: String): SitePermissionDecision =
        sitePermissionDecision(kinds) { kind ->
            // A question that went away unanswered is a no for the rest of this
            // run, so the page hears the refusal instead of asking again.
            if (key(kind, host) in unanswered) SitePermissionChoice.BLOCK else choice(kind, host)
        }

    fun choice(kind: SitePermission, host: String): SitePermissionChoice? = _choices.value[key(kind, host)]

    /** The kinds this site has asked for: Site Settings lists only these. */
    fun askedKinds(host: String): Set<SitePermission> = _asked.value[foldedSiteHost(host)].orEmpty()

    /**
     * The site asked for these kinds: remembered even when the question had no
     * answer yet, so Site Settings can offer the choice. Private pages keep
     * theirs in memory only, like their answers.
     */
    fun markAsked(kinds: List<SitePermission>, host: String) {
        val site = foldedSiteHost(host)
        val current = _asked.value[site].orEmpty()
        val added = kinds.filterNot { it in current }
        if (added.isEmpty()) return
        _asked.value = _asked.value + (site to current + added)
        val editor = prefs?.edit()
        added.forEach { editor?.putBoolean(askedKey(it, host), true) }
        editor?.apply()
    }

    /**
     * Nobody answered the question: that is a no for the rest of this run, and
     * only in memory, so the next launch asks again.
     */
    fun markUnanswered(kinds: List<SitePermission>, host: String) {
        kinds.forEach { unanswered += key(it, host) }
    }

    /**
     * True only the first time this run explains that the system refuses a
     * site, so a page asking again just hears the refusal.
     */
    fun shouldExplainSystemAccess(host: String): Boolean = explainedSystemAccess.add(foldedSiteHost(host))

    /**
     * The reader chose to visit a site whose certificate isn't valid: its
     * server trust is answered with their own exception only while that exact
     * host presents that same leaf certificate. Another host, `www.` or not,
     * and another certificate there are not trusted here and get the insecure
     * page again. A private page's store writes nothing down.
     */
    fun isCertificateTrusted(host: String, fingerprint: String): Boolean {
        val site = certificateHostKey(host)
        val presented = fingerprint.lowercase()
        if (site.isEmpty() || presented.isEmpty()) return false
        return _certificateExceptions.value[site] == presented
    }

    /** True while the site has a certificate the reader went past, whichever
     * certificate it is: Site Settings offers the way back on this alone. */
    fun hasCertificateException(host: String): Boolean =
        certificateHostKey(host) in _certificateExceptions.value

    /**
     * The certificate this host presented: kept until the reader answers, so
     * accepting the insecure page stores that one and not another the same
     * host might serve later.
     */
    fun rememberPresentedCertificate(host: String, fingerprint: String) {
        val site = certificateHostKey(host)
        if (site.isEmpty() || fingerprint.isEmpty()) return
        presentedCertificates[site] = fingerprint.lowercase()
    }

    /** Remembers the certificate the reader went past on this host, replacing
     * any earlier one. */
    fun trustCertificate(host: String, fingerprint: String) {
        val site = certificateHostKey(host)
        val accepted = fingerprint.lowercase()
        if (site.isEmpty() || accepted.isEmpty()) return
        if (_certificateExceptions.value[site] == accepted) return
        _certificateExceptions.value = _certificateExceptions.value + (site to accepted)
        prefs?.edit()?.putString(certificateKey(site), accepted)?.apply()
    }

    /**
     * The reader went past this host: the certificate it last presented is the
     * one remembered. Without one there is nothing to name, so nothing is
     * trusted and the next load stops at the error again.
     */
    fun trustCertificate(host: String) {
        val fingerprint = presentedCertificates[certificateHostKey(host)] ?: return
        trustCertificate(host, fingerprint)
    }

    /** Asks about the site's certificate again: the next visit stops there. */
    fun forgetCertificate(host: String) {
        val site = certificateHostKey(host)
        if (site !in _certificateExceptions.value) return
        _certificateExceptions.value = _certificateExceptions.value - site
        presentedCertificates -= site
        prefs?.edit()?.remove(certificateKey(site))?.apply()
    }

    fun set(choice: SitePermissionChoice?, kinds: List<SitePermission>, host: String) {
        // An answer is also proof the site asked.
        markAsked(kinds, host)
        val updated = _choices.value.toMutableMap()
        val editor = prefs?.edit()
        kinds.forEach { kind ->
            val key = key(kind, host)
            // A real answer replaces what an unanswered question left behind.
            unanswered -= key
            if (choice == null) {
                updated.remove(key)
                editor?.remove(key)
            } else {
                updated[key] = choice
                editor?.putString(key, choice.storageValue)
            }
        }
        editor?.apply()
        _choices.value = updated
    }

    fun clear() {
        _choices.value = emptyMap()
        _asked.value = emptyMap()
        _certificateExceptions.value = emptyMap()
        presentedCertificates.clear()
        unanswered.clear()
        explainedSystemAccess.clear()
        // A new answer is already folded, so nothing to move over later.
        prefs?.edit()?.clear()?.putBoolean(FOLDED_KEYS, true)?.apply()
    }

    private fun key(kind: SitePermission, host: String) = "${foldedSiteHost(host)}|${kind.storageValue}"

    /** [site] is already the certificate's key: lowercased, `www.` and all. */
    private fun certificateKey(site: String) = "$CERTIFICATE_PREFIX$site"

    private fun askedKey(kind: SitePermission, host: String) = "$ASKED_PREFIX${key(kind, host)}"

    private fun String.toAskedEntry(): Pair<String, SitePermission>? {
        val separator = lastIndexOf('|')
        if (separator <= 0) return null
        val kind = SitePermission.entries.firstOrNull { it.storageValue == substring(separator + 1) }
            ?: return null
        return foldedSiteHost(substring(0, separator)) to kind
    }

    private companion object {
        const val PREFS = "site_permissions"

        /** Set once the old `www.` keys are folded, so a later launch leaves them alone. */
        const val FOLDED_KEYS = "keys_folded"

        /** Prefix of the boolean keys that record a kind's question arriving. */
        const val ASKED_PREFIX = "asked|"

        /** Prefix of the string keys that pin a host to the certificate the
         * reader went past, by its SHA-256 fingerprint. */
        const val CERTIFICATE_PREFIX = "certificate|"
    }
}

/**
 * The browser's answers per site, on this phone only: never synced and left
 * out of device backups.
 */
object SitePermissions : SitePermissionStore()
