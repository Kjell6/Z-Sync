import SwiftUI
import UIKit

/// The address editor, drawn by UIKit itself.
///
/// A native UIKit text view in the bar's pill, so the editing state looks
/// standard: system caret and selection, the `.webSearch` keyboard, dictation
/// and the normal edit menu (copy, look up, speak, scan text). Re-drawing any
/// of that in SwiftUI only approximates it. Unlike Safari's one-line field it
/// wraps a long address onto more lines, so all of it can be read.
struct NativeAddressField: UIViewRepresentable {
    @Binding var text: String
    var placeholder: String
    var ink: UIColor
    var caret: UIColor
    /// Owned by the screen: when this flips, the field takes or gives up
    /// first responder, so the keyboard follows the chrome.
    var isFocused: Bool
    var onSubmit: () -> Void
    var onFocusChange: (Bool) -> Void

    /// A long address wraps instead of scrolling sideways, up to this many
    /// lines; past them the field scrolls inside itself.
    static let maxLines = 5

    func makeCoordinator() -> Coordinator {
        Coordinator(self)
    }

    func makeUIView(context: Context) -> AddressTextView {
        let field = AddressTextView()
        field.delegate = context.coordinator
        field.backgroundColor = .clear
        field.returnKeyType = .go
        field.keyboardType = .webSearch
        field.textContentType = .URL
        field.autocapitalizationType = .none
        field.autocorrectionType = .no
        field.spellCheckingType = .no
        field.smartDashesType = .no
        field.smartQuotesType = .no
        field.font = .preferredFont(forTextStyle: .body)
        field.adjustsFontForContentSizeCategory = true
        field.textAlignment = .natural
        field.textContainer.lineFragmentPadding = 0
        field.isScrollEnabled = false
        field.showsHorizontalScrollIndicator = false
        // Past the last line the field scrolls, and its indicator runs beside
        // the text, in the air before the clear button, not over the letters.
        // The pill's own clip still cuts the text at its edge.
        field.clipsToBounds = false
        field.setContentHuggingPriority(.defaultLow, for: .horizontal)
        field.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        apply(to: field)
        return field
    }

    func updateUIView(_ field: AddressTextView, context: Context) {
        context.coordinator.parent = self
        apply(to: field)
        // Never fight the field's own text: writing while the user types would
        // move the caret to the end on every keystroke.
        if field.text != text {
            field.text = text
            field.textDidChangeFromOutside()
        }
        // The keyboard follows the chrome's state, but never from inside the
        // update: `becomeFirstResponder` asks SwiftUI for the focus item, which
        // runs the view graph again and comes back here, still not first
        // responder, and asks once more — a main thread pinned at 100% with the
        // app frozen. Asking outside the update, once per change, breaks it.
        if isFocused, !field.isFirstResponder {
            context.coordinator.requestFocus(field, focused: true)
        } else if !isFocused, field.isFirstResponder {
            context.coordinator.requestFocus(field, focused: false)
        }
    }

    /// As tall as its lines, up to `maxLines`; never shorter than the bar, so a
    /// single line sits in the pill exactly as the old one-line field did.
    func sizeThatFits(_ proposal: ProposedViewSize, uiView field: AddressTextView, context: Context) -> CGSize? {
        guard let width = proposal.width, width.isFinite, width > 0 else { return nil }
        let height = field.fittingHeight(width: width, maxLines: Self.maxLines)
        return CGSize(width: width, height: height)
    }

    private func apply(to field: AddressTextView) {
        field.textColor = ink
        field.tintColor = caret
        field.placeholder = placeholder
        field.placeholderColor = ink.withAlphaComponent(0.45)
    }

    final class Coordinator: NSObject, UITextViewDelegate {
        var parent: NativeAddressField
        /// A focus change is waiting for the next runloop turn.
        private var focusRequestPending = false

        init(_ parent: NativeAddressField) {
            self.parent = parent
        }

