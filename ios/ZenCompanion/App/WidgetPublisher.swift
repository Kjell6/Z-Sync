import CryptoKit
import SwiftUI
import UIKit
import WidgetKit

extension Notification.Name {
    /// A widget's Tabs button: the browser shows the tab switcher.
    static let taraShowTabSwitcher = Notification.Name("taraShowTabSwitcher")
}

/// Keeps the widgets' data in the app group current: the search essentials
/// with their icons and whether an account is signed in. The widgets read the
/// spaces from the app's own spaces cache.
///
/// Every change goes through `update`, which waits a moment so a burst of
/// changes writes once, and reloads the widgets only when something they show
/// actually changed.
@MainActor
final class WidgetPublisher {
    static let shared = WidgetPublisher()

    private var pending: Task<Void, Never>?
    private var lastKey: String?
    private var lastSpacesStamp: Date?

    /// The icon size the tiles are rendered at, in points (drawn at 3x).
    private static let iconSide: CGFloat = 64

    func update(essentials: [SearchEssential], signedIn: Bool, spacesFetchedAt: Date?) {
        let key = Self.key(essentials: essentials, signedIn: signedIn)
        let spacesChanged = spacesFetchedAt != lastSpacesStamp
        // Before the guard: back at what was last written, a change still
        // waiting must not be written over it.
        pending?.cancel()
        guard key != lastKey || spacesChanged else { return }
        pending = Task { [weak self] in
            try? await Task.sleep(for: .milliseconds(400))
            guard !Task.isCancelled, let self else { return }
            let tiles = await Self.renderTiles(essentials)
            guard !Task.isCancelled else { return }
            let data = WidgetData(essentials: tiles, signedIn: signedIn)
            do {
                try data.save()
                Self.pruneIcons(keeping: Set(tiles.compactMap(\.iconFile)))
            } catch {
                return
            }
            self.lastKey = key
            self.lastSpacesStamp = spacesFetchedAt
            WidgetCenter.shared.reloadAllTimelines()
        }
    }

    private static func key(essentials: [SearchEssential], signedIn: Bool) -> String {
        let tiles = essentials.map { "\($0.id)|\($0.url)|\($0.title)|\($0.tab?.icon ?? "")|\($0.tab?.iconURL ?? "")|\($0.tab?.hasStaticIcon == true)" }
        return tiles.joined(separator: "\n") + "#\(signedIn)"
    }

    private static func renderTiles(_ essentials: [SearchEssential]) async -> [WidgetData.Essential] {
        var result: [WidgetData.Essential] = []
        for essential in essentials {
            var iconFile: String?
            if let image = await icon(for: essential), let png = image.pngData() {
                let file = fileName(for: png)
                do {
                    try FileManager.default.createDirectory(
                        at: WidgetData.iconsDirectory, withIntermediateDirectories: true
                    )
                    try png.write(to: WidgetData.iconsDirectory.appendingPathComponent(file), options: .atomic)
                    iconFile = file
                } catch {
                    iconFile = nil
                }
            }
            result.append(WidgetData.Essential(
                id: essential.id,
                url: essential.url,
                title: essential.title,
                iconFile: iconFile,
                tintsIcon: iconFile != nil && tintsIcon(essential),
                letter: essential.initial
            ))
        }
        return result
    }

    /// The same picture the search tile draws: Zen's own icon for a Zen
    /// essential that has one, the page's favicon otherwise.
    private static func icon(for essential: SearchEssential) async -> UIImage? {
        if let tab = essential.tab, tab.hasStaticIcon == true, let icon = tab.icon, !icon.isEmpty {
            let renderer = ImageRenderer(
                content: ZenIconView(icon: icon, size: iconSide * 0.8, foreground: .black)
                    .frame(width: iconSide, height: iconSide)
            )
            renderer.scale = 3
            return renderer.uiImage
        }
        if FaviconResolver.isLocalURL(essential.url) { return nil }
        return await FaviconLoader.shared.image(
            pageURL: essential.url,
            directURL: essential.tab?.iconURL,
            dataURL: FaviconResolver.usableDataURL(essential.tab?.icon)
        )
    }

    /// Zen's own line icons come as black shapes; an emoji keeps its colours.
    private static func tintsIcon(_ essential: SearchEssential) -> Bool {
        guard let tab = essential.tab, tab.hasStaticIcon == true, let icon = tab.icon else { return false }
        return ZenIconView.assetName(for: icon) != nil
    }

    /// Named after the picture itself, so a file the widgets still show is
    /// never overwritten with another picture before the data is saved.
    private static func fileName(for png: Data) -> String {
        SHA256.hash(data: png).prefix(8).map { String(format: "%02x", $0) }.joined() + ".png"
    }

    private static func pruneIcons(keeping files: Set<String>) {
        let directory = WidgetData.iconsDirectory
        guard let names = try? FileManager.default.contentsOfDirectory(atPath: directory.path) else { return }
        for name in names where !files.contains(name) {
            try? FileManager.default.removeItem(at: directory.appendingPathComponent(name))
        }
    }
}
