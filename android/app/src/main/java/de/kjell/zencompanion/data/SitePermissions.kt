package de.kjell.zencompanion.data

import android.Manifest
import android.content.Context
import android.content.SharedPreferences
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
     * Hosts whose certificate the reader chose to go past. The same host is
     * never asked about again, and a private page keeps its own only in memory.
     */
    private val _certificateExceptions = MutableStateFlow<Set<String>>(emptySet())
    val certificateExceptions: StateFlow<Set<String>> = _certificateExceptions.asStateFlow()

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
        _certificateExceptions.value = stored.all.entries.mapNotNull { (key, value) ->
            if (value == true && key.startsWith(CERTIFICATE_PREFIX)) {
                key.removePrefix(CERTIFICATE_PREFIX).takeIf { it.isNotEmpty() }
            } else {
                null
            }
        }.toSet()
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
     * server trust is answered with their own exception from now on, on this
     * phone and only for that host. A private page's store writes nothing down.
     */
    fun isCertificateTrusted(host: String): Boolean =
        foldedSiteHost(host).let { it.isNotEmpty() && it in _certificateExceptions.value }

    fun trustCertificate(host: String) {
        val site = foldedSiteHost(host)
        if (site.isEmpty() || site in _certificateExceptions.value) return
        _certificateExceptions.value = _certificateExceptions.value + site
        prefs?.edit()?.putBoolean(certificateKey(site), true)?.apply()
    }

    /** Asks about the site's certificate again: the next visit stops there. */
    fun forgetCertificate(host: String) {
        val site = foldedSiteHost(host)
        if (site !in _certificateExceptions.value) return
        _certificateExceptions.value = _certificateExceptions.value - site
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
        _certificateExceptions.value = emptySet()
        unanswered.clear()
        explainedSystemAccess.clear()
        // A new answer is already folded, so nothing to move over later.
        prefs?.edit()?.clear()?.putBoolean(FOLDED_KEYS, true)?.apply()
    }

    private fun key(kind: SitePermission, host: String) = "${foldedSiteHost(host)}|${kind.storageValue}"

    /** [site] is already folded: one leading `www.` sits on the stored keys. */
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

        /** Prefix of the boolean keys that record a host the reader went past. */
        const val CERTIFICATE_PREFIX = "certificate|"
    }
}

/**
 * The browser's answers per site, on this phone only: never synced and left
 * out of device backups.
 */
object SitePermissions : SitePermissionStore()
