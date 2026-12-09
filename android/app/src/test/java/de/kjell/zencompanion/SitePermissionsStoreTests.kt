package de.kjell.zencompanion

import android.content.ContextWrapper
import android.content.SharedPreferences
import de.kjell.zencompanion.data.SitePermission
import de.kjell.zencompanion.data.SitePermissionChoice
import de.kjell.zencompanion.data.SitePermissionStore
import de.kjell.zencompanion.data.SitePermissions
import de.kjell.zencompanion.data.documentLoadedUnderCertificateException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * What the browser remembers per site, read back the way the next launch reads
 * it: the answers on disk are the whole state.
 */
class SitePermissionsStoreTests {

    @Before
    fun forgetSavedPermissions() {
        SitePermissions.clear()
    }

    @Test
    fun aHostWithTwoWwwPrefixesKeepsItsAnswerAcrossARestart() {
        val prefs = FakeSitePermissionStore()
        val context = FakePrefsContext(prefs)
        SitePermissions.start(context)
        SitePermissions.set(SitePermissionChoice.ALLOW, listOf(SitePermission.LOCATION), "www.www.example.com")

        // The next launch reads the same saved keys again.
        SitePermissions.start(context)

        // One leading `www.` was folded off, and the rest of the host stays.
        assertEquals(
            SitePermissionChoice.ALLOW,
            SitePermissions.choice(SitePermission.LOCATION, "www.www.example.com"),
        )
        assertEquals(
            mapOf("www.example.com|location" to SitePermissionChoice.ALLOW),
            SitePermissions.choices.value,
        )
        // It never became the bare host's answer.
        assertNull(SitePermissions.choice(SitePermission.LOCATION, "example.com"))
    }

    @Test
    fun anAnswerSavedUnderWWWStillMovesOverOnTheFirstLaunch() {
        val prefs = FakeSitePermissionStore()
        prefs.values["www.example.com|location"] = SitePermissionChoice.ALLOW.storageValue
        SitePermissions.start(FakePrefsContext(prefs))

        assertEquals(
            mapOf("example.com|location" to SitePermissionChoice.ALLOW),
            SitePermissions.choices.value,
        )
    }

    @Test
    fun anAcceptedCertificateProceedsAndSurvivesARestart() {
        val prefs = FakeSitePermissionStore()
        val context = FakePrefsContext(prefs)
        SitePermissions.start(context)
        SitePermissions.trustCertificate("expired.badssl.com", accepted)

        // The next launch reads the saved exception again: this certificate
        // goes on without a question, another still stops.
        SitePermissions.start(context)
        assertTrue(SitePermissions.isCertificateTrusted("expired.badssl.com", accepted))
        assertFalse(SitePermissions.isCertificateTrusted("expired.badssl.com", other))
        assertFalse(SitePermissions.isCertificateTrusted("self-signed.badssl.com", accepted))
    }

    @Test
    fun wwwAndTheBareHostAreDecidedIndependently() {
        val prefs = FakeSitePermissionStore()
        SitePermissions.start(FakePrefsContext(prefs))
        SitePermissions.trustCertificate("www.example.com", accepted)

        // A certificate exception names one TLS host: only its case folds.
        // Approving `www.example.com` says nothing about `example.com`.
        assertTrue(SitePermissions.isCertificateTrusted("WWW.example.com", accepted))
        assertFalse(SitePermissions.isCertificateTrusted("example.com", accepted))
        assertFalse(SitePermissions.hasCertificateException("example.com"))
        assertFalse(SitePermissions.isCertificateTrusted("maps.example.com", accepted))

        // The other direction is the same: the bare host stays its own.
        SitePermissions.trustCertificate("example.com", other)
        assertTrue(SitePermissions.isCertificateTrusted("example.com", other))
        assertTrue(SitePermissions.isCertificateTrusted("www.example.com", accepted))
        assertEquals(accepted, prefs.values["certificate|www.example.com"])
        assertEquals(other, prefs.values["certificate|example.com"])
    }

    @Test
    fun acceptingTheInsecurePageStoresTheCertificateItPresented() {
        val prefs = FakeSitePermissionStore()
        SitePermissions.start(FakePrefsContext(prefs))
        SitePermissions.rememberPresentedCertificate("expired.badssl.com", accepted)

        // The panel's button names the certificate the error showed.
        SitePermissions.trustCertificate("expired.badssl.com")

        assertTrue(SitePermissions.isCertificateTrusted("expired.badssl.com", accepted))
        assertFalse(SitePermissions.isCertificateTrusted("expired.badssl.com", other))
    }

    @Test
    fun acceptingAgainReplacesTheStoredFingerprint() {
        val prefs = FakeSitePermissionStore()
        SitePermissions.start(FakePrefsContext(prefs))
        SitePermissions.trustCertificate("expired.badssl.com", accepted)
        SitePermissions.trustCertificate("expired.badssl.com", other)

        assertFalse(SitePermissions.isCertificateTrusted("expired.badssl.com", accepted))
        assertTrue(SitePermissions.isCertificateTrusted("expired.badssl.com", other))
        assertEquals(other, prefs.values["certificate|expired.badssl.com"])
    }

    @Test
    fun anOldHostOnlyEntryGrantsNoTrust() {
        val prefs = FakeSitePermissionStore()
        // The earlier version saved a bare boolean for the host, with no
        // certificate to name.
        prefs.values["certificate|expired.badssl.com"] = true
        // A valid exception in the same preferences proves the load keeps the
        // entries it can read: these assertions would pass if it dropped them
        // all.
        prefs.values["certificate|valid.example.com"] = accepted
        SitePermissions.start(FakePrefsContext(prefs))

        assertFalse(SitePermissions.isCertificateTrusted("expired.badssl.com", accepted))
        assertFalse(SitePermissions.hasCertificateException("expired.badssl.com"))
        // The valid entry survives beside the legacy one.
        assertTrue(SitePermissions.isCertificateTrusted("valid.example.com", accepted))
    }