        /// Takes or gives up first responder one turn after the update that
        /// asked for it. One request at a time, so a re-entrant update cannot
        /// pile another one on top.
        func requestFocus(_ field: UITextView, focused: Bool) {
            guard !focusRequestPending else { return }
            focusRequestPending = true
            DispatchQueue.main.async { [weak self, weak field] in
                guard let self, let field, field.window != nil else {
                    self?.focusRequestPending = false
                    return
                }
                self.focusRequestPending = false
                // The screen may have changed its mind while this waited.
                if focused, self.parent.isFocused, !field.isFirstResponder {
                    field.becomeFirstResponder()
                } else if !focused, !self.parent.isFocused, field.isFirstResponder {
                    field.resignFirstResponder()
                }
            }
        }

        func textViewDidChange(_ textView: UITextView) {
            (textView as? AddressTextView)?.textDidChangeFromOutside()
            parent.text = textView.text ?? ""
        }

        func textViewDidBeginEditing(_ textView: UITextView) {
            parent.onFocusChange(true)
            // Safari hands the whole address over, ready to be replaced. Do it
            // once the field is first responder and laid out: selecting inline
            // leaves the highlight drawn against the previous layout.
            DispatchQueue.main.async {
                guard textView.isFirstResponder else { return }
                textView.selectedTextRange = textView.textRange(
                    from: textView.beginningOfDocument,
                    to: textView.endOfDocument
                )
            }
        }

        func textViewDidEndEditing(_ textView: UITextView) {
            parent.onFocusChange(false)
        }

        /// The address wraps, but it is one line of text: Return is Go, and
        /// line breaks that come in with pasted or dictated text become
        /// spaces, the way the one-line field took them.
        func textView(
            _ textView: UITextView,
            shouldChangeTextIn range: NSRange,
            replacementText text: String
        ) -> Bool {
            if text == "\n" || text == "\r" || text == "\r\n" {
                parent.onSubmit()
                return false
            }
            guard text.contains(where: \.isNewline) else { return true }
            let cleaned = AddressTextView.singleLine(text)
            guard let start = textView.position(from: textView.beginningOfDocument, offset: range.location),
                  let end = textView.position(from: start, offset: range.length),
                  let target = textView.textRange(from: start, to: end)
            else { return false }
            // Through the text input, so undo and the caret behave as for any
            // other edit.
            textView.replace(target, withText: cleaned)
            textViewDidChange(textView)
            return false
        }
    }
}

/// The text view behind the address field: wraps the address, grows with it
/// and draws its own placeholder, which `UITextView` has none of.
final class AddressTextView: UITextView, NSLayoutManagerDelegate {
    private let placeholderLabel = UILabel()
    /// The text stack is built here, on TextKit 1: only its layout manager
    /// lets the field choose where a line may break. The storage is kept,
    /// since the layout manager and container only hold on to it weakly.
    private let storage: NSTextStorage

    var placeholder: String = "" {
        didSet {
            placeholderLabel.text = placeholder
            accessibilityLabel = placeholder
        }
    }

    var placeholderColor: UIColor = .placeholderText {
        didSet { placeholderLabel.textColor = placeholderColor }
    }

    override var font: UIFont? {
        didSet { placeholderLabel.font = font }
    }

    override var textAlignment: NSTextAlignment {
        didSet { placeholderLabel.textAlignment = textAlignment }
    }

