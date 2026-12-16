import XCTest

@testable import ZenCompanion

/// The same cases as Android's `SavedPageTests`.
final class SavedPageTests: XCTestCase {
    private typealias Address = ZenCompanion.PageAddress

    func testTheSameLink() {
        let pairs = [
            ("https://example.com/a", "https://example.com/a"),
            ("http://www.Example.com/a/", "https://example.com/a"),
            ("https://example.com", "https://example.com/"),
            ("https://example.com:443/a", "https://example.com/a"),
            ("https://example.com/a#history", "https://example.com/a"),
            ("https://example.com/a#:~:text=one%20two", "https://example.com/a"),
            ("https://example.com/a?", "https://example.com/a"),
            ("https://example.com/a?utm_source=x&utm_medium=y", "https://example.com/a"),
            ("https://example.com/a?id=1&fbclid=abc", "https://example.com/a?id=1"),
            ("https://www.instagram.com/p/AbC/?igsh=xyz==", "https://www.instagram.com/p/AbC/"),
            ("https://youtu.be/AbC?si=xyz", "https://youtu.be/AbC"),
            ("https://open.spotify.com/track/1?si=xyz", "https://open.spotify.com/track/1"),
            ("https://x.com/a/status/1?s=20&t=xyz", "https://x.com/a/status/1"),
            ("https://de.wikipedia.org/wiki/K\u{f6}ln", "https://de.wikipedia.org/wiki/K%c3%b6ln"),
            ("https://example.com/a?q=a|b", "https://www.example.com/a?q=a%7Cb"),
            ("https://example.com/a?q[]={\"b c\"}", "https://example.com/a?q%5B%5D=%7B%22b%20c%22%7D"),
        ]
        for (left, right) in pairs {
            XCTAssertFalse(Address.key(left).isEmpty, left)
            XCTAssertEqual(Address.key(left), Address.key(right), "\(left) is \(right)")
        }
    }

    /// A shared link has been through `URL`, which escapes; a synced one has not.
    func testASharedURLIsItsSyncedSpelling() throws {
        for raw in [
            "https://example.com/a?q=a|b",
            "https://example.com/a?q=a b",
            "https://example.com/a?q[]={\"b\"}",
            "https://example.com/a^b`c?q=<d>",
            "https://example.com/a%20b?q=a|b",
            "https://example.com/K\u{f6}ln?q=\u{fc}",
        ] {
            let shared = try XCTUnwrap(URL(string: raw), raw).absoluteString
            XCTAssertEqual(Address.key(shared), Address.key(raw), raw)
        }
    }

    func testDifferentLinks() {
        let pairs = [
            ("https://www.youtube.com/watch?v=one", "https://www.youtube.com/watch?v=two"),
            ("https://www.youtube.com/watch?v=one&t=30", "https://www.youtube.com/watch?v=one"),
            ("https://example.com/a", "https://example.com/b"),
            ("https://example.com/a", "https://example.com"),
            ("https://example.com/aBc", "https://example.com/abc"),
            ("https://a.example.com/", "https://example.com/"),
            ("https://example.com:8443/a", "https://example.com/a"),
            ("https://example.com/#/inbox", "https://example.com/#/settings"),
            ("https://docs.example.com/d#gid=1", "https://docs.example.com/d#gid=2"),
            // Only YouTube's, Spotify's and X's own short names are share marks.
            ("https://example.com/a?si=1", "https://example.com/a"),
            ("https://example.com/a?s=1", "https://example.com/a"),
            ("https://notx.com/a?s=1", "https://notx.com/a"),
            ("ftp://example.com/a", "https://example.com/a"),
        ]
        for (left, right) in pairs {
            XCTAssertNotEqual(Address.key(left), Address.key(right), "\(left) is not \(right)")
        }
    }

    private let link = "https://example.com/a"

    private func tab(_ id: String, _ url: String? = nil) -> ZenCompanion.ZenTab {
        ZenCompanion.ZenTab(id: id, url: url ?? link, title: id)
    }

    func testFoldersAndSplitsCountNormalTabsAndLiveFoldersDoNot() {
        let nested = ZenCompanion.ZenFolder(
            id: "f", name: "f",
            subfolders: [ZenCompanion.ZenFolder(id: "g", name: "g", tabs: [tab("t")])]
        )
        var live = ZenCompanion.ZenFolder(id: "l", name: "l", tabs: [tab("t")])
        live.live = ZenCompanion.ZenLiveFolder(type: "rss")
        let snapshot = ZenCompanion.ZenSnapshot(
            spaces: [
                ZenCompanion.ZenSpace(id: "root", name: "", pinned: [.tab(tab("t"))]),
                ZenCompanion.ZenSpace(id: "folder", name: "", pinned: [.folder(nested)]),
                ZenCompanion.ZenSpace(id: "split", name: "", pinned: [
                    .split(ZenCompanion.ZenSplit(id: "s", gridType: nil, tabs: [tab("o", "https://o.example"), tab("t")])),
                ]),
                ZenCompanion.ZenSpace(id: "normal", name: "", tabs: [.tab(tab("t"))]),
                ZenCompanion.ZenSpace(id: "live", name: "", pinned: [.folder(live)]),
                ZenCompanion.ZenSpace(id: "other", name: "", pinned: [.tab(tab("t", "https://example.com/b"))]),
            ],
            fetchedAt: Date()
        )
        XCTAssertEqual(
            ZenCompanion.SavedPage.places(of: link, in: snapshot),
            ["root": .pinned, "folder": .pinned, "split": .pinned]
        )
    }

    /// Essentials count where the space shows them.
    func testEssentialsCountInTheSpacesThatShowThem() {
        let spaces = [
            ZenCompanion.ZenSpace(id: "work", name: "", containerGuid: "c1"),
            ZenCompanion.ZenSpace(id: "home", name: "", containerGuid: "c2"),
        ]
        var snapshot = ZenCompanion.ZenSnapshot(
            spaces: spaces, essentials: ["c1": [tab("e")]], separateEssentialsPref: true, fetchedAt: Date()
        )
        XCTAssertEqual(ZenCompanion.SavedPage.places(of: link, in: snapshot), ["work": .essential])
        snapshot.separateEssentialsPref = false
        XCTAssertEqual(
            ZenCompanion.SavedPage.places(of: link, in: snapshot),
            ["work": .essential, "home": .essential]
        )
    }
}
