package com.omniroute.android.data.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * models.dev read into the facts a picker shows.
 *
 * The fixture is a slice of the real document, keys and all, so the test fails when the shape changes upstream rather
 * than when someone's idea of the shape changes.
 */
class ModelsDevTest {

    private val api = """
        {
          "sandbase": {
            "id": "sandbase",
            "name": "SandBase",
            "models": {
              "deepseek/deepseek-v4-pro": {
                "id": "deepseek/deepseek-v4-pro",
                "name": "DeepSeek V4 Pro",
                "tool_call": true,
                "reasoning": true,
                "limit": {"context": 1000000, "output": 384000},
                "cost": {"input": 1.32, "output": 3.96, "cache_read": 0.043956}
              },
              "z-ai/glm-5.3-flash": {
                "id": "z-ai/glm-5.3-flash",
                "name": "GLM-5.3-Flash",
                "tool_call": false,
                "limit": {"context": 200000}
              }
            }
          },
          "bare": {
            "id": "bare",
            "name": "Bare Provider",
            "models": {
              "small": {"id": "small", "name": "Small"}
            }
          }
        }
    """.trimIndent()

    private fun byId(id: String): CatalogModel = ModelsDev.parse(api).first { it.id == id }

    @Test
    fun everyModelInTheDocumentIsRead() {
        assertEquals(3, ModelsDev.parse(api).size)
    }

    @Test
    fun thePriceTheContextAndTheToolsComeThrough() {
        val model = byId("deepseek/deepseek-v4-pro")

        assertEquals("SandBase", model.providerName)
        assertEquals(1_000_000, model.contextWindow)
        assertEquals(384_000, model.outputLimit)
        assertEquals(1.32, model.inputPricePerMillion!!, 0.0001)
        assertEquals(3.96, model.outputPricePerMillion!!, 0.0001)
        assertEquals(0.043956, model.cacheReadPricePerMillion!!, 0.000001)
        assertTrue(model.toolCall)
        assertTrue(model.reasoning)
    }

    @Test
    fun aModelThatSaysNothingAboutCostHasNoPriceRatherThanZero() {
        val model = byId("z-ai/glm-5.3-flash")

        assertNull(model.inputPricePerMillion)
        assertNull(model.outputPricePerMillion)
        assertNull(model.cacheReadPricePerMillion)
        assertEquals(200_000, model.contextWindow)
    }

    @Test
    fun aModelThatDoesNotSayItCanCallToolsIsNotTreatedAsAble() {
        // Unknown is not yes: offering a model that cannot finish an agent turn is worse than offering fewer models.
        assertFalse(byId("small").toolCall)
        assertFalse(byId("z-ai/glm-5.3-flash").toolCall)
    }

    @Test
    fun theCachedFormHoldsTheSameFactsAndNothingElse() {
        val parsed = ModelsDev.parse(api)

        val round = ModelsDev.fromCompact(ModelsDev.compact(parsed))

        assertEquals(parsed, round)
        // The provider's prose is not cached: descriptions and docs links are its words, not facts a picker shows.
        assertFalse(ModelsDev.compact(parsed).contains("description"))
    }

    @Test
    fun aDocumentThatIsNotTheShapeWeKnowGivesNoModelsRatherThanAnException() {
        assertTrue(ModelsDev.parse("").isEmpty())
        assertTrue(ModelsDev.parse("not json").isEmpty())
        assertTrue(ModelsDev.parse("""{"p":{"models":null}}""").isEmpty())
        assertTrue(ModelsDev.fromCompact("[]").isEmpty())
    }
}
