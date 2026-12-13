// Adapted from Leo9481's Tara Browser fork (MIT).
import SwiftUI
import Translation

/// The batch reads running on the session the host handed out. Apple's session
/// must not be used once its configuration changed, so the host ends these
/// reads and waits for them before it opens a new one, even for the same pair.
@MainActor
final class PageSessionReads {
    private var running: [UUID: Task<Void, Error>] = [:]

    /// Reachable from a view's own stored state, which is built before the
    /// modifier's body runs.
    nonisolated init() {}

    /// Runs one batch read, keeping it in hand until it ends. A cancelled read
    /// stops asking Apple for more answers.
    func run(_ body: @escaping @MainActor () async throws -> Void) async throws {
        let id = UUID()
        let read = Task { @MainActor in try await body() }
        running[id] = read
        defer { running[id] = nil }
        try await withTaskCancellationHandler {
            try await read.value
        } onCancel: {
            read.cancel()
        }
    }

    /// Ends every read still going and waits for them: only then may the
    /// session's configuration change.
    func cancelAllAndWait() async {
        let reads = Array(running.values)
        for read in reads { read.cancel() }
        for read in reads { _ = try? await read.value }
    }
}

/// Apple's on-device translation for one open session. The session is only
/// valid while the `translationTask` that handed it over is running.
@available(iOS 18.0, *)
final class ApplePageTextTranslator: PageTextTranslating {
    let session: TranslationSession
    /// The host's record of reads still on this session, when it gave one, so
    /// it can end them before the configuration changes.
    private let reads: PageSessionReads?

    /// Every answer goes to the page as soon as Apple gives it. Waiting for a
    /// group made the paragraph the reader is looking at wait for the ones
    /// after it; the page writes each one the moment it arrives.
    static let flushSize = 1

    init(session: TranslationSession, reads: PageSessionReads? = nil) {
        self.session = session
        self.reads = reads
    }

    func translate(
        _ texts: [String],
        each: @escaping @MainActor ([(index: Int, text: String)]) async throws -> Void
    ) async throws {
        let requests = texts.enumerated().map { offset, text in
            TranslationSession.Request(sourceText: text, clientIdentifier: String(offset))
        }
        let answers = session.translate(batch: requests).map { response in
            AppleBatchAnswers.Answer(
                clientIdentifier: response.clientIdentifier,
                targetText: response.targetText
            )
        }
        let work: @MainActor () async throws -> Void = {
            try await AppleBatchAnswers.read(answers, texts: texts, flushSize: Self.flushSize, each: each)
        }
        if let reads {
            try await reads.run(work)
        } else {
            try await work()
        }
    }

    /// Ends the reads still on this session and waits for them. The run can
    /// end while Apple is still streaming an answer — the page went away, a
    /// new document took over, the reader undid the translation — and the
    /// session must not be stepped after the view that hands it out is gone.
    func endSessionReads() async {
        await reads?.cancelAllAndWait()
    }

    /// The framework's errors, in the ones the browser tells the reader about.
    static func mapped(_ error: Error) -> Error {
        // The reader dismissed the download view: the system throws a
        // `userCancelled` Cocoa error, and the languages may still be
        // downloading. That is not an unsupported pair.
        if (error as? CocoaError)?.code == .userCancelled { return PageTranslationCancelled() }
        if error is CancellationError { return PageTranslationCancelled() }
        if TranslationError.unsupportedSourceLanguage ~= error
            || TranslationError.unsupportedTargetLanguage ~= error
            || TranslationError.unsupportedLanguagePairing ~= error
            || TranslationError.unableToIdentifyLanguage ~= error {
            return PageTranslationUnsupportedPair()
        }
        return error
    }
}

/// Reads Apple's answers for one batch and hands them to the page one at a
/// time, as they come: the paragraph the reader looks at changes the moment
/// Apple has it, not when the rest of the batch does.
///
/// A batch that fails part-way has still answered the texts it yielded first.
/// Those answers go to the page before the error: the page's pump is waiting
/// for them, and no retry would bring them back. A failure from the delivery
/// itself is the caller's own and is not followed by a second attempt.
@available(iOS 18.0, *)
enum AppleBatchAnswers {
    /// One answer out of Apple's batch, as the translator reads it.
    struct Answer: Equatable, Sendable {
        let clientIdentifier: String?
        let targetText: String
    }

