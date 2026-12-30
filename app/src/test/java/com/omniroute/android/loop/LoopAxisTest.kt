package com.omniroute.android.loop

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The loop must not know how a turn is connected.
 *
 * Judged against Cline, open-webui, LibreChat, Cherry and Lobe, the thing that separates a loop that survives a second
 * transport from one that does not is whether the loop ever asks. A branch on connection kind inside a round is the first
 * place a hosted provider and a relayed CLI start behaving differently, and every later change has to be made twice.
 *
 * **The classes are discovered, not listed.** An explicit list has to be edited by every cut that adds a loop class, and
 * a test that is edited in every patch is a test that conflicts in every patch - and, worse, one that quietly stops
 * covering a class somebody forgot to add. So this reads the compiled package directory and reflects over what is there.
 * A new loop class is covered the moment it compiles.
 *
 * [TurnPort] is excluded on purpose: it is the seam a transport implements, its one method is called `stream` because
 * that is what a source does, and the rule is about the classes that decide rather than the one that gets implemented.
 */
class LoopAxisTest {

    private val transportWords = listOf("stream", "provider", "transport", "socket", "http", "connection", "sse")

    private val excluded = setOf(TurnPort::class.java)

    @Test
    fun noLoopClassNamesATransportInItsApi() {
        val offenders = loopClasses().filterNot { it in excluded }.flatMap { type ->
            type.declaredMethods
                .map { type.simpleName + "." + it.name }
                .filter { name -> transportWords.any { name.contains(it, ignoreCase = true) } }
        }

        assertTrue("the loop grew a transport branch: $offenders", offenders.isEmpty())
    }

    @Test
    fun theDiscoveryFoundThePackage() {
        // A scan that silently found nothing would pass the rule above by covering nothing at all.
        val found = loopClasses().map { it.simpleName }

        // Only classes that exist in every version of the package are named, so this cut can land on its own: a class
        // added later is covered by the scan without this test having to be edited for it.
        assertTrue("the loop package was not found: $found", found.size >= 6)
        assertTrue(found.contains("TurnBudget"))
        assertTrue(found.contains("ToolRepeatGuard"))
        assertTrue(found.contains("Json"))
    }

    private fun loopClasses(): List<Class<*>> {
        val loader = LoopAxisTest::class.java.classLoader ?: return emptyList()
        val folder = loader.getResource(PACKAGE) ?: return emptyList()
        if (folder.protocol != "file") return emptyList()
        val directory = runCatching { File(folder.toURI()) }.getOrNull() ?: return emptyList()
        return directory.listFiles()
            .orEmpty()
            .filter { it.name.endsWith(".class") && !it.name.contains('$') }
            .mapNotNull { file ->
                runCatching {
                    Class.forName("com.omniroute.android.loop." + file.name.removeSuffix(".class"))
                }.getOrNull()
            }
            .sortedBy { it.simpleName }
    }

    private companion object {
        const val PACKAGE = "com/omniroute/android/loop"
    }
}
