import XCTest

@testable import ZenCompanion

final class BrowserNavigationPolicyTests: XCTestCase {
    func testWebSchemesLoadInWebView() {
        let urls = [
            "https://example.com",
            "http://example.com",
            "about:blank",
            "data:text/plain,hi",
            "blob:https://example.com/1234",
            "file:///tmp/index.html",
            "javascript:void(0)",
        ]
        for raw in urls {
            XCTAssertTrue(
                BrowserNavigationPolicy.loadsInWebView(URL(string: raw)!),
                raw
            )
        }
    }

    func testAppSchemesOpenExternally() {
        let urls = [
            "mailto:test@example.com",
            "tel:+491234567",
            "sms:+491234567",
            "facetime:+491234567",
            "youtube://watch?v=abc",
            "intent://watch?v=abc#Intent;scheme=youtube;end",
        ]
        for raw in urls {
            XCTAssertFalse(
                BrowserNavigationPolicy.loadsInWebView(URL(string: raw)!),
                raw
            )
        }
    }

    func testSchemeMatchingIsCaseInsensitive() {
        XCTAssertTrue(BrowserNavigationPolicy.loadsInWebView(URL(string: "HTTPS://EXAMPLE.COM")!))
    }

    func testUrlWithoutSchemeStaysInWebView() {
        XCTAssertTrue(BrowserNavigationPolicy.loadsInWebView(URL(string: "example.com")!))
    }

    func testNewWindowKeepsHttpAndHttpsInTheSameTab() {
        XCTAssertEqual(
            BrowserNavigationPolicy.sameTabURL(URL(string: "http://www.org.chemie.uni-muenchen.de/ac/kornath/flusssaeure-hf/"))?.absoluteString,
            "http://www.org.chemie.uni-muenchen.de/ac/kornath/flusssaeure-hf/"
        )
        XCTAssertEqual(
            BrowserNavigationPolicy.sameTabURL(URL(string: "https://www.google.com/goto?url=abc"))?.absoluteString,
            "https://www.google.com/goto?url=abc"
        )
    }

    func testBlankNewWindowDoesNotReplaceThePage() {
        XCTAssertNil(BrowserNavigationPolicy.sameTabURL(URL(string: "about:blank")))
        XCTAssertNil(BrowserNavigationPolicy.sameTabURL(URL(string: "about:blank/")))
        XCTAssertNil(BrowserNavigationPolicy.sameTabURL(URL(string: "javascript:void(0)")))
        XCTAssertNil(BrowserNavigationPolicy.sameTabURL(nil))
    }

    /// Another app opens only from a tap in the main page; script, redirect
    /// and iframe navigations are dropped (matches Android `BLOCK`).
    func testOtherAppsOpenOnlyFromATapInTheMainPage() {
        XCTAssertTrue(BrowserNavigationPolicy.opensExternally(userTapped: true, isMainFrame: true))
        XCTAssertFalse(BrowserNavigationPolicy.opensExternally(userTapped: false, isMainFrame: true))
        XCTAssertFalse(BrowserNavigationPolicy.opensExternally(userTapped: true, isMainFrame: false))
        XCTAssertFalse(BrowserNavigationPolicy.opensExternally(userTapped: false, isMainFrame: false))
    }

    /// A message app is what the reader meant: no question in between.
    func testMessageAppsOpenAtOnce() {
        let urls = [
            "mailto:test@example.com",
            "tel:+491234567",
            "sms:+491234567",
            "facetime:+491234567",
            "facetime-audio:+491234567",
        ]
        for raw in urls {
            XCTAssertEqual(
                BrowserNavigationPolicy.externalSchemeAction(
                    URL(string: raw)!, tapped: true, mainFrame: true, askBeforeApps: true
                ),
                .openNow,
                raw
            )
        }
    }

    /// Every other app is named in the question the reader answers.
    func testOtherAppsAreAskedAboutFirst() {
        let known = [
            ("instagram://app", "Instagram"),
            ("whatsapp://send?text=hi", "WhatsApp"),
            ("spotify://track/1", "Spotify"),
            ("youtube://watch?v=abc", "YouTube"),
            ("twitter://user?screen_name=abc", "X"),
            ("x://user?screen_name=abc", "X"),
            ("fb://profile/1", "Facebook"),
            ("facebook://profile/1", "Facebook"),
            ("maps://?q=Berlin", "Maps"),
            ("comgooglemaps://?q=Berlin", "Maps"),
        ]
        for (raw, app) in known {
            XCTAssertEqual(
                BrowserNavigationPolicy.externalSchemeAction(
                    URL(string: raw)!, tapped: true, mainFrame: true, askBeforeApps: true
                ),
                .ask(appName: app),
                raw
            )
            XCTAssertEqual(BrowserNavigationPolicy.appName(forScheme: URL(string: raw)!.scheme), app, raw)
        }
        XCTAssertEqual(
            BrowserNavigationPolicy.externalSchemeAction(
                URL(string: "someapp://open")!, tapped: true, mainFrame: true, askBeforeApps: true
            ),
            .ask(appName: nil)
        )
        XCTAssertNil(BrowserNavigationPolicy.appName(forScheme: "someapp"))
        XCTAssertNil(BrowserNavigationPolicy.appName(forScheme: nil))
    }

