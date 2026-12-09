import XCTest

@testable import ZenCompanion

/// A certificate the reader chose to go past: the host is remembered, WebKit
/// answers its own trust, and a private page keeps the answer only in memory.
@MainActor
final class SiteCertificateExceptionTests: XCTestCase {
    private func makeStore() -> (SitePermissionStore, URL) {
        let file = FileManager.default.temporaryDirectory
            .appendingPathComponent(UUID().uuidString)
            .appendingPathComponent("permissions.json")
        addTeardownBlock { try? FileManager.default.removeItem(at: file.deletingLastPathComponent()) }
        return (SitePermissionStore(fileURL: file), file)
    }

    // MARK: - The decision

    func testAnAcceptedHostProceedsAndSurvivesARelaunch() {
        let (store, file) = makeStore()
        store.trustCertificate(host: "expired.badssl.com")

        // The server trust challenge answers with the reader's exception:
        // this host alone proceeds, and the next launch still knows it.
        XCTAssertTrue(store.isCertificateTrusted(host: "expired.badssl.com"))
        XCTAssertTrue(SitePermissionStore(fileURL: file).isCertificateTrusted(host: "expired.badssl.com"))
    }

    func testAnotherHostKeepsWebKitsOwnHandling() {
        let store = makeStore().0
        store.trustCertificate(host: "expired.badssl.com")

        // A different bad certificate still stops the page.
        XCTAssertFalse(store.isCertificateTrusted(host: "self-signed.badssl.com"))
        XCTAssertFalse(store.isCertificateTrusted(host: ""))
    }

    func testOneLevelOfWWWFoldsAsInTheSitePermissions() {
        let store = makeStore().0
        store.trustCertificate(host: "www.example.com")

        XCTAssertTrue(store.isCertificateTrusted(host: "example.com"))
        XCTAssertTrue(store.isCertificateTrusted(host: "WWW.example.com"))
        // Only that one prefix folds: a deeper host keeps its own answer.
        XCTAssertFalse(store.isCertificateTrusted(host: "maps.example.com"))
    }

    func testForgettingAsksAboutTheCertificateAgain() {
        let (store, file) = makeStore()
        store.trustCertificate(host: "expired.badssl.com")
        store.forgetCertificate(host: "expired.badssl.com")

        XCTAssertFalse(store.isCertificateTrusted(host: "expired.badssl.com"))
        XCTAssertFalse(SitePermissionStore(fileURL: file).isCertificateTrusted(host: "expired.badssl.com"))
    }

    func testAPrivatePagesExceptionStaysInMemoryOnly() {
        let (saved, file) = makeStore()
        let privateStore = SitePermissionStore.inMemory()
        privateStore.trustCertificate(host: "expired.badssl.com")

        // The private page goes on within this run, but nothing was written
        // for the next launch.
        XCTAssertTrue(privateStore.isCertificateTrusted(host: "expired.badssl.com"))
        XCTAssertFalse(SitePermissionStore(fileURL: file).isCertificateTrusted(host: "expired.badssl.com"))
        XCTAssertFalse(saved.isCertificateTrusted(host: "expired.badssl.com"))
    }

    func testClearingWebsiteDataForgetsTheException() {
        let (store, file) = makeStore()
        store.trustCertificate(host: "expired.badssl.com")
        store.removeAll()

        XCTAssertFalse(SitePermissionStore(fileURL: file).isCertificateTrusted(host: "expired.badssl.com"))
    }

    // MARK: - Going past the page

    func testGoingPastTheCertificateErrorRemembersTheFailedHost() {
        let (store, _) = makeStore()
        let model = MiniBrowserModel(initialURL: nil, sitePermissions: store)
        let failed = URL(string: "https://expired.badssl.com/")!
        model.loadDidFail(NSError(
            domain: NSURLErrorDomain,
            code: NSURLErrorServerCertificateUntrusted,
            userInfo: [NSURLErrorFailingURLErrorKey: failed]
        ))
        XCTAssertEqual(model.pageError, .insecure)

        model.proceedToUntrustedSite()

        XCTAssertTrue(store.isCertificateTrusted(host: "expired.badssl.com"))
    }
}
