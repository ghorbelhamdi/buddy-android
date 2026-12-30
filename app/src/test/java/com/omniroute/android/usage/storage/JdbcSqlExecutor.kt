package com.omniroute.android.usage.storage

import java.sql.Connection
import java.sql.PreparedStatement

/**
 * [SqlExecutor] over JDBC, for tests only: it runs the stores against a real SQLite engine on the JVM.
 *
 * This exists because every other store test runs against a fake that dispatches on SQL text, which proves
 * the store's rules but never proves the SQL. A misspelled column or a syntax error would pass all of them.
 * With this, the stores' own DDL and statements go to SQLite itself.
 *
 * Test source set only: it never reaches the APK, and `org.xerial:sqlite-jdbc` is `testImplementation`.
 */
class JdbcSqlExecutor(private val conn: Connection) : SqlExecutor {

    /** Nesting depth, so an inner inTransaction joins the outer one instead of committing early. */
    private var depth = 0

    override fun exec(sql: String, args: List<Any?>) {
        conn.prepareStatement(sql).use { st ->
            bind(st, args)
            st.executeUpdate()
        }
    }

    override fun update(sql: String, args: List<Any?>): Int =
        conn.prepareStatement(sql).use { st ->
            bind(st, args)
            st.executeUpdate()
        }

    override fun row(sql: String, args: List<Any?>): List<Any?>? = rows(sql, args).firstOrNull()

    override fun rows(sql: String, args: List<Any?>): List<List<Any?>> =
        conn.prepareStatement(sql).use { st ->
            bind(st, args)
            st.executeQuery().use { rs ->
                val width = rs.metaData.columnCount
                val out = ArrayList<List<Any?>>()
                while (rs.next()) {
                    val row = ArrayList<Any?>(width)
                    for (i in 1..width) {
                        // INTEGER comes back as Integer or Long depending on width; the stores read a Number.
                        val v = rs.getObject(i)
                        row.add(if (v is Int) v.toLong() else v)
                    }
                    out.add(row)
                }
                out
            }
        }

    /**
     * One transaction, as `SQLiteDatabase` would do it: only the outermost block commits, and a throw from
     * anywhere inside rolls the whole thing back. That is what makes the ledger's half-write test real.
     */
    override fun <T> inTransaction(block: () -> T): T {
        if (depth > 0) {
            depth++
            try {
                return block()
            } finally {
                depth--
            }
        }
        val previousAutoCommit = conn.autoCommit
        conn.autoCommit = false
        depth = 1
        try {
            val result = block()
            conn.commit()
            return result
        } catch (t: Throwable) {
            conn.rollback()
            throw t
        } finally {
            depth = 0
            conn.autoCommit = previousAutoCommit
        }
    }

    private fun bind(statement: PreparedStatement, args: List<Any?>) {
        args.forEachIndexed { index, value ->
            val i = index + 1
            when (value) {
                null -> statement.setObject(i, null)
                is Long -> statement.setLong(i, value)
                is Int -> statement.setLong(i, value.toLong())
                is Boolean -> statement.setLong(i, if (value) 1L else 0L)
                is Double -> statement.setDouble(i, value)
                else -> statement.setString(i, value.toString())
            }
        }
    }
}
