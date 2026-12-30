package com.omniroute.android.usage.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The custom provider nodes, on a fake that applies the table's own rules.
 *
 * The interesting one is [aRenameWithAFreshIdReplacesTheOldRow]: the name has a unique index, so SQLite's
 * `INSERT OR REPLACE` deletes the row that collides on it. That is the behaviour we want - two nodes with one
 * name would make a model's provider ambiguous - but it means the id is not the only key, and a store that
 * assumed it was would leave two nodes answering to the same name.
 */
class ProviderNodeStoreTest {

    private class FakeNodes : SqlExecutor {
        val table = LinkedHashMap<String, MutableList<Any?>>()
        var statements = 0

        override fun exec(sql: String, args: List<Any?>) {
            statements++
            if (sql.contains("INSERT OR REPLACE INTO custom_provider_nodes")) {
                val name = args[1] as String
                table.entries.removeIf { it.value[1] == name && it.key != args[0] }
                table[args[0] as String] = args.toMutableList()
            }
        }

        override fun update(sql: String, args: List<Any?>): Int = when {
            sql.contains("WHERE id = ?") -> if (table.remove(args[0] as String) != null) 1 else 0
            else -> { val n = table.size; table.clear(); n }
        }

        override fun row(sql: String, args: List<Any?>): List<Any?>? = rows(sql, args).firstOrNull()

        override fun rows(sql: String, args: List<Any?>): List<List<Any?>> {
            statements++
            if (sql.contains("WHERE id = ?")) return listOfNotNull(table[args[0] as String]?.toList())
            return table.values.sortedBy { it[1] as String }.map { it.toList() }
        }

        override fun <T> inTransaction(block: () -> T): T = block()
    }

    private fun node(
        id: String = "node-1",
        name: String = "Local llama",
        baseUrl: String = "http://192.168.1.9:8080",
        chatPath: String? = "/v1/chat/completions",
        modelsPath: String? = "/v1/models",
        prefix: String? = null,
        created: Long = 1_000L
    ) = ProviderNodeRow(
        id = id,
        name = name,
        baseUrl = baseUrl,
        chatPath = chatPath,
        modelsPath = modelsPath,
        prefix = prefix,
        customHeadersJson = "{\"X-Team\":\"infra\"}",
        modelsJson = "[\"qwen2.5-7b\"]",
        createdAtEpochMs = created,
        updatedAtEpochMs = created
    )

    @Test
    fun everyColumnSurvivesARoundTrip() {
        val store = ProviderNodeStore(FakeNodes())
        val full = node(id = "node-1", prefix = "local/")
        store.upsert(full)

        assertEquals(full, store.byId("node-1"))
    }

    @Test
    fun theCatalogReadsEveryNodeInOneQuerySortedByName() {
        val fake = FakeNodes()
        val store = ProviderNodeStore(fake)
        listOf("zeta", "alpha", "middle").forEach { name ->
            store.upsert(node(id = "node-$name", name = name))
        }

        fake.statements = 0
        val all = store.all()

        assertEquals(listOf("alpha", "middle", "zeta"), all.map { it.name })
        assertEquals(1, fake.statements)
    }

    @Test
    fun aRenameWithAFreshIdReplacesTheOldRow() {
        val store = ProviderNodeStore(FakeNodes())
        store.upsert(node(id = "node-1", name = "Work gateway"))
        store.upsert(node(id = "node-2", name = "Work gateway", baseUrl = "https://gw.example.com"))

        assertEquals(1, store.all().size)
        assertEquals("https://gw.example.com", store.byId("node-2")!!.baseUrl)
        assertNull(store.byId("node-1"))
    }
}