    /// Without a tap, or from a subframe, nothing is asked and nothing opens.
    func testAppLinksWithoutATapInTheMainFrameStayPut() {
        let url = URL(string: "instagram://app")!
        XCTAssertEqual(
            BrowserNavigationPolicy.externalSchemeAction(url, tapped: false, mainFrame: true, askBeforeApps: true),
            .block
        )
        XCTAssertEqual(
            BrowserNavigationPolicy.externalSchemeAction(url, tapped: true, mainFrame: false, askBeforeApps: true),
            .block
        )
        XCTAssertEqual(
            BrowserNavigationPolicy.externalSchemeAction(url, tapped: false, mainFrame: false, askBeforeApps: true),
            .block
        )
    }

    /// http(s) never leaves the app on its own: it always stays in the web
    /// view, so no undocumented navigation policy is needed.
    func testWebAddressesNeverOpenAnotherApp() {
        for raw in ["https://example.com", "http://example.com", "about:blank"] {
            XCTAssertEqual(
                BrowserNavigationPolicy.externalSchemeAction(
                    URL(string: raw)!, tapped: true, mainFrame: true, askBeforeApps: true
                ),
                .block,
                raw
            )
        }
    }

    /// Sites such as X send a user agent without Safari's ending to
    /// `x-safari-https://`, which leaves the page blank.
    func testUserAgentEndsLikeSafari() {
        XCTAssertEqual(
            BrowserNavigationPolicy.safariApplicationName(systemVersion: "26.1"),
            "Version/26.1 Mobile/15E148 Safari/604.1"
        )
        XCTAssertEqual(
            BrowserNavigationPolicy.safariApplicationName(systemVersion: "26"),
            "Version/26.0 Mobile/15E148 Safari/604.1"
        )
        XCTAssertEqual(
            BrowserNavigationPolicy.safariApplicationName(systemVersion: "18.6.2"),
            "Version/18.6 Mobile/15E148 Safari/604.1"
        )
    }

    /// Desktop mode must not carry the `Mobile` token, or sites keep serving
    /// the mobile version.
    func testDesktopUserAgentIsSafariOnAMac() {
        let agent = BrowserNavigationPolicy.desktopUserAgent(systemVersion: "26.1")
        XCTAssertEqual(
            agent,
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.1 Safari/605.1.15"
        )
        XCTAssertFalse(agent.contains("Mobile"))
    }

    /// Off, the default: a tapped link to another app opens it at once.
    func testAppSchemesOpenAtOnceUnlessAskingIsOn() {
        let url = URL(string: "instagram://app")!
        XCTAssertEqual(
            BrowserNavigationPolicy.externalSchemeAction(url, tapped: true, mainFrame: true, askBeforeApps: false),
            .openNow
        )
        XCTAssertEqual(
            BrowserNavigationPolicy.externalSchemeAction(url, tapped: false, mainFrame: true, askBeforeApps: false),
            .block
        )
    }

    private func webAction(
        _ target: String,
        from page: String? = "https://www.google.com/search?q=cats",
        tapped: Bool = true,
        mainFrame: Bool = true,
        askBeforeApps: Bool = true
    ) -> BrowserNavigationPolicy.WebLinkAction {
        BrowserNavigationPolicy.webLinkAction(
            from: page.flatMap(URL.init(string:)),
            to: URL(string: target)!,
            tapped: tapped,
            mainFrame: mainFrame,
            askBeforeApps: askBeforeApps
        )
    }

    /// Off, WebKit and iOS go on as always: iOS hands the tap to its app.
    func testWebLinksAreLeftToIOSUnlessAskingIsOn() {
        XCTAssertEqual(webAction("https://www.youtube.com/watch?v=1", askBeforeApps: false), .allow)
    }

