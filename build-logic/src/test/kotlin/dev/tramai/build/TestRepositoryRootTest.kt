package dev.tramai.build

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class TestRepositoryRootTest {
    @TempDir
    lateinit var tempDir: File

    @Test
    fun `finds checkout root when git metadata is a worktree pointer file`() {
        val worktreeRoot = File(tempDir, "worktree").apply { mkdirs() }
        File(worktreeRoot, ".git").writeText("gitdir: ../.git/worktrees/example")
        val buildLogicDirectory = File(worktreeRoot, "build-logic").apply { mkdirs() }

        assertEquals(worktreeRoot.absoluteFile, TestRepositoryRoot.findFrom(buildLogicDirectory))
    }
}
