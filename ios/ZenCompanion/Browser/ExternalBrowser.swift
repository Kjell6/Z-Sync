import UIKit

/// Opens a URL with the system default handler (default browser for http(s),
/// or the app that owns a Universal Link — that's iOS, not us).
@MainActor
enum ExternalBrowser {
    /// How long an http(s) address that left the app still counts as this
    /// app's own hand-off when it comes straight back through `onOpenURL`.
    /// Long enough for the system to switch back, short enough that a later
    /// link from another app is a fresh arrival.
    private static let roundTripWindow: TimeInterval = 10

    /// The last web address the app asked the system to open. Isolated to the
    /// main actor, like the UIKit call below, so both share one contract.
    private static var lastHandOff: (url: URL, at: Date)?

    /// Hands the URL to its owner. The completion reports whether anything took
    /// it - a scheme nobody handles fails there, and the caller has to say so.
    /// No `canOpenURL` gate: that would need every scheme in
    /// `LSApplicationQueriesSchemes`, while opening needs none.
    static func open(_ url: URL, completion: ((Bool) -> Void)? = nil) {
        recordHandOff(url)
        UIApplication.shared.open(url, options: [:]) { opened in
            completion?(opened)
        }
    }

    /// A web address offered to the app that claims it as a universal link.
    /// Only that can take an http(s) address, so a site without an installed
    /// app answers false and its page stays.
    static func openUniversalLink(_ url: URL, completion: ((Bool) -> Void)? = nil) {
        UIApplication.shared.open(url, options: [.universalLinksOnly: true]) { opened in
            completion?(opened)
        }
    }

    /// The Settings page where the default browser is picked: Default Apps from
    /// iOS 18.3, before that the app's own page, which carries the choice.
    static var defaultBrowserSettingsURL: URL? {
        if #available(iOS 18.3, *) {
            return URL(string: UIApplication.openDefaultApplicationsSettingsURLString)
        }
        return URL(string: UIApplication.openSettingsURLString)
    }

    /// Remembers a web address the app is about to send out. Only those can
    /// come back to Tara Browser once it holds the browser role.
    static func recordHandOff(_ url: URL, at date: Date = Date()) {
        guard BrowserInput.isWebAddress(url) else { return }
        lastHandOff = (url, date)
    }

    /// True when [url] is the very address this app just handed to the system
    /// and iOS is handing it back, because Tara Browser is the default browser. The
    /// caller opens it in the in-app browser instead of sending it out again,
    /// so the two can never keep passing one link back and forth.
    static func consumeOwnHandOff(_ url: URL, now: Date = Date()) -> Bool {
        guard let handOff = lastHandOff else { return false }
        guard now.timeIntervalSince(handOff.at) <= roundTripWindow else {
            lastHandOff = nil
            return false
        }
        guard handOff.url.absoluteString == url.absoluteString else { return false }
        lastHandOff = nil
        return true
    }
}

/// What the app knows about being the system's default browser.
///
/// iOS answers the question itself (`UIApplication.isDefault`) only about four
/// times a year, so the last answer is kept and asked for again only when it
/// can have changed. A web link handed over by the system is an answer for
/// free: only the default browser gets one.
@MainActor
struct DefaultBrowser {
    /// How long a "yes" counts. After that the app asks again, as the reader
    /// may have picked another browser in the meantime.
    static let answerLifetime: TimeInterval = 120 * 24 * 60 * 60

    private static let isDefaultKey = "default_browser_is_default"
    private static let answeredAtKey = "default_browser_answered_at"

    var defaults: UserDefaults = .standard
    /// The system's answer, nil when it gives none (asked too often, or a
    /// system before iOS 18.2).
    var ask: () -> Bool? = DefaultBrowser.askSystem

    /// The last answer, as long as it counts. Never asks the system.
    func isKnownDefault(now: Date = Date()) -> Bool {
        guard defaults.bool(forKey: Self.isDefaultKey) else { return false }
        return now.timeIntervalSince1970 - defaults.double(forKey: Self.answeredAtKey) < Self.answerLifetime
    }

    /// For a screen that offers the choice: asks the system only when there is
    /// no answer yet or a "yes" has grown old. A "no" stays until the reader
    /// comes back from the system's page (`refresh`) or a link arrives.
    func current(now: Date = Date()) -> Bool {
        if isKnownDefault(now: now) { return true }
        let neverAnswered = defaults.object(forKey: Self.isDefaultKey) == nil
        guard neverAnswered || defaults.bool(forKey: Self.isDefaultKey) else { return false }
        return refresh(now: now)
    }

    /// The reader leaves for the system's page: an earlier "no" may be wrong
    /// from here on, also when the app is ended before they come back.
    func willChoose() {
        guard !defaults.bool(forKey: Self.isDefaultKey) else { return }
        defaults.removeObject(forKey: Self.isDefaultKey)
    }

    /// Asks the system, after the reader was on its Default Apps page.
    @discardableResult
    func refresh(now: Date = Date()) -> Bool {
        guard let answer = ask() else { return isKnownDefault(now: now) }
        record(answer, now: now)
        return answer
    }

    /// The system handed [url] to this app. Its own `tara://` links say
    /// nothing, any app can open those.
    func linkArrived(_ url: URL, now: Date = Date()) {
        guard BrowserInput.isWebAddress(url) else { return }
        record(true, now: now)
    }

    private func record(_ isDefault: Bool, now: Date) {
        defaults.set(isDefault, forKey: Self.isDefaultKey)
        defaults.set(now.timeIntervalSince1970, forKey: Self.answeredAtKey)
    }

    private static func askSystem() -> Bool? {
        guard #available(iOS 18.2, *) else { return nil }
        return try? UIApplication.shared.isDefault(.webBrowser)
    }
}
