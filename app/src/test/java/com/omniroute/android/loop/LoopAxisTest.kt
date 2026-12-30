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

    /**
     * The loop's own classes, from the directory the compiled classes are in.
     *
     * The anchor is a class from this package rather than a hard-coded build path: whichever directory the build puts
     * the module's classes in, `TurnBudget.class` is beside the rest of them. Test classes are filtered out - the rule is
     * about the loop, and a test that talks about a transport is a test doing its job, not the loop growing a branch.
     */
    private fun loopClasses(): List<Class<*>> {
        val anchor = TurnBudget::class.java.getResource("TurnBudget.class") ?: return emptyList()
        val names = when (anchor.protocol) {
            "file" -> {
                val dir = runCatching { File(anchor.toURI()).parentFile }.getOrNull() ?: return emptyList()
                dir.listFiles().orEmpty().map { it.name }
            }
            // AGP hands the unit tests the app's classes as a jar (bundleGithubDebugClassesToRuntimeJar),
            // so the package is a jar entry prefix, not a directory on disk.
            "jar" -> {
                val conn = anchor.openConnection() as java.net.JarURLConnection
                conn.jarFile.entries().asSequence()
                    .map { it.name }
                    .filter { it.startsWith("com/omniroute/android/loop/") && it.endsWith(".class") }
                    .map { it.substringAfterLast('/') }
                    .toList()
            }
            else -> return emptyList()
        }
        return names
            .filter { !it.contains('$') && !it.endsWith("Test.class") }
            .mapNotNull { file ->
                runCatching { Class.forName("com.omniroute.android.loop." + file.removeSuffix(".class")) }.getOrNull()
            }
            .sortedBy { it.simpleName }
    }

}
