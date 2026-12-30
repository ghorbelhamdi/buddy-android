package com.omniroute.android.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The five file tools, on a real directory.
 *
 * Every refusal has a case, because the refusals are the feature: a tool that can replace a file the person did not name,
 * or follow a path out of the workspace, is a tool that loses work quietly. The rest is what a model needs to act - line
 * numbers, a bounded search, a directory listing it can reason about.
 */
class WorkspaceFilesTest {

    @get:Rule
    val folder = TemporaryFolder()

    /** What the user would have answered to a confirm: a test flips this to refuse a replace or an edit. */
    private var allow = true

    private fun workspace(): WorkspaceFiles = WorkspaceFiles(folder.root) { _, _ -> allow }

    private fun file(path: String, text: String): File =
        File(folder.root, path).apply { parentFile?.mkdirs(); writeText(text) }

    @Test
    fun aReadIsNumberedAndSaysHowMuchIsLeft() {
        file("notes.txt", "one\ntwo\nthree\nfour")

        val outcome = workspace().read("notes.txt", fromLine = 2, maxLines = 2)

        assertTrue(outcome.ok)
        assertEquals("2\ttwo\n3\tthree\n[1 more lines; ask from line 4]", outcome.text)
    }

    @Test
    fun aReadOfSomethingThatIsNotThereSaysSo() {
        val outcome = workspace().read("missing.txt")

        assertFalse(outcome.ok)
        assertTrue(outcome.text.contains("no file"))
    }

    @Test
    fun aReadOfADirectoryPointsAtList() {
        folder.newFolder("sub")

        val outcome = workspace().read("sub")

        assertFalse(outcome.ok)
        assertTrue(outcome.text.contains("use list"))
    }

    @Test
    fun aWriteCreatesTheFileAndItsFolders() {
        val outcome = workspace().write("a/b/c.txt", "hello")

        assertTrue(outcome.ok)
        assertEquals("hello", File(folder.root, "a/b/c.txt").readText())
    }

    @Test
    fun replacingAFileNeedsTheUsersAgreement() {
        file("keep.txt", "original")

        allow = false
        val refused = workspace().write("keep.txt", "replaced")
        assertFalse(refused.ok)
        assertTrue(refused.text.contains("needs the user's agreement"))
        assertEquals("original", File(folder.root, "keep.txt").readText())

        allow = true
        val allowed = workspace().write("keep.txt", "replaced")
        assertTrue(allowed.ok)
        assertEquals("replaced", File(folder.root, "keep.txt").readText())
    }

    @Test
    fun anEditReplacesTheOnePlaceTheTextAppears() {
        file("code.kt", "val a = 1\nval b = 2\n")

        val outcome = workspace().edit("code.kt", "val b = 2", "val b = 3")

        assertTrue(outcome.ok)
        assertEquals("val a = 1\nval b = 3\n", File(folder.root, "code.kt").readText())
    }

    @Test
    fun anEditThatIsAmbiguousIsRefusedRatherThanGuessed() {
        file("dup.txt", "x = 1\nx = 1\n")

        val outcome = workspace().edit("dup.txt", "x = 1", "x = 2")

        assertFalse(outcome.ok)
        assertTrue(outcome.text.contains("more than once"))
        assertEquals("x = 1\nx = 1\n", File(folder.root, "dup.txt").readText())
    }

    @Test
    fun anEditOfTextThatIsNotThereChangesNothing() {
        file("code.kt", "val a = 1\n")

        val outcome = workspace().edit("code.kt", "val z = 9", "val z = 0")

        assertFalse(outcome.ok)
        assertEquals("val a = 1\n", File(folder.root, "code.kt").readText())
    }

    @Test
    fun anEmptyFindIsRefused() {
        file("code.kt", "val a = 1\n")

        val outcome = workspace().edit("code.kt", "", "x")

        assertFalse(outcome.ok)
        assertTrue(outcome.text.contains("empty"))
    }

    @Test
    fun aBinaryFileIsNotReadAsText() {
        java.io.File(folder.root, "blob.bin").writeBytes(byteArrayOf(0x50, 0x4b, 0x00, 0x07, 0x41))
        val outcome = workspace().read("blob.bin")
        assertFalse(outcome.ok)
        assertTrue(outcome.text.contains("not a text file"))
    }

    @Test
    fun aListingPutsDirectoriesFirstAndGivesSizes() {
        folder.newFolder("docs")
        file("b.txt", "12345")
        file("a.txt", "1")

        val outcome = workspace().list()

        assertTrue(outcome.ok)
        assertEquals(listOf("docs/", "a.txt (1 bytes)", "b.txt (5 bytes)"), outcome.text.split("\n"))
    }

    @Test
    fun aSearchNamesTheFileAndTheLine() {
        file("src/one.kt", "fun alpha() = 1\n")
        file("src/two.kt", "fun beta() = 2\n")

        val outcome = workspace().search("alpha")

        assertTrue(outcome.ok)
        assertTrue(outcome.text.contains("src/one.kt:1:"))
        assertFalse(outcome.text.contains("two.kt"))
    }

    @Test
    fun aSearchThatFindsNothingSaysSoRatherThanReturningAnEmptyString() {
        file("one.txt", "nothing here")

        val outcome = workspace().search("absent")

        assertTrue(outcome.ok)
        assertTrue(outcome.text.contains("no file contains"))
    }

    @Test
    fun everyToolRefusesAPathOutsideTheWorkspace() {
        val workspace = workspace()
        val outside = folder.root.parentFile!!.absolutePath

        listOf(
            workspace.read("../escape.txt"),
            workspace.write("../escape.txt", "x"),
            workspace.edit("../escape.txt", "a", "b"),
            workspace.list(".."),
            workspace.search("x", ".."),
            workspace.read(File(outside, "anything").absolutePath)
        ).forEach { outcome ->
            assertFalse("expected a refusal: ${outcome.text}", outcome.ok)
            assertTrue(outcome.text.contains("outside this chat's workspace"))
        }
        assertFalse(File(folder.root.parentFile, "escape.txt").exists())
    }

    @Test
    fun aPathThatClimbsOutAndBackInIsStillInside() {
        file("sub/keep.txt", "fine")

        val outcome = workspace().read("sub/../sub/keep.txt")

        assertTrue(outcome.ok)
    }
}
