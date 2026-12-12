package com.rdev.rrepodocs.data.repository

import com.rdev.rrepodocs.domain.model.DocumentPath
import com.rdev.rrepodocs.domain.model.RepositoryRef
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class GitHubRepositoryAtomicOperationsTest {
    @Test
    fun usesDeclaredDefaultBranchWithoutFallbackLookup() = runBlocking {
        var lookups = 0
        val resolver = DefaultBranchResolver()
        val repository = repository(id = 1, defaultBranch = "main")

        val branch = resolver.resolve(repository) {
            lookups += 1
            Result.success("fallback")
        }.getOrThrow()

        assertEquals("main", branch)
        assertEquals(0, lookups)
    }

    @Test
    fun resolvesAndCachesFallbackBranchPerRepositoryId() = runBlocking {
        var lookups = 0
        val resolver = DefaultBranchResolver()
        val repository = repository(id = 7, defaultBranch = "HEAD")

        val first = resolver.resolve(repository) {
            lookups += 1
            Result.success("trunk")
        }.getOrThrow()
        val second = resolver.resolve(repository) {
            lookups += 1
            Result.success("other")
        }.getOrThrow()

        assertEquals("trunk", first)
        assertEquals("trunk", second)
        assertEquals(1, lookups)
    }

    @Test
    fun blankDefaultBranchAlsoUsesCachedFallback() = runBlocking {
        var lookups = 0
        val resolver = DefaultBranchResolver()

        val branch = resolver.resolve(repository(id = 9, defaultBranch = "  ")) {
            lookups += 1
            Result.success("main")
        }.getOrThrow()

        assertEquals("main", branch)
        assertEquals(1, lookups)
    }

    @Test
    fun plansMoveByReusingBlobShaAndRemovingSourcePath() {
        val entries = mapOf(
            "docs/old.md" to blob("docs/old.md", "blob-sha"),
            "other.md" to blob("other.md", "other-sha"),
        )

        val plan = planMoveEntries(
            entries = entries,
            moves = listOf(
                DocumentMove(
                    sourcePath = DocumentPath("docs/old.md"),
                    destinationPath = DocumentPath("docs/new.md"),
                )
            ),
        ).getOrThrow()

        assertEquals(listOf("docs/new.md"), plan.additions.map { it.path })
        assertEquals(listOf("blob-sha"), plan.additions.map { it.sha })
        assertEquals(listOf("docs/old.md"), plan.removals)
        assertEquals("blob-sha", plan.movedDocuments.single().blobSha)
    }

    @Test
    fun rejectsMoveWhenDestinationAlreadyExists() {
        val entries = mapOf(
            "old.md" to blob("old.md", "old-sha"),
            "new.md" to blob("new.md", "new-sha"),
        )

        val result = planMoveEntries(
            entries = entries,
            moves = listOf(
                DocumentMove(
                    sourcePath = DocumentPath("old.md"),
                    destinationPath = DocumentPath("new.md"),
                )
            ),
        )

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("already exists"))
    }

    @Test
    fun rejectsMoveWhenSourceIsMissingAndNoFallbackShaExists() {
        val result = planMoveEntries(
            entries = emptyMap(),
            moves = listOf(
                DocumentMove(
                    sourcePath = DocumentPath("missing.md"),
                    destinationPath = DocumentPath("new.md"),
                )
            ),
        )

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("Could not find"))
    }

    @Test
    fun usesSourceDocumentShaWhenTreeLookupIsMissing() {
        val plan = planMoveEntries(
            entries = emptyMap(),
            moves = listOf(
                DocumentMove(
                    sourcePath = DocumentPath("active.md"),
                    destinationPath = DocumentPath("moved.md"),
                )
            ),
            fallbackBlobShas = mapOf("active.md" to "document-sha"),
        ).getOrThrow()

        assertEquals("document-sha", plan.additions.single().sha)
        assertEquals("document-sha", plan.movedDocuments.single().blobSha)
    }

    @Test
    fun buildsSingleTreePayloadForAtomicMove() {
        val payload = buildAtomicTreePayload(
            baseTreeSha = "base-tree",
            additions = listOf(
                GitTreeEntry(
                    path = "docs/new.md",
                    mode = "100644",
                    type = "blob",
                    sha = "blob-sha",
                )
            ),
            removals = listOf("docs/old.md"),
        )

        val json = Json.parseToJsonElement(payload).jsonObject
        val tree = json["tree"]!!.jsonArray

        assertEquals("base-tree", json["base_tree"]!!.jsonPrimitive.content)
        assertEquals(2, tree.size)

        val addition = tree[0].jsonObject
        assertEquals("docs/new.md", addition["path"]!!.jsonPrimitive.content)
        assertEquals("blob-sha", addition["sha"]!!.jsonPrimitive.content)
        assertEquals("blob", addition["type"]!!.jsonPrimitive.content)

        val removal = tree[1].jsonObject
        assertEquals("docs/old.md", removal["path"]!!.jsonPrimitive.content)
        assertEquals(JsonNull, removal["sha"])
    }

    @Test
    fun buildsSingleTreePayloadForBatchDeleteWithoutAdditions() {
        val payload = buildAtomicTreePayload(
            baseTreeSha = "base-tree",
            additions = emptyList(),
            removals = listOf("a.md", "b.md", "a.md"),
        )

        val tree = Json.parseToJsonElement(payload).jsonObject["tree"]!!.jsonArray

        assertEquals(2, tree.size)
        assertTrue(tree.all { entry -> entry.jsonObject["sha"] == JsonNull })
    }

    @Test
    fun rejectsMovingTheSameSourceTwice() {
        val entries = mapOf("a.md" to blob("a.md", "a-sha"))

        val result = planMoveEntries(
            entries = entries,
            moves = listOf(
                DocumentMove(DocumentPath("a.md"), DocumentPath("b.md")),
                DocumentMove(DocumentPath("a.md"), DocumentPath("c.md")),
            ),
        )

        assertTrue(result.isFailure)
        assertFalse(result.isSuccess)
    }

    private fun repository(id: Long, defaultBranch: String): RepositoryRef {
        return RepositoryRef(
            id = id,
            name = "repo-$id",
            fullName = "owner/repo-$id",
            ownerLogin = "owner",
            ownerAvatarUrl = null,
            isPrivate = false,
            defaultBranch = defaultBranch,
        )
    }

    private fun blob(path: String, sha: String): GitTreeEntry {
        return GitTreeEntry(
            path = path,
            mode = "100644",
            type = "blob",
            sha = sha,
        )
    }
}
