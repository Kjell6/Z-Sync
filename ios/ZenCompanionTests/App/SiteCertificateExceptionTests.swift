import XCTest

@testable import ZenCompanion

/// A certificate the reader chose to go past: the host and that certificate's
/// fingerprint are remembered together, WebKit answers its own trust only for
/// that pair, and a private page keeps the answer only in memory.
@MainActor
final class SiteCertificateExceptionTests: XCTestCase {
    private let accepted = "aa11bb22cc33"
    private let other = "dd44ee55ff66"

    private func makeStore() -> (SitePermissionStore, URL) {
        let file = FileManager.default.temporaryDirectory
            .appendingPathComponent(UUID().uuidString)
            .appendingPathComponent("permissions.json")
        addTeardownBlock { try? FileManager.default.removeItem(at: file.deletingLastPathComponent()) }
        return (SitePermissionStore(fileURL: file), file)
    }

    // MARK: - The decision

    func testAnAcceptedCertificateProceedsAndSurvivesARelaunch() {
        let (store, file) = makeStore()
        store.trustCertificate(host: "expired.badssl.com", fingerprint: accepted)

        // The server trust challenge answers with the reader's exception:
        // this certificate alone proceeds, and the next launch still knows it.
        XCTAssertTrue(store.isCertificateTrusted(host: "expired.badssl.com", fingerprint: accepted))
        XCTAssertTrue(
            SitePermissionStore(fileURL: file)
                .isCertificateTrusted(host: "expired.badssl.com", fingerprint: accepted)
        )
    }

    func testAnotherCertificateOnTheSameHostIsAskedAboutAgain() {
        let store = makeStore().0
        store.trustCertificate(host: "expired.badssl.com", fingerprint: accepted)

        // As in Safari the exception names the certificate, not the host: a
        // different certificate there stops the page again.
        XCTAssertFalse(store.isCertificateTrusted(host: "expired.badssl.com", fingerprint: other))
        XCTAssertFalse(store.isCertificateTrusted(host: "self-signed.badssl.com", fingerprint: accepted))
        XCTAssertFalse(store.isCertificateTrusted(host: "", fingerprint: accepted))
        XCTAssertFalse(store.isCertificateTrusted(host: "expired.badssl.com", fingerprint: ""))
    }

    func testAcceptingAgainReplacesTheStoredFingerprint() {
        let (store, file) = makeStore()
        store.trustCertificate(host: "expired.badssl.com", fingerprint: accepted)
        store.trustCertificate(host: "expired.badssl.com", fingerprint: other)

        XCTAssertFalse(store.isCertificateTrusted(host: "expired.badssl.com", fingerprint: accepted))
        XCTAssertTrue(store.isCertificateTrusted(host: "expired.badssl.com", fingerprint: other))
        XCTAssertTrue(
            SitePermissionStore(fileURL: file)
                .isCertificateTrusted(host: "expired.badssl.com", fingerprint: other)
        )
    }

    func testWWWAndTheBareHostAreDecidedIndependently() {
        let store = makeStore().0
        store.trustCertificate(host: "www.example.com", fingerprint: accepted)

        // A certificate exception names one TLS host: only its case folds.
        // Approving `www.example.com` says nothing about `example.com`.
        XCTAssertTrue(store.isCertificateTrusted(host: "WWW.example.com", fingerprint: accepted))
        XCTAssertFalse(store.isCertificateTrusted(host: "example.com", fingerprint: accepted))
        XCTAssertFalse(store.hasCertificateException(host: "example.com"))
        // A deeper host keeps its own answer too.
        XCTAssertFalse(store.isCertificateTrusted(host: "maps.example.com", fingerprint: accepted))

        // The other direction is the same: the bare host stays its own.
        store.trustCertificate(host: "example.com", fingerprint: other)
        XCTAssertTrue(store.isCertificateTrusted(host: "example.com", fingerprint: other))
        XCTAssertTrue(store.isCertificateTrusted(host: "www.example.com", fingerprint: accepted))
    }

