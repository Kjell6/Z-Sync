import SwiftUI
import UIKit

/// Names and folder lists for bookmark destinations, shared by the browser's
/// saved-to row, the share sheet and the bookmarks page.
///
/// Android port: `BookmarkDestinationNames` in `ui/bookmarks/BookmarkDestinations.kt`.
enum BookmarkDestinationNames {
    /// "Z-Sync Bookmarks" (the app's name, `AppBrand.name`) or "Zen Bookmarks".
    static func sourceTitle(_ source: BookmarksSource) -> String {
        switch source {
        case .local: return String(localized: "bookmarks.app_title \(AppBrand.name)")
        case .zen: return String(localized: "bookmarks.zen_title")
        }
    }

    /// The image a source carries in menus.
    static func sourceImage(_ source: BookmarksSource) -> UIImage? {
        switch source {
        case .local: return UIImage(systemName: "bookmark")
        case .zen: return zenMark ?? UIImage(systemName: "bookmark.circle")
        }
    }

    /// Zen's bookmark mark at symbol size: a submenu header draws its image
    /// at full size, so the asset is scaled down once here.
    private static let zenMark: UIImage? = {
        guard let asset = UIImage(named: "zen-bookmark") else { return nil }
        let side: CGFloat = 20
        let scale = min(side / asset.size.width, side / asset.size.height)
        let size = CGSize(width: asset.size.width * scale, height: asset.size.height * scale)
        return UIGraphicsImageRenderer(size: size).image { _ in
            asset.draw(in: CGRect(origin: .zero, size: size))
        }.withRenderingMode(.alwaysTemplate)
    }()

    /// One folder a bookmark can go into, with its nesting depth.
    struct FolderEntry: Equatable {
        let id: String
        let name: String
        let depth: Int
    }

    /// Every folder of a source, outer folders first. Zen's Mobile Bookmarks
    /// is the source itself (its root destination), so its subfolders come
    /// first at the top depth and the other roots follow.
    static func folders(in tree: [BookmarkNode], source: BookmarksSource, excluding excluded: String? = nil) -> [FolderEntry] {
        var out: [FolderEntry] = []
        var visited = Set<String>()
        func walk(_ nodes: [BookmarkNode], depth: Int) {
            for node in nodes where node.kind == .folder && node.id != excluded && visited.insert(node.id).inserted {
                out.append(FolderEntry(id: node.id, name: folderName(node), depth: depth))
                walk(node.children, depth: depth + 1)
            }
        }
        switch source {
        case .local:
            walk(tree, depth: 0)
        case .zen:
            if let mobile = tree.first(where: { $0.id == "mobile" }) {
                walk(mobile.children, depth: 0)
            }
            walk(tree.filter { $0.id != "mobile" }, depth: 0)
        }
        return out
    }

    static func folderName(_ node: BookmarkNode) -> String {
        node.title.isEmpty ? String(localized: "bookmarks.untitled_folder") : node.title
    }

    /// The pill's text: the source at its root, its folder otherwise. The
    /// source leads only when more than one source is on. `compact` names a
    /// source at its root "Custom" or "Zen", for a row that already says
    /// "Bookmarks".
    static func title(
        for destination: BookmarkDestination,
        trees: [BookmarksSource: [BookmarkNode]],
        showsSource: Bool,
        compact: Bool = false
    ) -> String {
        let source = showsSource
            ? (compact ? shortTitle(destination.source) : sourceTitle(destination.source))
            : String(localized: "bookmarks.title")
        guard let folderId = destination.folderId else { return source }
        let folder = trees[destination.source]?
            .lazy.compactMap { $0.node(withID: folderId) }.first
            .map(folderName) ?? String(localized: "bookmarks.untitled_folder")
        // The compact pill names only the folder: its icon says "folder", and
        // the menu names the source.
        guard showsSource, !compact else { return folder }
        return "\(shortTitle(destination.source)) · \(folder)"
    }

    /// "Z-Sync" (`AppBrand.name`) or "Zen".
    static func shortTitle(_ source: BookmarksSource) -> String {
        switch source {
        case .local: return AppBrand.name
        case .zen: return String(localized: "bookmarks.zen_short")
        }
    }
}

