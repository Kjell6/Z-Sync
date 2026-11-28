// Adapted from Leo9481's Z-Sync fork (MIT).
import SwiftUI
import Translation

/// Apple's on-device translation for one open session. The session is only
/// valid while the `translationTask` that handed it over is running.
@available(iOS 18.0, *)
final class ApplePageTextTranslator: PageTextTranslating {
    let session: TranslationSession

    init(session: TranslationSession) {
        self.session = session
    }

    func translate(_ texts: [String]) async throws -> [String] {
        let requests = texts.enumerated().map { offset, text in
            TranslationSession.Request(sourceText: text, clientIdentifier: String(offset))
        }
        let responses: [TranslationSession.Response]
        do {
            responses = try await session.translations(from: requests)
        } catch {
            throw Self.mapped(error)
        }
        var translated = [String?](repeating: nil, count: texts.count)
        for response in responses {
            guard let offset = response.clientIdentifier.flatMap(Int.init),
                  translated.indices.contains(offset) else { continue }
            translated[offset] = response.targetText
        }
        // A text Apple left out stays empty, and the page keeps its own words.
        return translated.map { $0 ?? "" }
    }

    /// The framework's errors, in the ones the browser tells the reader about.
    static func mapped(_ error: Error) -> Error {
        if TranslationError.unsupportedSourceLanguage ~= error
            || TranslationError.unsupportedTargetLanguage ~= error
            || TranslationError.unsupportedLanguagePairing ~= error
            || TranslationError.unableToIdentifyLanguage ~= error {
            return PageTranslationUnsupportedPair()
        }
        return error
    }
}

/// Hands the page's translator a session whenever it asks for one. Attached
/// once in the browser; the iOS 18 check lives in here so the browser's own
/// view type stays as shallow as it is.
struct PageTranslationTask: ViewModifier {
    var translator: PageTranslator

    func body(content: Content) -> some View {
        if #available(iOS 18.0, *) {
            content.modifier(PageTranslationSessionHost(translator: translator))
        } else {
            content
        }
    }
}

@available(iOS 18.0, *)
private struct PageTranslationSessionHost: ViewModifier {
    var translator: PageTranslator
    @State private var configuration: TranslationSession.Configuration?

    func body(content: Content) -> some View {
        content
            .translationTask(configuration) { session in
                await translator.resume(with: ApplePageTextTranslator(session: session))
            }
            .onChange(of: translator.request) { _, request in
                guard let request else { return }
                let source = Locale.Language(identifier: request.source)
                let target = Locale.Language(identifier: request.target)
                if configuration?.source == source, configuration?.target == target {
                    // The same languages again: re-open the session for this job.
                    configuration?.invalidate()
                } else {
                    configuration = TranslationSession.Configuration(source: source, target: target)
                }
            }
    }
}
