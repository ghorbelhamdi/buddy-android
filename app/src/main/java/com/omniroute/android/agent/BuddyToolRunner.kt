package com.omniroute.android.agent

import com.omniroute.android.loop.ToolOutcome
import com.omniroute.android.loop.ToolRunner

/**
 * buddy's own tools, as the loop's [ToolRunner].
 *
 * buddy already has the tool layer: `PhoneTools.list` and `BrowserTools.list` fill a schema array, and
 * `PhoneTools.call(name, JSONObject, ...)` and `BrowserTools.call(name, JSONObject)` dispatch by name. So this is an
 * adapter and not a second tool system - buddy's tools stay where they are, and nothing here knows what a tool does.
 *
 * **Why the two halves are function values.** The Java side supplies the rendered schema array and a function that
 * runs one call; this class supplies the rules. That split is deliberate: everything decided here - which names exist,
 * what happens to an unknown one, what happens when a tool throws, how the answer is read - is testable without a
 * `Context`, a `Service` or a phone, and the part that cannot be tested is left as two lambdas that do nothing but
 * forward.
 *
 * **A refusal is an answer, not a failure.** buddy answers "Not available in a notification rule's run" as text, and
 * the model reads it and says so; reporting that as a failed tool would make the loop treat a policy decision as a
 * broken tool and count a mistake against the budget. Only a throw is a failure here.
 */
class BuddyToolRunner(
    /** buddy's own tools array, exactly as it rendered it. Null when this turn has no tools. */
    private val toolsJson: String?,
    /** The names buddy listed. A call to anything else is refused before it reaches the dispatcher. */
    private val names: Set<String>,
    /** Runs one call and answers with buddy's `{"content":[...]}` text. */
    private val call: (name: String, argumentsJson: String) -> String
) : ToolRunner {

    fun toolsJson(): String? = toolsJson?.takeIf { it.isNotBlank() && it != "[]" }

    override suspend fun run(call: AccumulatedToolCall): ToolOutcome {
        if (call.name !in names) {
            return ToolOutcome(false, "there is no tool called ${call.name}")
        }
        val answer = try {
            this.call(call.name, call.argumentsJson)
        } catch (failure: Throwable) {
            // A tool that throws is a tool that failed, not a turn that failed.
            return ToolOutcome(false, "${call.name} failed: " + (failure.message ?: failure::class.java.simpleName))
        }
        return ToolOutcome(true, ToolResultText.of(answer))
    }
}
