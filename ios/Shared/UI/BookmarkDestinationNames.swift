import SwiftUI
import UIKit

/// Names and folder lists for bookmark destinations, shared by the bookmark
/// sheet and the bookmarks page.
///
/// Android port: `BookmarkDestinationNames` in `ui/bookmarks/BookmarkDestinations.kt`.
enum BookmarkDestinationNames {
    /// "Tara Browser Bookmarks" (the app's name, `AppBrand.name`) or "Zen Bookmarks".
    static func sourceTitle(_ source: BookmarksSource) -> String {
        switch source {
        case .local: return String(localized: "bookmarks.app_title \(AppBrand.name)")
        case .zen: return String(localized: "bookmarks.zen_title")
        }
    }

    /// One folder a bookmark can go into, with its nesting depth.
    struct FolderEntry: Equatable {
        let id: String
        let name: String
        let depth: Int
    }

    /// Every folder of a source, outer folders first. Zen's Mobile Bookmarks
    /// is the source itself (its root destination), so its subfolders come
    /// first at the top depth and the other roots follow. The display-only
    /// synthetic `unfiled` root (SPEC §7.6 tree rule 3) is never offered: no
    /// kept record can be its destination, so the planner would refuse the
    /// write. Its children are still walked: they are real records.
    static func folders(in tree: [BookmarkNode], source: BookmarksSource, excluding excluded: String? = nil) -> [FolderEntry] {
        var out: [FolderEntry] = []
        var visited = Set<String>()
        func walk(_ nodes: [BookmarkNode], depth: Int) {
            for node in nodes where node.kind == .folder && node.id != excluded && visited.insert(node.id).inserted {
                if node.isSynthetic {
                    walk(node.children, depth: depth)
                    continue
                }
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
        // A record may keep a title that is only spaces or newlines: the
        // picker must still show a name. The stored title is left as it is.
        node.title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            ? String(localized: "bookmarks.untitled_folder")
            : node.title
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
            .map(folderName)
            ?? (destination.source == .zen ? ZenBookmarksTree.rootTitles[folderId] : nil)
            ?? String(localized: "bookmarks.untitled_folder")
        // The compact pill names only the folder: its icon says "folder", and
        // the menu names the source.
        guard showsSource, !compact else { return folder }
        return "\(shortTitle(destination.source)) · \(folder)"
    }

    /// "Tara Browser" (`AppBrand.name`) or "Zen".
    static func shortTitle(_ source: BookmarksSource) -> String {
        switch source {
        case .local: return AppBrand.name
        case .zen: return String(localized: "bookmarks.zen_short")
        }
    }
}
