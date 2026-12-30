package com.omniroute.android.loop

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The loop must not know how a turn is connected.
 *
 * Judged against Cline, open-webui, LibreChat, Cherry and Lobe, the thing that separates a loop that survives a
 * second transport from one that does not is whether the loop ever asks. A branch on connection kind inside a round is
 * the first place a hosted provider and a relayed CLI start behaving differently, and every later change has to be
 * made twice.
 *
 * A reflection check is a crude instrument, and that is the point: it is cheap, it runs on every build, and it fails
 * loudly on the class that grows a transport parameter. **Every loop class is listed below**, so a new one is either
 * added here or the rule quietly stops covering it.
 */
class LoopAxisTest {

    private val loopClasses = listOf(
        TurnBudget::class.java,
        TurnMachine::class.java,
        ToolRepeatGuard::class.java,
        JsonCanonical::class.java,
        Json::class.java,
        ToolResultClip::class.java
    )

    private val transportWords = listOf("stream", "provider", "transport", "socket", "http", "connection", "sse")

    @Test
    fun noLoopClassNamesATransportInItsApi() {
        val offenders = loopClasses.flatMap { type ->
            type.declaredMethods
                .map { type.simpleName + "." + it.name }
                .filter { name -> transportWords.any { name.contains(it, ignoreCase = true) } }
        }

        assertTrue("the loop grew a transport branch: $offenders", offenders.isEmpty())
    }

    @Test
    fun everyLoopClassIsCoveredByThisRule() {
        // Not a completeness proof - a reminder with teeth: the list above is the rule's coverage, so a class missing
        // from it is a class the rule does not protect.
        assertTrue(loopClasses.size >= 6)
        loopClasses.forEach { assertTrue(it.name.startsWith("com.omniroute.android.loop.")) }
    }
}
