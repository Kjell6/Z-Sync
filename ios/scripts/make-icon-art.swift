#!/usr/bin/env swift
// Builds the generated alternate app icons (the colour variants of the
// primary icon in `icons` below) into ios/AppIcons, then exports the
// carousel picture of every icon there and of the primary icon.
//
//   cd ios && swift scripts/make-icon-art.swift              # build + pictures
//   cd ios && swift scripts/make-icon-art.swift --previews   # pictures only
//
// Icons drawn by hand in Icon Composer live in ios/AppIcons too. This script
// only rewrites the bundles it generates, so hand-made ones are kept; run
// it with --previews after changing one. Full steps: docs/app-icons.md.

import AppKit
import CoreGraphics
import Foundation

// MARK: - Icon definitions

struct RGB { var r, g, b: Double }

func hex(_ value: UInt32) -> RGB {
    RGB(r: Double((value >> 16) & 255) / 255, g: Double((value >> 8) & 255) / 255, b: Double(value & 255) / 255)
}

/// Icon Composer colour string for a fill.
func p3(_ c: RGB) -> String {
    String(format: "display-p3:%.5f,%.5f,%.5f,1.00000", c.r, c.g, c.b)
}

enum Art {
    /// The standard rings as vector art, in one colour.
    case flat(rings: RGB)
    /// Rings that run through colours and dissolve into grain.
    case grainRings(stops: [RGB])
    /// Plain rings on a full-bleed grainy gradient.
    case grainBackground(stops: [RGB], rings: RGB)
}

struct Icon {
    let name: String
    let fill: RGB
    let art: Art
}

let paper = hex(0xF8FAF9)

let icons: [Icon] = [
    Icon(name: "AppIconMidnight", fill: hex(0x16181D), art: .flat(rings: paper)),
    Icon(name: "AppIconOcean", fill: hex(0x1B4F86), art: .flat(rings: paper)),
    Icon(name: "AppIconPlum", fill: hex(0x4C2A5E), art: .flat(rings: paper)),
    Icon(name: "AppIconClay", fill: hex(0xB4553A), art: .flat(rings: paper)),
    Icon(name: "AppIconPaper", fill: hex(0xF3F5F4), art: .flat(rings: hex(0x264540))),
    Icon(
        name: "AppIconAurora",
        fill: hex(0x0E1518),
        art: .grainRings(stops: [hex(0xF2F7C9), hex(0x57E0B0), hex(0x1F8FB5), hex(0x3A2A8C)])
    ),
    Icon(
        name: "AppIconEmber",
        fill: hex(0x140E12),
        art: .grainRings(stops: [hex(0xFFE3A8), hex(0xFF8A3D), hex(0xE5336B), hex(0x5B1C78)])
    ),
    Icon(
        name: "AppIconDusk",
        fill: hex(0x2A2350),
        art: .grainBackground(stops: [hex(0xFFB48A), hex(0xD9598C), hex(0x5A3AA6), hex(0x1C2257)], rings: paper)
    ),
]

// MARK: - Source art

let root = URL(fileURLWithPath: FileManager.default.currentDirectoryPath)
let sourceSVG = root.appendingPathComponent("AppIcon.icon/Assets/Icon_Art (Edit Me)(7) 1 [Vectorized].svg")
let outputRoot = root.appendingPathComponent("AppIcons")
let previewRoot = root.appendingPathComponent("ZenCompanion/Supporter/IconPreviews.xcassets")
/// Pictures of the Debug-only placeholder icons get their own catalog, which
/// Release leaves out (EXCLUDED_SOURCE_FILE_NAMES in project.yml). Keep in
/// step with `AppIconChoice.placeholders`.
let placeholderPreviewRoot = root.appendingPathComponent("ZenCompanion/Supporter/PlaceholderIconPreviews.xcassets")
let placeholderNames: Set<String> = ["AppIconPlum", "AppIconAurora", "AppIconEmber", "AppIconDusk"]
let ictool = "/Applications/Xcode.app/Contents/Applications/Icon Composer.app/Contents/Executables/ictool"
let side = 1024
let fm = FileManager.default

let svg = try String(contentsOf: sourceSVG, encoding: .utf8)