    init() {
        let storage = NSTextStorage()
        let layout = NSLayoutManager()
        let container = NSTextContainer(size: CGSize(width: 0, height: CGFloat.greatestFiniteMagnitude))
        container.widthTracksTextView = true
        storage.addLayoutManager(layout)
        layout.addTextContainer(container)
        self.storage = storage
        super.init(frame: .zero, textContainer: container)
        layout.delegate = self
        placeholderLabel.numberOfLines = 1
        placeholderLabel.adjustsFontForContentSizeCategory = true
        placeholderLabel.isAccessibilityElement = false
        addSubview(placeholderLabel)
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// Line breaks as spaces, one for each break (a "\r\n" counts as one).
    static func singleLine(_ text: String) -> String {
        String(text.map { $0.isNewline ? " " : $0 })
    }

    /// How far right of the text the scroll indicator runs.
    private static let indicatorOffset: CGFloat = 8

    /// The bar's height: one line stands in its middle, as before.
    private var minimumHeight: CGFloat { MiniBrowserChromeMetrics.navBarHeight }

    /// Air above and below the text once it runs to more than one line.
    private var verticalInset: CGFloat {
        let line = font?.lineHeight ?? 22
        return max(8, ((minimumHeight - line) / 2).rounded(.down))
    }

    func fittingHeight(width: CGFloat, maxLines: Int) -> CGFloat {
        let inset = verticalInset
        let textInset = UIEdgeInsets(top: inset, left: 0, bottom: inset, right: 0)
        if textContainerInset != textInset {
            textContainerInset = textInset
        }
        let indicatorInset = UIEdgeInsets(top: inset, left: 0, bottom: inset, right: -Self.indicatorOffset)
        if verticalScrollIndicatorInsets != indicatorInset {
            verticalScrollIndicatorInsets = indicatorInset
        }
        let line = font?.lineHeight ?? 22
        let cap = (line * CGFloat(maxLines) + inset * 2).rounded(.up)
        let content = sizeThatFits(CGSize(width: width, height: .greatestFiniteMagnitude)).height
        let height = min(max(content.rounded(.up), minimumHeight), cap)
        // Past the cap the lines scroll inside the field; below it the field
        // is as tall as its text and has nothing to scroll.
        let scrolls = content > cap + 0.5
        if isScrollEnabled != scrolls {
            isScrollEnabled = scrolls
        }
        return height
    }

    /// A line may only end at a space. Everything between two spaces (a URL,
    /// a long run of letters) runs to the end of the line and goes on with
    /// the next character, instead of breaking early at its slashes, dashes
    /// and question marks and leaving the line short. A run longer than a
    /// line then breaks at the line's last character.
    static func allowsBreak(before index: Int, in text: NSString) -> Bool {
        guard index > 0, index <= text.length else { return true }
        // The whole character before the boundary, so an emoji's second half
        // never counts as a space.
        let range = text.rangeOfComposedCharacterSequence(at: index - 1)
        let previous = text.substring(with: range)
        return !previous.isEmpty && previous.allSatisfy(\.isWhitespace)
    }

    func layoutManager(
        _ layoutManager: NSLayoutManager,
        shouldBreakLineByWordBeforeCharacterAt charIndex: Int
    ) -> Bool {
        Self.allowsBreak(before: charIndex, in: storage.string as NSString)
    }

    private func applyLineBreaks() {
        let mode = NSLineBreakMode.byWordWrapping
        let style = NSMutableParagraphStyle()
        style.lineBreakMode = mode
        // No hyphens: an address or a long run of letters is not a word to
        // split at its syllables, which left lines short with a dash at the
        // end. A word too long for a line breaks at the line's last character.
        style.hyphenationFactor = 0
        style.usesDefaultHyphenation = false
        typingAttributes[.paragraphStyle] = style
        let storage = textStorage
        guard storage.length > 0 else { return }
        let current = storage.attribute(.paragraphStyle, at: 0, effectiveRange: nil) as? NSParagraphStyle
        if current == nil || current?.lineBreakMode != mode || current?.usesDefaultHyphenation != false {
            // Only the paragraph style: the characters, the caret and any
            // text still being composed stay as they are.
            storage.addAttribute(.paragraphStyle, value: style, range: NSRange(location: 0, length: storage.length))
        }
    }

    /// Text set from code or typed: the placeholder, the wrapping and the
    /// height follow.
    func textDidChangeFromOutside() {
        applyLineBreaks()
        placeholderLabel.isHidden = !text.isEmpty
        invalidateIntrinsicContentSize()
        if isScrollEnabled, isFirstResponder, let range = selectedTextRange {
            scrollRectToVisible(caretRect(for: range.end), animated: false)
        }
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        placeholderLabel.isHidden = !text.isEmpty
        let inset = textContainerInset
        let lineHeight = font?.lineHeight ?? 22
        placeholderLabel.frame = CGRect(
            x: inset.left + textContainer.lineFragmentPadding,
            y: inset.top,
            width: max(0, bounds.width - inset.left - inset.right - textContainer.lineFragmentPadding * 2),
            height: lineHeight.rounded(.up)
        )
    }
}
