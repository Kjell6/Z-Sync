import Foundation

/// What another browser handed over, in plain values: no BrowserKit type
/// leaves `BrowserImportTransfer`, so everything here runs on every iOS
/// version and in the tests.
struct BrowserImportBatch: Equatable, Sendable {
    /// A folder or a page in the other browser. They arrive in any order, a
    /// page also before the folder it sits in.
    struct Bookmark: Equatable, Sendable {
        let id: String
        var parentID: String?
        var isFolder = false
        let title: String
        var url: String?
    }

    struct ReadingListItem: Equatable, Sendable {
        let title: String
        let url: String
    }

    /// The other browser's name, as the system knows it.
    var sourceName: String?
    private(set) var bookmarks: [Bookmark] = []
    private(set) var readingList: [ReadingListItem] = []
    /// One entry per address, so a long history does not pile up in memory.
    private(set) var history: [String: BrowserVisit] = [:]
    /// Extensions belong to the other browser and are only counted.
    private(set) var extensions = 0
    /// Everything that arrived, for the progress line.
    private(set) var received = 0

    /// Safari exports from its page in the Settings app, whose name then comes
    /// with Safari's identifier.
    static func sourceName(bundleID: String?, name: String?) -> String? {
        bundleID == "com.apple.mobilesafari" ? "Safari" : name
    }

    mutating func add(_ bookmark: Bookmark) {
        received += 1
        bookmarks.append(bookmark)
    }

    mutating func add(_ item: ReadingListItem) {
        received += 1
        readingList.append(item)
    }

    /// A visit, under the address the history would keep it as. Pages that
    /// never loaded and addresses that are not web pages stay out.
    static let maxVisitCount = 1_000_000

    mutating func addVisit(_ url: URL, title: String, at date: Date, visits: Int, loaded: Bool, now: Date = Date()) {
        received += 1
        guard loaded, let address = BrowserHistoryStore.address(of: url) else { return }
        // A wrong clock must not pin a page to the top of the list for good,
        // and a wild count must leave room for the visits Tara adds to it.
        let count = min(max(1, visits), Self.maxVisitCount)
        let visit = BrowserVisit(url: address, title: title, lastVisited: min(date, now), visits: count)
        history[address] = history[address].map { BrowserHistoryStore.merged($0, visit) } ?? visit
    }

    mutating func addExtension() {
        received += 1
        extensions += 1
    }
}

/// Sorts another browser's data into the app's own. Only this phone's
/// bookmarks and history are touched, never the Zen account.
enum BrowserImport {
    /// What one kind of data brings along.
    struct Count: Equatable, Sendable {
        /// Not in the app yet: these are added.
        var new = 0
        /// Already there, or twice in the import itself: left alone.
        var known = 0

        var total: Int { new + known }
    }

    struct Summary: Equatable, Sendable {
        var bookmarks = Count()
        var readingList = Count()
        var history = Count()
        /// More pages than the history has room for: the oldest stay out.
        var historyWasCut = false

        var hasNews: Bool { bookmarks.new + readingList.new + history.new > 0 }
    }

    // MARK: - Bookmarks

    /// The phone's bookmarks with the other browser's sorted in.
    ///
    /// The other browser's top level becomes the app's top level. A folder
    /// goes into one of the same name at the same place, if there is one. An
    /// address saved anywhere already stays where it is and is not added
    /// again, so a second import only brings what is new. A folder nothing
    /// new goes into is not made.
    static func merge(
        _ batch: BrowserImportBatch,
        into existing: [BookmarkItem],
        readingListTitle: String,
        now: Date = Date()
    ) -> (items: [BookmarkItem], bookmarks: Count, readingList: Count) {
        var target = BookmarkTarget(items: existing, now: now)
        var bookmarks = Count()
        let tree = SourceTree(batch.bookmarks)
        for entry in tree.pages {
            guard let address = webAddress(entry.page.url) else { continue }
            if target.add(address, title: entry.page.title, path: entry.path) {
                bookmarks.new += 1
            } else {
                bookmarks.known += 1
            }
        }
        var readingList = Count()
        for item in batch.readingList {
            guard let address = webAddress(item.url) else { continue }
            if target.add(address, title: item.title, path: [readingListTitle]) {
                readingList.new += 1
            } else {
                readingList.known += 1
            }
        }
        return (target.items, bookmarks, readingList)
    }