    func testAnOldHostOnlyEntryGrantsNoTrust() {
        let (_, file) = makeStore()
        let certificateFile = file.appendingPathExtension("certificates")
        try? FileManager.default.createDirectory(
            at: certificateFile.deletingLastPathComponent(),
            withIntermediateDirectories: true
        )
        // The earlier version saved a bare list of hosts, with no certificate.
        try? Data(#"["expired.badssl.com"]"#.utf8).write(to: certificateFile)

        let store = SitePermissionStore(fileURL: file)

        XCTAssertFalse(store.isCertificateTrusted(host: "expired.badssl.com", fingerprint: accepted))
        XCTAssertFalse(store.hasCertificateException(host: "expired.badssl.com"))
    }

    func testForgettingAsksAboutTheCertificateAgain() {
        let (store, file) = makeStore()
        store.trustCertificate(host: "expired.badssl.com", fingerprint: accepted)
        // The removal has something to remove: the negative below is a change,
        // not an empty fixture.
        XCTAssertTrue(store.isCertificateTrusted(host: "expired.badssl.com", fingerprint: accepted))
        store.forgetCertificate(host: "expired.badssl.com")

        XCTAssertFalse(store.isCertificateTrusted(host: "expired.badssl.com", fingerprint: accepted))
        XCTAssertFalse(
            SitePermissionStore(fileURL: file)
                .isCertificateTrusted(host: "expired.badssl.com", fingerprint: accepted)
        )
    }

    func testAPrivatePagesExceptionStaysInMemoryOnly() {
        let (saved, file) = makeStore()
        let privateStore = SitePermissionStore.inMemory()
        privateStore.trustCertificate(host: "expired.badssl.com", fingerprint: accepted)

        // The private page goes on within this run, but nothing was written
        // for the next launch.
        XCTAssertTrue(privateStore.isCertificateTrusted(host: "expired.badssl.com", fingerprint: accepted))
        XCTAssertFalse(
            SitePermissionStore(fileURL: file)
                .isCertificateTrusted(host: "expired.badssl.com", fingerprint: accepted)
        )
        XCTAssertFalse(saved.isCertificateTrusted(host: "expired.badssl.com", fingerprint: accepted))
    }

    func testClearingWebsiteDataForgetsTheException() {
        let (store, file) = makeStore()
        store.trustCertificate(host: "expired.badssl.com", fingerprint: accepted)
        // The clear has something to clear: the negative below is a change,
        // not an empty fixture.
        XCTAssertTrue(store.isCertificateTrusted(host: "expired.badssl.com", fingerprint: accepted))
        store.removeAll()

        XCTAssertFalse(store.isCertificateTrusted(host: "expired.badssl.com", fingerprint: accepted))
        // The clear reached the disk too: a fresh store on the same file
        // knows nothing either.
        XCTAssertFalse(
            SitePermissionStore(fileURL: file)
                .isCertificateTrusted(host: "expired.badssl.com", fingerprint: accepted)
        )
    }

    // MARK: - Going past the page

    func testGoingPastTheCertificateErrorStoresTheCertificateItPresented() {
        let (store, _) = makeStore()
        let model = MiniBrowserModel(initialURL: nil, sitePermissions: store)
        let failed = URL(string: "https://expired.badssl.com/")!
        model.loadDidFail(NSError(
            domain: NSURLErrorDomain,
            code: NSURLErrorServerCertificateUntrusted,
            userInfo: [NSURLErrorFailingURLErrorKey: failed]
        ))
        XCTAssertEqual(model.pageError, .insecure)
        model.rememberCertificateFingerprint(accepted, host: "expired.badssl.com")

        model.proceedToUntrustedSite()

        // The failed certificate is the one the reader accepted, and only it.
        XCTAssertTrue(store.isCertificateTrusted(host: "expired.badssl.com", fingerprint: accepted))
        XCTAssertFalse(store.isCertificateTrusted(host: "expired.badssl.com", fingerprint: other))
    }

    // MARK: - The connection

    func testAPageLoadedUnderTheExceptionIsNotAnnouncedAsSecure() {
        let store = makeStore().0
        let model = MiniBrowserModel(
            initialURL: URL(string: "https://expired.badssl.com/"),
            sitePermissions: store
        )

        // This document came in under the reader's exception: no secure label
        // and no empty padlock slot, a warning instead.
        model.pageDidCommit(loadedUnderCertificateException: true)
        XCTAssertEqual(
            MiniBrowserTopBar.connectionLabel(for: model),
            String(localized: "browser.connection_insecure")
        )
        XCTAssertEqual(
            MiniBrowserTopBar.symbol(for: model.effectiveURL, notSecure: true),
            "exclamationmark.triangle.fill"
        )

        // The next document committed without one: secure again, and the
        // symbol goes back to saying nothing for an encrypted page.
        model.pageDidCommit(loadedUnderCertificateException: false)
        XCTAssertEqual(
            MiniBrowserTopBar.connectionLabel(for: model),
            String(localized: "browser.connection_secure")
        )
        XCTAssertNil(MiniBrowserTopBar.symbol(for: model.effectiveURL))
    }

    func testAReloadWithoutAChallengeStillReportsTheException() {
        let store = makeStore().0
        store.trustCertificate(host: "expired.badssl.com", fingerprint: accepted)
        let model = MiniBrowserModel(
            initialURL: URL(string: "https://expired.badssl.com/"),
            sitePermissions: store
        )

        // WebKit reuses the TLS session, so the reload presents no challenge to
        // watch: the committed page's own certificate is what decides, and it
        // is the one the reader accepted, load after load.
        for _ in 0..<2 {
            let notSecure = model.isPageCertificateTrusted(
                host: model.effectiveURL?.host,
                fingerprint: accepted
            )
            XCTAssertTrue(notSecure)
            model.pageDidCommit(loadedUnderCertificateException: notSecure)
            XCTAssertEqual(
                MiniBrowserTopBar.connectionLabel(for: model),
                String(localized: "browser.connection_insecure")
            )
        }

        // Another certificate on the same host is not the reader's exception.
        XCTAssertFalse(model.isPageCertificateTrusted(host: "expired.badssl.com", fingerprint: other))
        XCTAssertFalse(model.isPageCertificateTrusted(host: nil, fingerprint: accepted))
        XCTAssertFalse(model.isPageCertificateTrusted(host: "expired.badssl.com", fingerprint: nil))
    }

    func testARestoredDocumentKeepsItsOwnCertificateStatus() {
        let store = makeStore().0
        store.trustCertificate(host: "expired.badssl.com", fingerprint: accepted)
        let model = MiniBrowserModel(
            initialURL: URL(string: "https://expired.badssl.com/"),
            sitePermissions: store
        )

        // A secure page is on screen, then the reader goes back to the
        // document the exception loaded. The restore reads that document's own
        // trust, not the flag the page it replaced left behind: the warning
        // comes back with it.
        model.pageDidCommit(loadedUnderCertificateException: false)
        XCTAssertEqual(
            MiniBrowserTopBar.connectionLabel(for: model),
            String(localized: "browser.connection_secure")
        )
        model.pageDidRestoreFromCache(loadedUnderCertificateException: true)
        XCTAssertEqual(
            MiniBrowserTopBar.connectionLabel(for: model),
            String(localized: "browser.connection_insecure")
        )

        // And a secure document restored after an excepted one is secure.
        model.pageDidRestoreFromCache(loadedUnderCertificateException: false)
        XCTAssertEqual(
            MiniBrowserTopBar.connectionLabel(for: model),
            String(localized: "browser.connection_secure")
        )
    }
}