/// The source art uses absolute M, C and Z only.
func ringPaths(in svg: String) -> [CGPath] {
    let regex = try! NSRegularExpression(pattern: #"<path d="([^"]+)""#)
    let range = NSRange(svg.startIndex..., in: svg)
    return regex.matches(in: svg, range: range).map { match in
        let data = String(svg[Range(match.range(at: 1), in: svg)!])
        let path = CGMutablePath()
        let scanner = Scanner(string: data)
        scanner.charactersToBeSkipped = CharacterSet.whitespaces.union(CharacterSet(charactersIn: ","))
        var command = "M"
        func number() -> CGFloat { CGFloat(scanner.scanDouble() ?? 0) }
        func flip(_ x: CGFloat, _ y: CGFloat) -> CGPoint { CGPoint(x: x, y: CGFloat(side) - y) }
        while !scanner.isAtEnd {
            if let letter = scanner.scanCharacter(), letter.isLetter {
                command = String(letter)
            } else {
                scanner.currentIndex = data.index(before: scanner.currentIndex)
            }
            switch command {
            case "M":
                let (x, y) = (number(), number())
                path.move(to: flip(x, y))
                command = "L"
            case "L":
                let (x, y) = (number(), number())
                path.addLine(to: flip(x, y))
            case "C":
                let (x1, y1, x2, y2, x, y) = (number(), number(), number(), number(), number(), number())
                path.addCurve(to: flip(x, y), control1: flip(x1, y1), control2: flip(x2, y2))
            case "Z", "z":
                path.closeSubpath()
            default:
                fatalError("Unsupported SVG command \(command)")
            }
        }
        return path
    }
}

let rings = ringPaths(in: svg)

// MARK: - Rendering

/// Repeatable noise, so a rebuild does not change every PNG.
struct Noise {
    var state: UInt64 = 0x9E37_79B9_7F4A_7C15
    mutating func next() -> Double {
        state ^= state << 13
        state ^= state >> 7
        state ^= state << 17
        return Double(state % 1_000_000) / 1_000_000
    }
}

func mix(_ a: Double, _ b: Double, _ t: Double) -> Double { a + (b - a) * t }

func sample(_ stops: [RGB], _ t: Double) -> RGB {
    let scaled = min(max(t, 0), 0.9999) * Double(stops.count - 1)
    let index = Int(scaled)
    let f = scaled - Double(index)
    let (a, b) = (stops[index], stops[index + 1])
    return RGB(r: mix(a.r, b.r, f), g: mix(a.g, b.g, f), b: mix(a.b, b.b, f))
}

func smooth(_ low: Double, _ high: Double, _ x: Double) -> Double {
    let t = min(max((x - low) / (high - low), 0), 1)
    return t * t * (3 - 2 * t)
}

/// Coverage of the rings, one byte per pixel, top row first.
func ringMask() -> [UInt8] {
    var mask = [UInt8](repeating: 0, count: side * side)
    mask.withUnsafeMutableBytes { raw in
        let context = CGContext(
            data: raw.baseAddress, width: side, height: side, bitsPerComponent: 8,
            bytesPerRow: side, space: CGColorSpaceCreateDeviceGray(),
            bitmapInfo: CGImageAlphaInfo.none.rawValue
        )!
        context.setFillColor(gray: 1, alpha: 1)
        for ring in rings {
            context.addPath(ring)
            context.fillPath(using: .evenOdd)
        }
    }
    return mask
}

func writePNG(_ pixels: inout [UInt8], to url: URL) throws {
    let space = CGColorSpace(name: CGColorSpace.displayP3)!
    let image: CGImage = pixels.withUnsafeMutableBytes { raw in
        CGContext(
            data: raw.baseAddress, width: side, height: side, bitsPerComponent: 8,
            bytesPerRow: side * 4, space: space,
            bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
        )!.makeImage()!
    }
    let rep = NSBitmapImageRep(cgImage: image)
    try rep.representation(using: .png, properties: [:])!.write(to: url)
}

/// Rings lit from the top left, with colour breaking up into grain as it
/// falls away. The stipple is what gives the gradient its texture.
func renderGrainRings(stops: [RGB], to url: URL) throws {
    let mask = ringMask()
    var noise = Noise()
    var pixels = [UInt8](repeating: 0, count: side * side * 4)
    for y in 0..<side {
        for x in 0..<side {
            let coverage = Double(mask[y * side + x]) / 255
            guard coverage > 0 else { continue }
            let (u, v) = (Double(x) / Double(side), Double(y) / Double(side))
            let t = u * 0.45 + v * 0.75 - 0.08
            let colour = sample(stops, t + (noise.next() - 0.5) * 0.05)
            // Solid at the lit end, thinning to about a fifth at the far end.
            let density = 1 - 0.8 * smooth(0.42, 1.02, t)
            let keep = noise.next() < density ? 1.0 : 0.14
            let shade = 0.9 + noise.next() * 0.2
            let alpha = coverage * keep
            pixels[(y * side + x) * 4] = UInt8(min(colour.r * shade, 1) * alpha * 255)
            pixels[(y * side + x) * 4 + 1] = UInt8(min(colour.g * shade, 1) * alpha * 255)
            pixels[(y * side + x) * 4 + 2] = UInt8(min(colour.b * shade, 1) * alpha * 255)
            pixels[(y * side + x) * 4 + 3] = UInt8(alpha * 255)
        }
    }
    try writePNG(&pixels, to: url)
}

/// A full-bleed glow with film grain over it. Opaque, so it replaces the fill.
func renderGrainBackground(stops: [RGB], to url: URL) throws {
    var noise = Noise()
    var pixels = [UInt8](repeating: 255, count: side * side * 4)
    for y in 0..<side {
        for x in 0..<side {
            let (u, v) = (Double(x) / Double(side), Double(y) / Double(side))
            let distance = ((u - 0.72) * (u - 0.72) + (v - 0.08) * (v - 0.08)).squareRoot()
            let colour = sample(stops, distance * 0.92 + (noise.next() - 0.5) * 0.11)
            let shade = 0.93 + noise.next() * 0.14
            pixels[(y * side + x) * 4] = UInt8(min(colour.r * shade, 1) * 255)
            pixels[(y * side + x) * 4 + 1] = UInt8(min(colour.g * shade, 1) * 255)
            pixels[(y * side + x) * 4 + 2] = UInt8(min(colour.b * shade, 1) * 255)
        }
    }
    try writePNG(&pixels, to: url)
}

func svgHex(_ c: RGB) -> String {
    String(format: "#%02X%02X%02X", Int(c.r * 255 + 0.5), Int(c.g * 255 + 0.5), Int(c.b * 255 + 0.5))
}

func flatSVG(_ colour: RGB) -> String {
    svg.replacingOccurrences(of: "#F8FAF9", with: svgHex(colour))
}

func manifest(fill: RGB, layers: [(file: String, glass: Bool)]) -> [String: Any] {
    let platforms: [String: Any] = ["circles": ["watchOS"], "squares": "shared"]
    let groups = layers.reversed().map { layer -> [String: Any] in
        let name = (layer.file as NSString).deletingPathExtension
        return [
            "layers": [["image-name": layer.file, "name": name, "glass": layer.glass]],
            "shadow": ["kind": "neutral", "opacity": 0.5],
            "specular": layer.glass,
            "translucency": ["enabled": layer.glass, "value": 0.11],
        ]
    }
    return [
        "fill": ["automatic-gradient": p3(fill)],
        "groups": groups,
        "supported-platforms": platforms,
    ]
}

// MARK: - Build

let previewsOnly = CommandLine.arguments.contains("--previews")

// Pictures are rebuilt from scratch each run, so a removed icon loses its
// picture too.
for catalog in [previewRoot, placeholderPreviewRoot] {
    try? fm.removeItem(at: catalog)
    try fm.createDirectory(at: catalog, withIntermediateDirectories: true)
    try #"{"info":{"author":"xcode","version":1}}"#.write(
        to: catalog.appendingPathComponent("Contents.json"), atomically: true, encoding: .utf8
    )
}

