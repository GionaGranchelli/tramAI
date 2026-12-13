package dev.tramai.build

import java.io.File

/** Locates the checkout root from build-logic tests in normal and linked worktrees. */
internal object TestRepositoryRoot {
    fun findFrom(start: File): File {
        var dir = start.absoluteFile
        while (!File(dir, ".git").exists()) {
            dir = dir.parentFile ?: error("repo root not found from $start")
        }
        return dir
    }
}
