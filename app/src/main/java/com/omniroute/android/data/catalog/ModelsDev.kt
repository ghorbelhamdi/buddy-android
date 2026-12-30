package com.omniroute.android.data.catalog

import com.omniroute.android.loop.Json
import com.omniroute.android.loop.JsonCanonical
import com.omniroute.android.loop.JsonValue
import com.omniroute.android.loop.bool
import com.omniroute.android.loop.double
import com.omniroute.android.loop.get
import com.omniroute.android.loop.int
import com.omniroute.android.loop.str

/**
 * One model as the catalog knows it: what it costs, how much it holds, and what it can do.
 *
 * Three facts, and each replaces a guess the app used to make: a **price** so a budget is money rather than a token
 * count, a **context window** so the meter shows the real size rather than an estimate, and **whether it can call
 * tools** so an agent turn does not offer a model that cannot finish one.
 *
 * Everything but the identity is nullable or false-by-default: a catalog that does not say is not the same as a
 * catalog that says no, and a screen that shows "unknown" is honest where one that shows "$0.00" is not.
 */
data class CatalogModel(
    val provider: String,
    val providerName: String,
    val id: String,
    val name: String,
    val contextWindow: Int? = null,
    val outputLimit: Int? = null,
    val inputPricePerMillion: Double? = null,
    val outputPricePerMillion: Double? = null,
    val cacheReadPricePerMillion: Double? = null,
    val toolCall: Boolean = false,
    val reasoning: Boolean = false,
    val attachment: Boolean = false
)

/**
 * models.dev, read into the facts the app shows.
 *
 * The source is one JSON document keyed by provider, each holding a map of models; its shape is read here and nowhere
 * else, so a change upstream is one file to fix rather than a search through the app. The reader is the app's own
 * ([Json]) because the serializer this project refuses to grow would have been the alternative.
 *
 * **The document is big and the cache is not.** [parse] reads what it needs and drops the rest; [compact] writes back
 * only the facts above, which is what a cached copy should hold - descriptions, docs links and release notes are the
 * provider's words and change without telling us anything a picker shows.
 *
 * A document that is not the shape we know gives an empty list rather than an exception: a catalog is a convenience, and
 * an app that cannot read one should still start.
 */
object ModelsDev {

    fun parse(apiJson: String): List<CatalogModel> {
        val root = Json.parse(apiJson) as? JsonValue.Obj ?: return emptyList()
        val models = ArrayList<CatalogModel>()
        root.members.forEach { (providerKey, providerValue) ->
            val provider = providerValue as? JsonValue.Obj ?: return@forEach
            val providerId = provider.str("id") ?: providerKey
            val providerName = provider.str("name") ?: providerId
            val entries = provider["models"] as? JsonValue.Obj ?: return@forEach
            entries.members.forEach { (modelKey, modelValue) ->
                val model = modelValue as? JsonValue.Obj ?: return@forEach
                models += CatalogModel(
                    provider = providerId,
                    providerName = providerName,
                    id = model.str("id") ?: modelKey,
                    name = model.str("name") ?: modelKey,
                    contextWindow = model["limit"].int("context"),
                    outputLimit = model["limit"].int("output"),
                    inputPricePerMillion = model["cost"].double("input"),
                    outputPricePerMillion = model["cost"].double("output"),
                    cacheReadPricePerMillion = model["cost"].double("cache_read"),
                    toolCall = model.bool("tool_call") ?: false,
                    reasoning = model.bool("reasoning") ?: false,
                    attachment = model.bool("attachment") ?: false
                )
            }
        }
        return models
    }

    /** The cached form: the same facts, without the provider's prose. */
    fun compact(models: List<CatalogModel>): String {
        val rows = models.map { model ->
            val members = LinkedHashMap<String, JsonValue>()
            members["provider"] = JsonValue.Str(model.provider)
            members["providerName"] = JsonValue.Str(model.providerName)
            members["id"] = JsonValue.Str(model.id)
            members["name"] = JsonValue.Str(model.name)
            model.contextWindow?.let { members["context"] = JsonValue.Num(it.toString()) }
            model.outputLimit?.let { members["output"] = JsonValue.Num(it.toString()) }
            model.inputPricePerMillion?.let { members["in"] = JsonValue.Num(it.toString()) }
            model.outputPricePerMillion?.let { members["out"] = JsonValue.Num(it.toString()) }
            model.cacheReadPricePerMillion?.let { members["cache"] = JsonValue.Num(it.toString()) }
            if (model.toolCall) members["tools"] = JsonValue.Bool(true)
            if (model.reasoning) members["reasoning"] = JsonValue.Bool(true)
            if (model.attachment) members["attachment"] = JsonValue.Bool(true)
            JsonValue.Obj(members)
        }
        return JsonCanonical.write(JsonValue.Arr(rows))
    }

    /** The cache, read back. Same facts, no second format to keep in step with [parse]. */
    fun fromCompact(compactJson: String): List<CatalogModel> {
        val rows = Json.parse(compactJson) as? JsonValue.Arr ?: return emptyList()
        return rows.items.mapNotNull { row ->
            val obj = row as? JsonValue.Obj ?: return@mapNotNull null
            val provider = obj.str("provider") ?: return@mapNotNull null
            val id = obj.str("id") ?: return@mapNotNull null
            CatalogModel(
                provider = provider,
                providerName = obj.str("providerName") ?: provider,
                id = id,
                name = obj.str("name") ?: id,
                contextWindow = obj.int("context"),
                outputLimit = obj.int("output"),
                inputPricePerMillion = obj.double("in"),
                outputPricePerMillion = obj.double("out"),
                cacheReadPricePerMillion = obj.double("cache"),
                toolCall = obj.bool("tools") ?: false,
                reasoning = obj.bool("reasoning") ?: false,
                attachment = obj.bool("attachment") ?: false
            )
        }
    }
}
