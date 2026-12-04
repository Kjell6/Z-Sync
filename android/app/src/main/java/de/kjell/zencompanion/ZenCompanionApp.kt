package de.kjell.zencompanion

import android.app.Application
import de.kjell.zencompanion.data.AndroidWhatsNewRepository
import de.kjell.zencompanion.data.AppContextHolder
import de.kjell.zencompanion.data.BrowserDownloadHistory
import de.kjell.zencompanion.data.BrowserHistory
import de.kjell.zencompanion.data.ClosedPages
import de.kjell.zencompanion.data.ContentBlocking
import de.kjell.zencompanion.data.SitePermissions
import de.kjell.zencompanion.data.SiteTranslationRulesStore
import de.kjell.zencompanion.favicon.FaviconLoader
import de.kjell.zencompanion.ui.browser.BrowserDownloadCentre

class ZenCompanionApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Before anything writes preferences: tells an update from a fresh
        // install, so only returning readers get release notes.
        AndroidWhatsNewRepository(this).recordFirstLaunch(BuildConfig.VERSION_NAME)
        AppContextHolder.initialize(this)
        FaviconLoader.initialize(this)
        ContentBlocking.start(this)
        SitePermissions.start(this)
        SiteTranslationRulesStore.start(this)
        BrowserHistory.start(this)
        ClosedPages.start(this)
        BrowserDownloadHistory.start(this)
        BrowserDownloadCentre.init(this)
    }
}