/// The bookmark destination menu, in two steps. With two sources the first
/// level lists only the sources; each opens its places: "Bookmarks" (the
/// source's own top level, like Safari's root row) and its folders. With one
/// source its places show right away. A source whose folder holds the page
/// names that folder as subtitle.
///
/// Declared in reading order: the button fixes its element order, so the
/// menu reads the same whether it opens above or below the button.
enum BookmarkDestinationMenus {
    static func menu(
        destination: BookmarkDestination?,
        sources: [BookmarksSource],
        trees: [BookmarksSource: [BookmarkNode]],
        onSelect: @escaping (BookmarkDestination) -> Void
    ) -> UIMenu {
        if sources.count == 1, let only = sources.first {
            return UIMenu(children: places(of: only, destination: destination, trees: trees, onSelect: onSelect))
        }
        let submenus: [UIMenuElement] = sources.map { source in
            let current = destination?.source == source ? destination : nil
            let submenu = UIMenu(
                title: BookmarkDestinationNames.sourceTitle(source),
                image: BookmarkDestinationNames.sourceImage(source),
                children: places(of: source, destination: destination, trees: trees, onSelect: onSelect)
            )
            if let current, current.folderId != nil {
                submenu.subtitle = BookmarkDestinationNames.title(for: current, trees: trees, showsSource: false)
            }
            return submenu
        }
        return UIMenu(children: submenus)
    }

    /// "Bookmarks" (the top level), then the source's folders (nested ones
    /// indented). Not "No Folder": the top level is a place, not a lesser
    /// choice.
    private static func places(
        of source: BookmarksSource,
        destination: BookmarkDestination?,
        trees: [BookmarksSource: [BookmarkNode]],
        onSelect: @escaping (BookmarkDestination) -> Void
    ) -> [UIMenuElement] {
        let atRoot = destination?.source == source && destination?.folderId == nil
        let root = UIAction(
            title: String(localized: "bookmarks.title"),
            image: UIImage(systemName: "bookmark"),
            state: atRoot ? .on : .off
        ) { _ in onSelect(BookmarkDestination(source: source)) }
        let entries = BookmarkDestinationNames.folders(in: trees[source] ?? [], source: source)
        let folders: [UIMenuElement] = entries.map { entry in
            let indent = String(repeating: "\u{2003}", count: entry.depth)
            let selected = destination?.source == source && destination?.folderId == entry.id
            return UIAction(
                title: indent + entry.name,
                image: UIImage(systemName: "folder"),
                state: selected ? .on : .off
            ) { _ in onSelect(BookmarkDestination(source: source, folderId: entry.id)) }
        }
        guard !folders.isEmpty else { return [root] }
        return [UIMenu(options: .displayInline, children: [root]), UIMenu(options: .displayInline, children: folders)]
    }
}

/// Native menu button for the bookmark destination, styled like
/// `PinDestinationMenuButton`: the destination's icon, its name and the popup
/// chevron, sized by UIKit so a long name never truncates mid-update.
struct BookmarkDestinationMenuButton: UIViewRepresentable {
    let destination: BookmarkDestination?
    let sources: [BookmarksSource]
    let trees: [BookmarksSource: [BookmarkNode]]
    let scheme: ColorScheme
    var titleSize: CGFloat = 15
    /// Short source names at the root ("Custom", "Zen").
    var compact: Bool = false
    var isEnabled: Bool = true
    var inkColor: UIColor? = nil
    let onSelect: (BookmarkDestination) -> Void
    var onMenuWillOpen: () -> Void = {}
    var onMenuDidDismiss: () -> Void = {}

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIView(context: Context) -> UIButton {
        let button = BookmarkMenuUIButton()
        button.coordinator = context.coordinator
        button.showsMenuAsPrimaryAction = true
        button.preferredMenuElementOrder = .fixed
        button.menu = context.coordinator.makeMenu()
        button.configurationUpdateHandler = { button in
            let pressed = button.isHighlighted
            let changes = { button.alpha = pressed ? 0.58 : 1 }
            if UIAccessibility.isReduceMotionEnabled {
                changes()
            } else {
                UIView.animate(
                    withDuration: 0.08,
                    delay: 0,
                    options: [.beginFromCurrentState, .allowUserInteraction, .curveEaseOut],
                    animations: changes
                )
            }
        }
        button.isEnabled = isEnabled
        button.setContentHuggingPriority(.required, for: .horizontal)
        button.setContentCompressionResistancePriority(.required, for: .horizontal)
        updateButton(button, context: context)
        return button
    }