    static func read<S: AsyncSequence>(
        _ answers: S,
        texts: [String],
        flushSize: Int,
        each: @escaping @MainActor ([(index: Int, text: String)]) async throws -> Void
    ) async throws where S.Element == Answer {
        var group: [(index: Int, text: String)] = []
        group.reserveCapacity(flushSize)
        // The stream is stepped by hand, so an error from the page taking an
        // answer is never mistaken for an error from Apple: only the latter
        // has answers that still belong to the page.
        var iterator = answers.makeAsyncIterator()
        while true {
            // A read the host ended must not step the session again: Apple's
            // session is unusable once its configuration changed, and it is
            // waiting for this read to finish before it changes.
            if Task.isCancelled { return }
            let answer: S.Element
            do {
                guard let next = try await iterator.next() else { break }
                answer = next
            } catch {
                // Apple failed part-way: what it answered first still belongs
                // to the page, whose pump is waiting for those indices and
                // whose retry would never bring them back.
                if !group.isEmpty { try await each(group) }
                throw ApplePageTextTranslator.mapped(error)
            }
            guard let offset = answer.clientIdentifier.flatMap(Int.init),
                  texts.indices.contains(offset) else { continue }
            group.append((index: offset, text: answer.targetText))
            guard group.count >= flushSize else { continue }
            let batch = group
            group.removeAll(keepingCapacity: true)
            try await each(batch)
        }
        // A text Apple left out never arrives, and the page keeps its words.
        if !group.isEmpty { try await each(group) }
    }
}

/// Apple's own answer for a language pair. Asked before a session is requested
/// so a pair Apple will never translate fails at once, while a download it
/// still needs goes ahead.
enum PageTranslationAvailabilityCheck {
    static func status(
        from source: Locale.Language,
        to target: Locale.Language
    ) async -> PageTranslationAvailabilityStatus {
        guard #available(iOS 18.0, *) else { return .supported }
        switch await LanguageAvailability().status(from: source, to: target) {
        case .installed: return .installed
        case .supported: return .supported
        case .unsupported: return .unsupported
        // A status this build does not know: let the session try, its own
        // error still reaches the reader.
        @unknown default: return .supported
        }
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
    /// The request the configuration was made for. A session created for an
    /// older request is handed back with that request's id, so the translator
    /// can refuse it instead of consuming the newer job's request.
    @State private var configurationRequestID: UUID?
    /// The reads still running on the session this host handed out. They must
    /// be over before the configuration changes.
    @State private var reads = PageSessionReads()

    func body(content: Content) -> some View {
        // Captured by value with the configuration: the task for an older
        // configuration passes its own request's id, not the newest one.
        let sessionRequestID = configurationRequestID
        return content
            .translationTask(configuration) { session in
                guard let sessionRequestID else { return }
                let taken = await translator.resume(
                    with: ApplePageTextTranslator(session: session, reads: reads),
                    requestID: sessionRequestID
                )
                // The closure that holds the session is ending: no batch read
                // may step it afterwards. A session refused for an older
                // request never read anything, and the current run's read is
                // not this one's to end.
                if taken { await reads.cancelAllAndWait() }
            }
            .onChange(of: translator.request, initial: true) { _, request in
                // Also on first appearance: the browser may have been
                // dismissed and shown again while a run waits for its session,
                // and this host starts with no configuration at all.
                let source = request.map { Locale.Language(identifier: $0.source) }
                let target = request.map { Locale.Language(identifier: $0.target) }
                Task { @MainActor in
                    // An older request's change finishing late is not the
                    // newest run's to act on: ending the reads here would stop
                    // the batch the newer request is waiting for.
                    guard translator.request?.id == request?.id else { return }
                    // Apple treats using a session after its configuration
                    // changed as a fatal error. A batch read suspended on the
                    // old session would still step it after the change, so the
                    // reads are ended and waited for first: for a run that
                    // ended, a new run, and a new language pair alike.
                    await reads.cancelAllAndWait()
                    // The run may have ended, or a newer one taken over, while
                    // the reads finished: its request is not this one to open.
                    guard translator.request?.id == request?.id else { return }
                    guard let request, let source, let target else { return }
                    configurationRequestID = request.id
                    if configuration?.source == source, configuration?.target == target {
                        // The same languages again: re-open the session for
                        // this job.
                        configuration?.invalidate()
                    } else {
                        configuration = TranslationSession.Configuration(source: source, target: target)
                    }
                }
            }
    }
}
