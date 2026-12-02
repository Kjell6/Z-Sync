import XCTest

@testable import ZenCompanion

@MainActor
final class SiteTranslationRulesTests: XCTestCase {
    /// A store on its own defaults domain, so nothing lands in the app's.
    private func makeStore() -> (store: SiteTranslationRuleStore, defaults: UserDefaults, domain: String) {
        let domain = "SiteTranslationRulesTests-\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: domain)!
        return (SiteTranslationRuleStore(defaults: defaults), defaults, domain)
    }

    func testRuleFoldsWWWAndCase() {
        let (store, defaults, domain) = makeStore()
        defer { defaults.removePersistentDomain(forName: domain) }

        store.set(.always, for: "WWW.Example.COM.")

        XCTAssertEqual(store.rule(for: "example.com"), .always)
        XCTAssertEqual(store.rule(for: "www.example.com"), .always)
        XCTAssertEqual(store.rule(for: "EXAMPLE.com"), .always)
        // Only the one prefix folds: a subdomain keeps its own rule.
        XCTAssertEqual(store.rule(for: "m.example.com"), .default)
    }

    func testHostLivesInAtMostOneList() {
        let (store, defaults, domain) = makeStore()
        defer { defaults.removePersistentDomain(forName: domain) }

        store.set(.always, for: "example.com")
        store.set(.never, for: "www.example.com")

        XCTAssertEqual(store.rule(for: "example.com"), .never)
        XCTAssertEqual(store.alwaysSites, [])
        XCTAssertEqual(store.neverSites, ["example.com"])

        store.set(.default, for: "example.com")
        XCTAssertEqual(store.rule(for: "example.com"), .default)
        XCTAssertTrue(store.alwaysSites.isEmpty)
        XCTAssertTrue(store.neverSites.isEmpty)
    }

    func testRulesSurviveANewStoreOnTheSameDefaults() {
        let (store, defaults, domain) = makeStore()
        defer { defaults.removePersistentDomain(forName: domain) }

        store.set(.never, for: "example.com")

        let read = SiteTranslationRuleStore(defaults: defaults)
        XCTAssertEqual(read.rule(for: "www.example.com"), .never)
        XCTAssertEqual(read.rule(for: "example.org"), .default)
    }

    /// A private page's store reads nothing and writes nothing down.
    func testInMemoryStoreWritesNothing() {
        let always = SiteTranslationRuleStore.Keys.alwaysSites
        let never = SiteTranslationRuleStore.Keys.neverSites
        // A host this test invents, so a write that reached the persistent
        // defaults would carry it there even if those already held the app's
        // own lists.
        let host = "in-memory-\(UUID().uuidString.lowercased()).example"
        let beforeAlways = UserDefaults.standard.stringArray(forKey: always)
        let beforeNever = UserDefaults.standard.stringArray(forKey: never)

        let store = SiteTranslationRuleStore.inMemory()
        store.set(.never, for: host)

        XCTAssertEqual(store.rule(for: host), .never)
        XCTAssertEqual(store.rule(for: "example.org"), .default)
        XCTAssertFalse((UserDefaults.standard.stringArray(forKey: always) ?? []).contains(host))
        XCTAssertFalse((UserDefaults.standard.stringArray(forKey: never) ?? []).contains(host))
        XCTAssertEqual(UserDefaults.standard.stringArray(forKey: always), beforeAlways)
        XCTAssertEqual(UserDefaults.standard.stringArray(forKey: never), beforeNever)
    }
}
