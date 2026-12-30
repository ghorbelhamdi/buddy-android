package com.omniroute.android.agent

import com.omniroute.android.loop.Json
import com.omniroute.android.loop.JsonValue
import com.omniroute.android.loop.ToolOutcome
import com.omniroute.android.loop.get
import com.omniroute.android.loop.str
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the model is told it may call, and what happens when it calls it. */
class ToolCatalogTest {

    private fun spec(name: String = "read_file") = ToolSpec(
        name = name,
        description = "Reads a file from the device",
        parametersJson = """{"type":"object","properties":{"path":{"type":"string"}},"required":["path"]}"""
    )

    private fun handler(result: ToolOutcome = ToolOutcome(true, "contents")) = object : ToolHandler {
        var received: JsonValue.Obj? = null
        override suspend fun call(arguments: JsonValue.Obj): ToolOutcome {
            received = arguments
            return result
        }
    }

    private fun call(name: String = "read_file", arguments: String = """{"path":"a.txt"}""") =
        AccumulatedToolCall(index = 0, id = "c1", name = name, argumentsJson = arguments, argumentsValid = true)

    @Test
    fun theToolsArraySaysWhatEachToolIsAndWhatItTakes() {
        val catalog = ToolCatalog(listOf(ToolCatalog.Entry(spec(), handler())))

        val tools = (Json.parse(catalog.toolsJson()!!) as JsonValue.Arr).items

        val function = tools.single()["function"]
        assertEquals("read_file", function.str("name"))
        assertEquals("Reads a file from the device", function.str("description"))
        assertEquals("object", function["parameters"].str("type"))
    }

    @Test
    fun aTurnWithNoToolsRendersNoToolsField() {
        assertNull(ToolCatalog(emptyList()).toolsJson())
    }

    @Test
    fun theArrayIsSortedByNameSoTwoRequestsLookAlike() {
        val catalog = ToolCatalog(
            listOf(
                ToolCatalog.Entry(spec("zeta"), handler()),
                ToolCatalog.Entry(spec("alpha"), handler())
            )
        )

        val tools = (Json.parse(catalog.toolsJson()!!) as JsonValue.Arr).items

        assertEquals(listOf("alpha", "zeta"), tools.map { it["function"].str("name") })
    }

    @Test
    fun aCallIsDispatchedToItsToolWithItsArguments() = runBlocking {
        val tool = handler(ToolOutcome(true, "contents"))
        val catalog = ToolCatalog(listOf(ToolCatalog.Entry(spec(), tool)))

        val outcome = catalog.run(call())

        assertEquals("contents", outcome.text)
        assertEquals("a.txt", tool.received!!.str("path"))
    }

    @Test
    fun aCallToAToolThatIsNotThereFailsWithASentenceRatherThanThrowing() = runBlocking {
        val catalog = ToolCatalog(listOf(ToolCatalog.Entry(spec(), handler())))

        val outcome = catalog.run(call(name = "delete_everything"))

        assertFalse(outcome.ok)
        assertTrue(outcome.text.contains("no tool called delete_everything"))
    }

    @Test
    fun argumentsThatAreNotAnObjectFailWithASentence() = runBlocking {
        val catalog = ToolCatalog(listOf(ToolCatalog.Entry(spec(), handler())))

        val outcome = catalog.run(call(arguments = "not json at all"))

        assertFalse(outcome.ok)
        assertTrue(outcome.text.contains("not an object"))
    }

    @Test
    fun aToolThatThrowsFailsTheToolAndNotTheTurn() = runBlocking {
        val exploding = object : ToolHandler {
            override suspend fun call(arguments: JsonValue.Obj): ToolOutcome = throw IllegalStateException("disk full")
        }
        val catalog = ToolCatalog(listOf(ToolCatalog.Entry(spec(), exploding)))

        val outcome = catalog.run(call())

        assertFalse(outcome.ok)
        assertEquals("read_file failed: disk full", outcome.text)
    }

    @Test(expected = IllegalArgumentException::class)
    fun twoToolsWithOneNameAreRefused() {
        ToolCatalog(
            listOf(
                ToolCatalog.Entry(spec("read_file"), handler()),
                ToolCatalog.Entry(spec("read_file"), handler())
            )
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun aToolWithBrokenParametersIsRefusedWhenTheArrayIsRendered() {
        ToolCatalog(
            listOf(ToolCatalog.Entry(spec().copy(parametersJson = "[not json"), handler()))
        ).toolsJson()
    }

    @Test
    fun theNamesAreListedForTheScreenThatShowsWhatTheModelCanDo() {
        val catalog = ToolCatalog(
            listOf(
                ToolCatalog.Entry(spec("write_file"), handler()),
                ToolCatalog.Entry(spec("read_file"), handler())
            )
        )

        assertEquals(listOf("read_file", "write_file"), catalog.names)
    }
}
