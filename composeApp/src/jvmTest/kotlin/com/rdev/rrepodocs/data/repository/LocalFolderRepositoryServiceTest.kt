package com.rdev.rrepodocs.data.repository

import com.rdev.rrepodocs.domain.model.DocumentPath
import com.rdev.rrepodocs.domain.model.RepoTreeNode
import com.rdev.rrepodocs.domain.model.RepositoryRef
import com.rdev.rrepodocs.domain.model.RepositorySource
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class LocalFolderRepositoryServiceTest {
    @Test
    fun `writes and moves files only inside the selected folder`() = runBlocking {
        val root = Files.createTempDirectory("rrepodocs-local-test")
        try {
            val repository = localRepository(root)
            val service = provideLocalFolderRepositoryService()

            val created = service.createDocument(repository, DocumentPath("inbox/idea.md"), "# Idea").getOrThrow()
            assertEquals("# Idea", service.loadDocument(repository, created.path).getOrThrow().content)

            val moved = service.moveDocument(repository, created, DocumentPath("archive/idea.md")).getOrThrow()
            assertTrue(Files.exists(root.resolve("archive/idea.md")))
            assertFalse(Files.exists(root.resolve("inbox/idea.md")))
            assertEquals("archive/idea.md", moved.path.value)

            assertTrue(service.createDocument(repository, DocumentPath("../outside.md"), "no").isFailure)
        } finally {
            deleteRecursively(root)
        }
    }

    @Test
    fun `loadTree skips version control, dependency, and build folders but keeps other hidden folders`() = runBlocking {
        val root = Files.createTempDirectory("rrepodocs-local-tree-test")
        try {
            val skippedDirectories = listOf(
                ".git",
                ".hg",
                ".svn",
                "node_modules",
                "build",
                ".gradle",
                ".idea",
                "target",
                "dist",
                ".next",
            )
            skippedDirectories.forEach { directory ->
                Files.createDirectories(root.resolve("$directory/nested"))
                Files.writeString(root.resolve("$directory/nested/ignored.md"), "# Ignored")
            }
            Files.createDirectories(root.resolve(".git/objects/ab"))
            Files.writeString(root.resolve(".git/objects/ab/cdef0123"), "object")

            Files.createDirectories(root.resolve(".notes"))
            Files.writeString(root.resolve(".notes/idea.md"), "# Note")
            Files.createDirectories(root.resolve("docs/guides"))
            Files.writeString(root.resolve("docs/guides/setup.md"), "# Setup")
            Files.writeString(root.resolve("README.md"), "# Readme")
            Files.writeString(root.resolve("notes.txt"), "plain")

            val tree = provideLocalFolderRepositoryService().loadTree(localRepository(root)).getOrThrow()

            assertEquals(listOf(".notes", "docs", "notes.txt", "README.md"), tree.map(RepoTreeNode::path))
            assertEquals(listOf(".notes/idea.md"), tree[0].children.map(RepoTreeNode::path))
            assertTrue(tree[0].children.single().isMarkdownFile)
            assertEquals(listOf("docs/guides"), tree[1].children.map(RepoTreeNode::path))
            assertEquals(listOf("docs/guides/setup.md"), tree[1].children.single().children.map(RepoTreeNode::path))
            assertTrue(tree.none { it.path in skippedDirectories })
            assertTrue(allPaths(tree).none { path -> skippedDirectories.any { path.startsWith("$it/") } })
        } finally {
            deleteRecursively(root)
        }
    }

    @Test
    fun `loadTree skips unreadable directories instead of failing`() = runBlocking {
        val posixCheck = Files.createTempDirectory("rrepodocs-posix-check")
        val supportsPosix = Files.getFileStore(posixCheck).supportsFileAttributeView("posix")
        deleteRecursively(posixCheck)
        if (!supportsPosix) return@runBlocking
        val root = Files.createTempDirectory("rrepodocs-local-unreadable-test")
        val unreadable = root.resolve("locked")
        try {
            Files.createDirectories(unreadable)
            Files.writeString(unreadable.resolve("secret.md"), "# Secret")
            Files.writeString(root.resolve("visible.md"), "# Visible")

            Files.setPosixFilePermissions(unreadable, PosixFilePermissions.fromString("---------"))
            if (canList(unreadable)) return@runBlocking

            val tree = provideLocalFolderRepositoryService().loadTree(localRepository(root)).getOrThrow()

            assertEquals(listOf("visible.md"), tree.map(RepoTreeNode::path))
            assertTrue(allPaths(tree).none { path -> path == "locked" || path.startsWith("locked/") })
        } finally {
            Files.setPosixFilePermissions(unreadable, PosixFilePermissions.fromString("rwx------"))
            deleteRecursively(root)
        }
    }

    @Test
    fun `loadTree skips symbolic links`() = runBlocking {
        val root = Files.createTempDirectory("rrepodocs-local-symlink-test")
        val outside = Files.createTempDirectory("rrepodocs-local-symlink-target")
        try {
            Files.writeString(root.resolve("inside.md"), "# Inside")
            Files.writeString(outside.resolve("outside.md"), "# Outside")
            try {
                Files.createSymbolicLink(root.resolve("linked"), outside)
                Files.createSymbolicLink(root.resolve("linked.md"), outside.resolve("outside.md"))
            } catch (exception: UnsupportedOperationException) {
                return@runBlocking
            } catch (exception: IOException) {
                return@runBlocking
            }

            val tree = provideLocalFolderRepositoryService().loadTree(localRepository(root)).getOrThrow()

            assertEquals(listOf("inside.md"), tree.map(RepoTreeNode::path))
        } finally {
            deleteRecursively(root)
            deleteRecursively(outside)
        }
    }

    @Test
    fun `scan fails instead of returning an empty tree when the root cannot be read`() {
        val posixCheck = Files.createTempDirectory("rrepodocs-posix-check")
        val supportsPosix = Files.getFileStore(posixCheck).supportsFileAttributeView("posix")
        deleteRecursively(posixCheck)
        if (!supportsPosix) return
        val root = Files.createTempDirectory("rrepodocs-local-unreadable-root-test")
        try {
            Files.writeString(root.resolve("hidden.md"), "# Hidden")
            Files.setPosixFilePermissions(root, PosixFilePermissions.fromString("---------"))
            if (canList(root)) return

            assertFailsWith<IOException> { scanLocalFolderTree(root) }
        } finally {
            Files.setPosixFilePermissions(root, PosixFilePermissions.fromString("rwx------"))
            deleteRecursively(root)
        }
    }

    @Test
    fun `scan fails with a clear message when the entry cap is reached`() {
        val root = Files.createTempDirectory("rrepodocs-local-cap-test")
        try {
            Files.writeString(root.resolve("first.md"), "# First")
            Files.writeString(root.resolve("second.md"), "# Second")
            Files.writeString(root.resolve("third.md"), "# Third")

            val failure = assertFailsWith<IllegalStateException> { scanLocalFolderTree(root, maxEntries = 2) }

            assertTrue(failure.message.orEmpty().contains("2"))
        } finally {
            deleteRecursively(root)
        }
    }

    @Test
    fun `scan stops descending into a skipped folder even when it holds many entries`() {
        val root = Files.createTempDirectory("rrepodocs-local-skip-cap-test")
        try {
            Files.createDirectories(root.resolve("node_modules/package"))
            Files.writeString(root.resolve("node_modules/package/index.js"), "module")
            Files.writeString(root.resolve("guide.md"), "# Guide")

            val tree = scanLocalFolderTree(root, maxEntries = 1)

            assertEquals(listOf("guide.md"), tree.map(RepoTreeNode::path))
        } finally {
            deleteRecursively(root)
        }
    }

    private fun localRepository(root: Path) = RepositoryRef(
        id = -1,
        name = "notes",
        fullName = root.toString(),
        ownerLogin = "Local folder",
        ownerAvatarUrl = null,
        isPrivate = true,
        source = RepositorySource.LocalFolder,
        localRootPath = root.toString(),
    )

    private fun allPaths(nodes: List<RepoTreeNode>): List<String> =
        nodes.flatMap { node -> listOf(node.path) + allPaths(node.children) }

    private fun canList(directory: Path): Boolean = try {
        Files.newDirectoryStream(directory).use { true }
    } catch (exception: IOException) {
        false
    }

    private fun deleteRecursively(root: Path) {
        Files.walk(root).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists) }
    }
}