func export(_ bundle: URL, as previewName: String) throws {
    let catalog = placeholderNames.contains(previewName) ? placeholderPreviewRoot : previewRoot
    let set = catalog.appendingPathComponent("\(previewName).imageset")
    try fm.createDirectory(at: set, withIntermediateDirectories: true)
    let task = Process()
    task.executableURL = URL(fileURLWithPath: ictool)
    task.arguments = [
        bundle.path, "--export-image", "--output-file", set.appendingPathComponent("preview.png").path,
        "--platform", "iOS", "--rendition", "Default", "--width", "540", "--height", "540", "--scale", "1",
    ]
    task.standardOutput = FileHandle.nullDevice
    try task.run()
    task.waitUntilExit()
    precondition(task.terminationStatus == 0, "ictool failed for \(bundle.lastPathComponent)")
    try #"{"images":[{"filename":"preview.png","idiom":"universal"}],"info":{"author":"xcode","version":1}}"#.write(
        to: set.appendingPathComponent("Contents.json"), atomically: true, encoding: .utf8
    )
}

for icon in previewsOnly ? [] : icons {
    let bundle = outputRoot.appendingPathComponent("\(icon.name).icon")
    try? fm.removeItem(at: bundle)
    let assets = bundle.appendingPathComponent("Assets")
    try fm.createDirectory(at: assets, withIntermediateDirectories: true)

    var layers: [(file: String, glass: Bool)] = []
    switch icon.art {
    case .flat(let colour):
        try flatSVG(colour).write(to: assets.appendingPathComponent("Rings.svg"), atomically: true, encoding: .utf8)
        layers = [("Rings.svg", true)]
    case .grainRings(let stops):
        try renderGrainRings(stops: stops, to: assets.appendingPathComponent("Rings.png"))
        layers = [("Rings.png", false)]
    case .grainBackground(let stops, let colour):
        try renderGrainBackground(stops: stops, to: assets.appendingPathComponent("Glow.png"))
        try flatSVG(colour).write(to: assets.appendingPathComponent("Rings.svg"), atomically: true, encoding: .utf8)
        layers = [("Glow.png", false), ("Rings.svg", true)]
    }

    let json = try JSONSerialization.data(
        withJSONObject: manifest(fill: icon.fill, layers: layers),
        options: [.prettyPrinted, .sortedKeys]
    )
    try json.write(to: bundle.appendingPathComponent("icon.json"))
    print("Built \(icon.name)")
}

for bundle in try fm.contentsOfDirectory(at: outputRoot, includingPropertiesForKeys: nil)
    where bundle.pathExtension == "icon" {
    let name = bundle.deletingPathExtension().lastPathComponent
    try export(bundle, as: name)
    print("Picture for \(name)")
}
try export(root.appendingPathComponent("AppIcon.icon"), as: "AppIconDefault")
print("Picture for AppIconDefault")