    @Test
    fun aPrivatePagesCertificateExceptionStaysInMemoryOnly() {
        val privateStore = SitePermissionStore()
        privateStore.trustCertificate("expired.badssl.com", accepted)
        assertTrue(privateStore.isCertificateTrusted("expired.badssl.com", accepted))

        // Nothing was written down: the next launch's store knows nothing.
        SitePermissions.start(FakePrefsContext(FakeSitePermissionStore()))
        assertFalse(SitePermissions.isCertificateTrusted("expired.badssl.com", accepted))
    }

    @Test
    fun forgettingACertificateExceptionAsksAgain() {
        val prefs = FakeSitePermissionStore()
        SitePermissions.start(FakePrefsContext(prefs))
        SitePermissions.trustCertificate("expired.badssl.com", accepted)
        // The removal has something to remove: the negative below is a change,
        // not an empty fixture.
        assertTrue(SitePermissions.isCertificateTrusted("expired.badssl.com", accepted))
        SitePermissions.forgetCertificate("expired.badssl.com")

        assertFalse(SitePermissions.isCertificateTrusted("expired.badssl.com", accepted))
        SitePermissions.start(FakePrefsContext(prefs))
        assertFalse(SitePermissions.isCertificateTrusted("expired.badssl.com", accepted))
    }

    @Test
    fun clearingForgetsCertificateExceptionsToo() {
        val prefs = FakeSitePermissionStore()
        SitePermissions.start(FakePrefsContext(prefs))
        SitePermissions.trustCertificate("expired.badssl.com", accepted)
        // The clear has something to clear: the negative below is a change,
        // not an empty fixture.
        assertTrue(SitePermissions.isCertificateTrusted("expired.badssl.com", accepted))
        SitePermissions.clear()

        assertFalse(SitePermissions.isCertificateTrusted("expired.badssl.com", accepted))
        // The clear is written down too: the next launch reads the same prefs
        // and still knows nothing.
        SitePermissions.start(FakePrefsContext(prefs))
        assertFalse(SitePermissions.isCertificateTrusted("expired.badssl.com", accepted))
    }

    @Test
    fun aReloadWithoutAnSslErrorStillSeesTheException() {
        SitePermissions.start(FakePrefsContext(FakeSitePermissionStore()))
        SitePermissions.trustCertificate("expired.badssl.com", accepted)

        // Chromium remembers the proceed, so a reload raises no SSL error to
        // watch. The committed page's own certificate decides, and it is the
        // one the reader accepted, load after load.
        repeat(2) {
            assertTrue(
                documentLoadedUnderCertificateException("expired.badssl.com", accepted, SitePermissions)
            )
        }

        // Another certificate on the same host, or no certificate at all, is
        // not the reader's exception.
        assertFalse(
            documentLoadedUnderCertificateException("expired.badssl.com", other, SitePermissions)
        )
        assertFalse(documentLoadedUnderCertificateException(null, accepted, SitePermissions))
        assertFalse(documentLoadedUnderCertificateException("expired.badssl.com", null, SitePermissions))
    }

    private companion object {
        const val accepted = "aa11bb22cc33"
        const val other = "dd44ee55ff66"
    }
}

/** A Context that only hands out the saved answers. */
private class FakePrefsContext(private val prefs: SharedPreferences) : ContextWrapper(null) {
    override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
}

/** Saved answers in memory, kept across the simulated launches. */
private class FakeSitePermissionStore : SharedPreferences {
    val values = mutableMapOf<String, Any?>()

    override fun getAll(): MutableMap<String, *> = values

    override fun getString(key: String?, defValue: String?): String? = values[key] as? String ?: defValue

    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
        @Suppress("UNCHECKED_CAST")
        (values[key] as? MutableSet<String>) ?: defValues

    override fun getInt(key: String?, defValue: Int): Int = values[key] as? Int ?: defValue

    override fun getLong(key: String?, defValue: Long): Long = values[key] as? Long ?: defValue

    override fun getFloat(key: String?, defValue: Float): Float = values[key] as? Float ?: defValue

    override fun getBoolean(key: String?, defValue: Boolean): Boolean = values[key] as? Boolean ?: defValue

    override fun contains(key: String?): Boolean = values.containsKey(key)

    override fun edit(): SharedPreferences.Editor = FakeEditor()

    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit

    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit

    private inner class FakeEditor : SharedPreferences.Editor {
        private val changed = mutableMapOf<String, Any?>()
        private val removed = mutableSetOf<String>()
        private var cleared = false

        override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
            if (key != null && value != null) changed[key] = value
        }

        override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = apply {
            if (key != null) changed[key] = values
        }

        override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply {
            if (key != null) changed[key] = value
        }

        override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply {
            if (key != null) changed[key] = value
        }

        override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply {
            if (key != null) changed[key] = value
        }

        override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply {
            if (key != null) changed[key] = value
        }

        override fun remove(key: String?): SharedPreferences.Editor = apply {
            if (key != null) removed += key
        }

        override fun clear(): SharedPreferences.Editor = apply { cleared = true }

        override fun commit(): Boolean {
            apply()
            return true
        }

        override fun apply() {
            if (cleared) values.clear()
            removed.forEach(values::remove)
            values.putAll(changed)
        }
    }
}
