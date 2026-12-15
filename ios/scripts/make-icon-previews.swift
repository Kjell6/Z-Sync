#!/usr/bin/env swift
// Exports the carousel picture of every supporter icon in ios/AppIcons and of
// the primary icon into ZenCompanion/Supporter/IconPreviews.xcassets.
//
//   cd ios && swift scripts/make-icon-previews.swift
//
// Run it after adding, changing or removing an icon. Full steps:
// docs/app-icons.md.

import Foundation

let root = URL(fileURLWithPath: FileManager.default.currentDirectoryPath)
let iconRoot = root.appendingPathComponent("AppIcons")
let previewRoot = root.appendingPathComponent("ZenCompanion/Supporter/IconPreviews.xcassets")
let ictool = "/Applications/Xcode.app/Contents/Applications/Icon Composer.app/Contents/Executables/ictool"
let fm = FileManager.default

// Rebuilt from scratch, so a removed icon loses its picture too. Built aside
// first: if an export fails, the current pictures stay as they are.
let buildRoot = fm.temporaryDirectory.appendingPathComponent("IconPreviews-\(UUID().uuidString).xcassets")
try fm.createDirectory(at: buildRoot, withIntermediateDirectories: true)
try #"{"info":{"author":"xcode","version":1}}"#.write(
    to: buildRoot.appendingPathComponent("Contents.json"), atomically: true, encoding: .utf8
)

func export(_ bundle: URL, as previewName: String) throws {
    let set = buildRoot.appendingPathComponent("\(previewName).imageset")
    try fm.createDirectory(at: set, withIntermediateDirectories: true)
    // The light and the dark look, so the carousel shows what the Home
    // Screen will show in the current appearance.
    for (rendition, file) in [("Default", "preview.png"), ("Dark", "preview-dark.png")] {
        let task = Process()
        task.executableURL = URL(fileURLWithPath: ictool)
        task.arguments = [
            bundle.path, "--export-image", "--output-file", set.appendingPathComponent(file).path,
            "--platform", "iOS", "--rendition", rendition, "--width", "540", "--height", "540", "--scale", "1",
        ]
        task.standardOutput = FileHandle.nullDevice
        try task.run()
        task.waitUntilExit()
        precondition(task.terminationStatus == 0, "ictool failed for \(bundle.lastPathComponent)")
    }
    try #"{"images":[{"filename":"preview.png","idiom":"universal"},{"appearances":[{"appearance":"luminosity","value":"dark"}],"filename":"preview-dark.png","idiom":"universal"}],"info":{"author":"xcode","version":1}}"#.write(
        to: set.appendingPathComponent("Contents.json"), atomically: true, encoding: .utf8
    )
}

for bundle in try fm.contentsOfDirectory(at: iconRoot, includingPropertiesForKeys: nil)
    where bundle.pathExtension == "icon" {
    let name = bundle.deletingPathExtension().lastPathComponent
    try export(bundle, as: name)
    print("Picture for \(name)")
}
try export(root.appendingPathComponent("AppIcon.icon"), as: "AppIconDefault")
print("Picture for AppIconDefault")

try? fm.removeItem(at: previewRoot)
try fm.moveItem(at: buildRoot, to: previewRoot)