    func sizeThatFits(_ proposal: ProposedViewSize, uiView: UIButton, context: Context) -> CGSize? {
        let intrinsic = uiView.intrinsicContentSize
        let width = proposal.width.map { min(intrinsic.width, $0) } ?? intrinsic.width
        return CGSize(width: width, height: intrinsic.height)
    }

    func updateUIView(_ uiView: UIButton, context: Context) {
        context.coordinator.parent = self
        uiView.isEnabled = isEnabled
        updateButton(uiView, context: context)
        if let button = uiView as? BookmarkMenuUIButton, !button.isMenuPresented {
            uiView.menu = context.coordinator.makeMenu()
        }
    }

    private func updateButton(_ button: UIButton, context: Context) {
        var config = UIButton.Configuration.plain()
        config.contentInsets = .zero
        config.titleLineBreakMode = .byTruncatingTail
        let fallbackInk = scheme == .dark ? UIColor.white : UIColor(red: 0.1, green: 0.1, blue: 0.12, alpha: 1.0)
        let ink = inkColor ?? fallbackInk
        button.tintColor = ink
        config.baseForegroundColor = ink

        let title = destination.map {
            BookmarkDestinationNames.title(
                for: $0, trees: trees, showsSource: sources.count > 1, compact: compact
            )
        } ?? String(localized: "bookmarks.title")
        var titleAttr = AttributedString(title)
        titleAttr.font = UIFontMetrics(forTextStyle: titleSize < 17 ? .subheadline : .body).scaledFont(
            for: .systemFont(ofSize: titleSize, weight: .semibold),
            compatibleWith: UITraitCollection(
                preferredContentSizeCategory: UIContentSizeCategory(context.environment.dynamicTypeSize)
            )
        )
        titleAttr.foregroundColor = ink
        config.attributedTitle = titleAttr

        let image: UIImage?
        if destination?.folderId != nil {
            image = UIImage(systemName: "folder.fill")
        } else if let source = destination?.source {
            image = BookmarkDestinationNames.sourceImage(source)
        } else {
            image = UIImage(systemName: "bookmark")
        }
        if let image {
            config.image = image.withTintColor(ink, renderingMode: .alwaysOriginal)
                .applyingSymbolConfiguration(.init(pointSize: titleSize, weight: .semibold))
            config.imagePlacement = .leading
            config.imagePadding = 7
        }
        config.indicator = .popup
        button.configuration = config
    }

    final class Coordinator: NSObject {
        var parent: BookmarkDestinationMenuButton

        init(_ parent: BookmarkDestinationMenuButton) { self.parent = parent }

        func makeMenu() -> UIMenu {
            BookmarkDestinationMenus.menu(
                destination: parent.destination,
                sources: parent.sources,
                trees: parent.trees,
                onSelect: { [weak self] in self?.parent.onSelect($0) }
            )
        }

        func menuDidOpen() { parent.onMenuWillOpen() }
        func menuDidDismiss() { parent.onMenuDidDismiss() }
    }
}

/// Reports its own menu's open and close, like `PinMenuButton`.
final class BookmarkMenuUIButton: UIButton {
    weak var coordinator: BookmarkDestinationMenuButton.Coordinator?
    var isMenuPresented = false

    override func contextMenuInteraction(
        _ interaction: UIContextMenuInteraction,
        willDisplayMenuFor configuration: UIContextMenuConfiguration,
        animator: UIContextMenuInteractionAnimating?
    ) {
        super.contextMenuInteraction(interaction, willDisplayMenuFor: configuration, animator: animator)
        isMenuPresented = true
        coordinator?.menuDidOpen()
    }

    override func contextMenuInteraction(
        _ interaction: UIContextMenuInteraction,
        willEndFor configuration: UIContextMenuConfiguration,
        animator: UIContextMenuInteractionAnimating?
    ) {
        super.contextMenuInteraction(interaction, willEndFor: configuration, animator: animator)
        isMenuPresented = false
        guard let animator else {
            coordinator?.menuDidDismiss()
            return
        }
        animator.addCompletion { [weak self] in self?.coordinator?.menuDidDismiss() }
    }
}
