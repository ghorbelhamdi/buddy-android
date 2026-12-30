package com.omniroute.android.data.catalog

/**
 * Finding the catalog's entry for a model a provider names, without guessing.
 *
 * A provider and models.dev write the same model differently: ours may say `claude-sonnet-4` where the catalog says
 * `claude-sonnet-4-20250514`, or `anthropic/claude-sonnet-4` where the provider is already `anthropic`. The rule here is
 * the shortest list that covers those without inventing matches:
 *
 * 1. the same provider and the same id;
 * 2. the same provider, and the catalog's id ending in `/` + ours (a catalog that qualifies the id with the provider);
 * 3. no provider given: any provider whose id is exactly ours, and only when exactly one provider says it.
 *
 * Anything else is **not found**. A near-miss that shows the wrong window is worse than a blank: the meter's job is to
 * tell the user how much room is left, and a wrong number is a wrong answer about their own conversation. So there is no
 * fuzzy matching, no prefix matching, and no "the only model with a similar name".
 */
object CatalogFacts {

    /**
     * The catalog's entry for [model] at [provider], or null.
     *
     * [provider] may be empty, which is a chat that has not picked a service: then only an unambiguous id counts.
     */
    fun find(models: List<CatalogModel>, provider: String, model: String): CatalogModel? {
        val id = model.trim()
        if (id.isEmpty()) return null
        val p = provider.trim().lowercase()
        if (p.isEmpty()) {
            // a chat that has not picked a service: an id only when exactly one provider says it
            val anywhere = models.filter { it.id.equals(id, ignoreCase = true) }
            return if (anywhere.size == 1) anywhere[0] else null
        }
        val same = models.filter { it.provider.lowercase() == p }
        same.firstOrNull { it.id.equals(id, ignoreCase = true) }?.let { return it }
        val suffix = "/" + id.lowercase()
        val qualified = same.filter { it.id.lowercase().endsWith(suffix) }
        if (qualified.size == 1) return qualified[0]
        if (qualified.size > 1) return null // (two entries qualify it: not our call to pick)
        val named = same.filter { it.name.equals(id, ignoreCase = true) }
        return if (named.size == 1) named[0] else null
    }

    /** The model's window in tokens, or null when the catalog does not say. */
    fun window(models: List<CatalogModel>, provider: String, model: String): Int? =
        find(models, provider, model)?.contextWindow?.takeIf { it > 0 }

    /**
     * The price of a million input tokens, or null when the catalog does not say.
     *
     * A model that is free says 0.0, which is a price and not a missing one: the two are different sentences on a screen.
     */
    fun inputPrice(models: List<CatalogModel>, provider: String, model: String): Double? =
        find(models, provider, model)?.inputPricePerMillion
}
