package com.omniroute.android.data.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CatalogFactsTest {

    private val catalog = ModelsDev.parse(
        """
        {
          "anthropic": {"id": "anthropic", "name": "Anthropic", "models": {
            "claude-sonnet-4-20250514": {"id": "claude-sonnet-4-20250514", "name": "Claude Sonnet 4",
              "limit": {"context": 200000, "output": 64000},
              "cost": {"input": 3.0, "output": 15.0}}
          }},
          "openrouter": {"id": "openrouter", "name": "OpenRouter", "models": {
            "anthropic/claude-sonnet-4": {"id": "anthropic/claude-sonnet-4", "name": "Claude Sonnet 4",
              "limit": {"context": 200000}, "cost": {"input": 3.0}},
            "meta/llama-3-70b": {"id": "meta/llama-3-70b", "name": "Llama 3 70B",
              "limit": {"context": 8192}, "cost": {"input": 0.0}}
          }},
          "ollama": {"id": "ollama", "name": "Ollama", "models": {
            "llama-3-70b": {"id": "llama-3-70b", "name": "Llama 3 70B", "limit": {"context": 8192}}
          }}
        }
        """.trimIndent()
    )

    @Test
    fun theSameProviderAndIdIsFound() {
        val model = CatalogFacts.find(catalog, "anthropic", "claude-sonnet-4-20250514")
        assertEquals("Claude Sonnet 4", model?.name)
        assertEquals(200000, CatalogFacts.window(catalog, "anthropic", "claude-sonnet-4-20250514"))
        assertEquals(3.0, CatalogFacts.inputPrice(catalog, "anthropic", "claude-sonnet-4-20250514")!!, 0.0001)
    }

    @Test
    fun anIdTheCatalogQualifiesWithItsProviderIsFound() {
        // (OpenRouter writes "anthropic/claude-sonnet-4"; a chat may have picked it as the bare id)
        assertEquals(200000, CatalogFacts.window(catalog, "openrouter", "claude-sonnet-4"))
    }

    @Test
    fun aModelTheCatalogDoesNotHaveIsNotFoundRatherThanGuessed() {
        assertNull(CatalogFacts.find(catalog, "anthropic", "claude-sonnet-4"))
        assertNull(CatalogFacts.window(catalog, "anthropic", "gpt-5"))
        assertNull(CatalogFacts.inputPrice(catalog, "openrouter", "claude-opus-4"))
    }

    @Test
    fun aProviderThatIsNotInTheCatalogFindsNothing() {
        assertNull(CatalogFacts.find(catalog, "a-provider-nobody-lists", "llama-3-70b"))
    }

    @Test
    fun anEmptyProviderTakesAnIdOnlyWhenExactlyOneProviderHasIt() {
        assertEquals("Llama 3 70B", CatalogFacts.find(catalog, "", "meta/llama-3-70b")?.name)
        // "llama-3-70b" is Ollama's, and OpenRouter's is qualified, so the bare id is unique
        assertEquals(8192, CatalogFacts.window(catalog, "", "llama-3-70b"))
    }

    @Test
    fun aFreeModelSaysZeroRatherThanNothing() {
        assertEquals(0.0, CatalogFacts.inputPrice(catalog, "openrouter", "meta/llama-3-70b")!!, 0.0001)
        assertNull(CatalogFacts.inputPrice(catalog, "ollama", "llama-3-70b"))
    }

    @Test
    fun aCatalogThatNamesTheModelDifferentlyIsFoundByName() {
        // (the id differs, the name is the one the provider shows: the last step, and only when it is unique)
        val byName = ModelsDev.parse(
            """
            {"somewhere": {"id": "somewhere", "name": "Somewhere", "models": {
              "2025-06-01-sonnet": {"id": "2025-06-01-sonnet", "name": "sonnet", "limit": {"context": 100000}}
            }}}
            """.trimIndent()
        )
        assertEquals(100000, CatalogFacts.window(byName, "somewhere", "sonnet"))
        assertNull(CatalogFacts.window(byName, "somewhere", "sonnett"))
    }

    @Test
    fun anEmptyModelFindsNothing() {
        assertNull(CatalogFacts.find(catalog, "anthropic", "  "))
    }
}
