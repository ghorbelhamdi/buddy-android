package com.omniroute.android.usage.storage

/**
 * A provider that is not in the catalog: a name, an address, and the two paths that make it work.
 *
 * These are the rows a person adds themselves - a local model server, a company gateway, a proxy in front of
 * something else. [modelsJson] and [customHeadersJson] stay JSON text rather than becoming tables: their shape
 * is the provider's, not ours, and a column per header would freeze a format we do not own.
 */
data class ProviderNodeRow(
    val id: String,
    val name: String,
    val type: String = "openai-compatible",
    val format: String = "openai",
    val baseUrl: String,
    val chatPath: String? = null,
    val modelsPath: String? = null,
    val prefix: String? = null,
    val customHeadersJson: String = "{}",
    val modelsJson: String = "[]",
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long
)

/**
 * The custom provider nodes on plain SQLite. Ported from `data/db/dao/Daos.kt` (`CustomProviderNodeDao`).
 *
 * The read the request path cares about is [all]: the catalog merges the built-in providers with these on
 * every lookup, so it is one query for the whole list and it is sorted in SQL rather than in Kotlin. A node
 * name is unique by index, because two nodes with the same name make a model's provider ambiguous and the
 * merge would pick one silently. That index is also why `INSERT OR REPLACE` deletes the row it collides with:
 * a rename that arrives with a fresh id replaces the old row instead of leaving two nodes answering to one
 * name, so the name - not only the id - is a key here.
 */
class ProviderNodeStore(private val db: SqlExecutor) {

    fun upsert(row: ProviderNodeRow) {
        db.exec(INSERT, values(row))
    }

    fun upsertAll(rows: List<ProviderNodeRow>) {
        db.inTransaction { rows.forEach { upsert(it) } }
    }

    fun byId(id: String): ProviderNodeRow? = db.row(SELECT_BY_ID, listOf(id))?.let(::toRow)

    /** Every node, sorted by name: the catalog's half of its provider list, in one query. */
    fun all(): List<ProviderNodeRow> = db.rows(SELECT_ALL).map(::toRow)

    fun delete(id: String) {
        db.update(DELETE_BY_ID, listOf(id))
    }

    fun deleteAll() {
        db.update(DELETE_ALL)
    }

    companion object {
        val COLUMNS = listOf(
            "id", "name", "type", "format", "baseUrl", "chatPath", "modelsPath", "prefix",
            "customHeadersJson", "modelsJson", "createdAtEpochMs", "updatedAtEpochMs"
        )

        private val LIST = COLUMNS.joinToString(", ")
        private val PLACEHOLDERS = COLUMNS.joinToString(", ") { "?" }
        private val SELECT_LIST = "SELECT $LIST FROM custom_provider_nodes"

        val CREATE_TABLE = """
            CREATE TABLE custom_provider_nodes (
                id TEXT NOT NULL PRIMARY KEY,
                name TEXT NOT NULL,
                type TEXT NOT NULL DEFAULT 'openai-compatible',
                format TEXT NOT NULL DEFAULT 'openai',
                baseUrl TEXT NOT NULL,
                chatPath TEXT,
                modelsPath TEXT,
                prefix TEXT,
                customHeadersJson TEXT NOT NULL DEFAULT '{}',
                modelsJson TEXT NOT NULL DEFAULT '[]',
                createdAtEpochMs INTEGER NOT NULL,
                updatedAtEpochMs INTEGER NOT NULL
            )
        """.trimIndent()

        val CREATE_INDICES = listOf(
            "CREATE UNIQUE INDEX idx_custom_provider_nodes_name ON custom_provider_nodes (name)"
        )

        private val INSERT =
            "INSERT OR REPLACE INTO custom_provider_nodes ($LIST) VALUES ($PLACEHOLDERS)"

        private val SELECT_BY_ID = "$SELECT_LIST WHERE id = ? LIMIT 1"

        private val SELECT_ALL = "$SELECT_LIST ORDER BY name ASC"

        private val DELETE_BY_ID = "DELETE FROM custom_provider_nodes WHERE id = ?"

        private val DELETE_ALL = "DELETE FROM custom_provider_nodes"

        private fun values(row: ProviderNodeRow): List<Any?> = listOf(
            row.id, row.name, row.type, row.format, row.baseUrl, row.chatPath, row.modelsPath, row.prefix,
            row.customHeadersJson, row.modelsJson, row.createdAtEpochMs, row.updatedAtEpochMs
        )

        private fun toRow(cells: List<Any?>): ProviderNodeRow = ProviderNodeRow(
            id = cells.text(0),
            name = cells.text(1),
            type = cells.text(2),
            format = cells.text(3),
            baseUrl = cells.text(4),
            chatPath = cells.textOrNull(5),
            modelsPath = cells.textOrNull(6),
            prefix = cells.textOrNull(7),
            customHeadersJson = cells.text(8),
            modelsJson = cells.text(9),
            createdAtEpochMs = cells.long(10),
            updatedAtEpochMs = cells.long(11)
        )
    }
}