    /// Only web pages: a bookmarklet or a browser's own page does nothing here.
    private static func webAddress(_ text: String?) -> String? {
        guard let text = text?.trimmingCharacters(in: .whitespacesAndNewlines),
              let scheme = URLComponents(string: text)?.scheme?.lowercased(),
              scheme == "http" || scheme == "https" else { return nil }
        return text
    }

    /// The other browser's bookmarks as pages with the names of the folders
    /// around them, outermost first, in the order they read there.
    private struct SourceTree {
        private(set) var pages: [(page: BrowserImportBatch.Bookmark, path: [String])] = []

        init(_ arrived: [BrowserImportBatch.Bookmark]) {
            let bookmarks = Self.ordered(arrived)
            let folders = Set(bookmarks.lazy.filter(\.isFolder).map(\.id))
            var children: [String?: [BrowserImportBatch.Bookmark]] = [:]
            for bookmark in bookmarks {
                // A parent that never arrived puts the entry on the top level.
                let parent = bookmark.parentID.flatMap { folders.contains($0) && $0 != bookmark.id ? $0 : nil }
                children[parent, default: []].append(bookmark)
            }
            var opened: Set<String> = []
            func walk(_ parent: String?, path: [String]) {
                for entry in children[parent] ?? [] {
                    if !entry.isFolder {
                        pages.append((entry, path))
                    } else if opened.insert(entry.id).inserted {
                        walk(entry.id, path: path + [entry.title.trimmingCharacters(in: .whitespacesAndNewlines)])
                    }
                }
            }
            walk(nil, path: [])
            // Folders that only contain each other hang on no top level; what
            // they hold must not get lost.
            for folder in bookmarks where folder.isFolder && !opened.contains(folder.id) {
                opened.insert(folder.id)
                walk(folder.id, path: [folder.title.trimmingCharacters(in: .whitespacesAndNewlines)])
            }
        }

        /// The transfer carries no positions, and Safari sends its bookmarks
        /// shuffled. It numbers them, though, in the order they were made,
        /// which is the closest there is. Other identifiers say nothing about
        /// the order, so those stay as they arrived.
        private static func ordered(_ bookmarks: [BrowserImportBatch.Bookmark]) -> [BrowserImportBatch.Bookmark] {
            let numbered = bookmarks.compactMap { bookmark in Int(bookmark.id).map { (number: $0, bookmark: bookmark) } }
            guard numbered.count == bookmarks.count else { return bookmarks }
            return numbered.sorted { $0.number < $1.number }.map(\.bookmark)
        }
    }

    /// The bookmarks being added to, with quick answers to "is this address
    /// saved" and "where is this folder".
    private struct BookmarkTarget {
        private struct Place: Hashable {
            let parent: String?
            let title: String
        }

        private(set) var items: [BookmarkItem]
        private var addresses: Set<String>
        private var folders: [Place: String] = [:]
        private let dateAdded: Int64

        init(items: [BookmarkItem], now: Date) {
            self.items = items
            addresses = Set(items.compactMap { $0.url.map(BookmarkURL.key) })
            for item in items where item.kind == .folder {
                let place = Place(parent: item.parentId, title: item.title)
                // Two folders of one name: the first one, as the list reads.
                if folders[place] == nil { folders[place] = item.id }
            }
            dateAdded = Int64(now.timeIntervalSince1970 * 1000)
        }

        /// False when the address is saved already.
        mutating func add(_ address: String, title: String, path: [String]) -> Bool {
            guard addresses.insert(BookmarkURL.key(address)).inserted else { return false }
            var parent: String?
            for name in path { parent = folder(name, in: parent) }
            let title = title.trimmingCharacters(in: .whitespacesAndNewlines)
            append(.bookmark, title: title.isEmpty ? (URL(string: address)?.host ?? address) : title, url: address, in: parent)
            return true
        }

        private mutating func folder(_ title: String, in parent: String?) -> String {
            let place = Place(parent: parent, title: title)
            if let id = folders[place] { return id }
            let id = append(.folder, title: title, url: nil, in: parent)
            folders[place] = id
            return id
        }

        @discardableResult
        private mutating func append(_ kind: BookmarkItem.Kind, title: String, url: String?, in parent: String?) -> String {
            let id = UUID().uuidString
            items.append(BookmarkItem(id: id, kind: kind, title: title, url: url, parentId: parent, dateAdded: dateAdded))
            return id
        }
    }
}