    /// On, a tap to a known app's site stays here and the app is offered.
    func testAKnownAppIsOfferedWhileAskingIsOn() {
        XCTAssertEqual(
            webAction("https://www.youtube.com/watch?v=1"),
            .offer(appName: "YouTube", scheme: "youtube")
        )
        XCTAssertEqual(webAction("https://youtu.be/abc"), .offer(appName: "YouTube", scheme: "youtube"))
        XCTAssertEqual(webAction("https://open.spotify.com/track/1"), .offer(appName: "Spotify", scheme: "spotify"))
        // Any other site stays in the browser: iOS doesn't say which app owns it.
        XCTAssertEqual(webAction("https://www.example.com/"), .stayInBrowser)
    }

    /// Only a main frame tap to another site is held back.
    func testOnlyATapToAnotherSiteIsHeldBack() {
        let video = "https://www.youtube.com/watch?v=1"
        XCTAssertEqual(webAction(video, tapped: false), .allow)
        XCTAssertEqual(webAction(video, mainFrame: false), .allow)
        XCTAssertEqual(webAction(video, from: "https://m.youtube.com/"), .allow)
        XCTAssertEqual(webAction("mailto:a@example.com"), .allow)
    }

    /// A subdomain finds its app; a lookalike domain does not.
    func testKnownAppsMatchWholeDomains() {
        XCTAssertEqual(BrowserNavigationPolicy.knownApp(forHost: "m.youtube.com")?.name, "YouTube")
        XCTAssertEqual(BrowserNavigationPolicy.knownApp(forHost: "www.youtube.com.")?.name, "YouTube")
        XCTAssertNil(BrowserNavigationPolicy.knownApp(forHost: "notyoutube.com"))
        XCTAssertNil(BrowserNavigationPolicy.knownApp(forHost: nil))
    }

    /// One Google host, three apps: the kind of file picks the app.
    func testGoogleDocsLinksPickTheirApp() throws {
        let name = { (address: String) in BrowserNavigationPolicy.knownApp(for: try! XCTUnwrap(URL(string: address)))?.name }
        XCTAssertEqual(name("https://docs.google.com/document/d/abc/edit"), "Google Docs")
        XCTAssertEqual(name("https://docs.google.com/spreadsheets/d/abc/edit"), "Google Sheets")
        XCTAssertEqual(name("https://docs.google.com/presentation/d/abc/edit"), "Google Slides")
        XCTAssertEqual(name("https://docs.google.com"), "Google Docs")
        XCTAssertNil(name("https://docs.google.com/forms/d/abc/edit"))
        XCTAssertEqual(name("https://drive.google.com/drive/my-drive"), "Google Drive")
        XCTAssertEqual(name("https://www.youtube.com/watch?v=1"), "YouTube")
    }

    /// Every known app's scheme is declared, or `canOpenURL` always says no.
    func testEveryKnownAppSchemeIsDeclared() {
        let declared = Bundle.main.object(forInfoDictionaryKey: "LSApplicationQueriesSchemes") as? [String] ?? []
        for app in Set(BrowserNavigationPolicy.knownApps.values.map(\.scheme))
            .union(BrowserNavigationPolicy.googleDocsApps.values.map(\.scheme)) {
            XCTAssertTrue(declared.contains(app), app)
        }
    }

    // MARK: - HTTPS-only mode

    func testHTTPSOnlyUpgradesPlainHTTP() {
        let upgraded = HTTPSOnly.upgrade(URL(string: "http://example.com/a?b=1#c")!, except: [])
        XCTAssertEqual(upgraded?.absoluteString, "https://example.com/a?b=1#c")
        XCTAssertEqual(
            HTTPSOnly.upgrade(URL(string: "http://example.com:80/")!, except: [])?.absoluteString,
            "https://example.com/"
        )
    }

    func testHTTPSOnlyLeavesOtherAddressesAlone() {
        let untouched = [
            "https://example.com",
            "about:blank",
            "http://localhost/",
            "http://intranet/",
            "http://printer.local/",
            "http://192.168.1.1/",
            "http://[::1]/",
            "http://example.com:8080/",
        ]
        for raw in untouched {
            XCTAssertNil(HTTPSOnly.upgrade(URL(string: raw)!, except: []), raw)
        }
    }

    func testHTTPSOnlyHonoursTheReadersException() {
        let url = URL(string: "http://Example.com./page")!
        XCTAssertNil(HTTPSOnly.upgrade(url, except: [HTTPSOnly.exceptionKey("example.com")]))
        XCTAssertNotNil(HTTPSOnly.upgrade(url, except: [HTTPSOnly.exceptionKey("other.com")]))
    }

    func testHTTPSOnlyDowngradeIsTheSameAddressOverHTTP() {
        XCTAssertEqual(
            HTTPSOnly.downgrade(URL(string: "https://example.com/a?b=1")!)?.absoluteString,
            "http://example.com/a?b=1"
        )
        XCTAssertNil(HTTPSOnly.downgrade(URL(string: "http://example.com")!))
    }
}
