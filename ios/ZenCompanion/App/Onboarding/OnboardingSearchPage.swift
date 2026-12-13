import SwiftUI

struct SearchEngineCards: View {
    @Binding var selection: String
    /// The reader's own engine, when that is what they search with today.
    /// Others of their own stay in Settings, so the page fits the screen.
    var own: SearchEngine? = nil

    /// One line on each built-in engine; an engine added later shows its
    /// name alone until it gets one.
    private static let details: [String: String] = [
        SearchEngine.duckDuckGo.id: String(localized: "onboarding.search.detail.duckduckgo"),
        SearchEngine.google.id: String(localized: "onboarding.search.detail.google"),
        SearchEngine.ecosia.id: String(localized: "onboarding.search.detail.ecosia"),
        SearchEngine.brave.id: String(localized: "onboarding.search.detail.brave"),
        SearchEngine.bing.id: String(localized: "onboarding.search.detail.bing"),
    ]

    var body: some View {
        VStack(spacing: own == nil ? 10 : 8) {
            ForEach(SearchEngines.builtIn + (own.map { [$0] } ?? [])) { engine in
                OnboardingChoiceCard(
                    title: engine.displayName,
                    detail: engine == own ? String(localized: "onboarding.search.detail.own") : Self.details[engine.id],
                    selected: selection == engine.id,
                    height: own == nil ? 68 : 58,
                    action: { selection = engine.id }
                ) {
                    EngineIcon(engine: engine)
                }
            }
        }
        .padding(.horizontal, 20)
    }
}

/// The engine's logo from the bundle; one without a bundled logo shows its
/// site's icon.
private struct EngineIcon: View {
    let engine: SearchEngine

    var body: some View {
        if UIImage(named: "engine-\(engine.id)") != nil {
            onboardingAsset("engine-\(engine.id)", size: 34, radius: 9)
        } else {
            Favicon(urlString: engine.searchURL(for: "")?.absoluteString ?? "", size: 34)
        }
    }
}
