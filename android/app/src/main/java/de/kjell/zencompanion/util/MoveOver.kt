package de.kjell.zencompanion.util

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Moves this file onto [target] in one step, replacing what is there, and
 * reports whether it worked.
 *
 * `File.renameTo` replaces the target on Android and macOS but refuses on
 * Windows once the target exists. Unit tests that run on a Windows machine
 * then lose every write after the first. This behaves the same everywhere.
 */
fun File.moveOver(target: File): Boolean = runCatching {
    Files.move(toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
}.isSuccess
