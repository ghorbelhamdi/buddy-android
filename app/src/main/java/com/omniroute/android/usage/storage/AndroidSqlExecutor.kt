package com.omniroute.android.usage.storage

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.omniroute.android.data.activitylog.ActivityLogStore

/**
 * [SqlExecutor] on the platform's own SQLite, through [SQLiteOpenHelper].
 *
 * This is the whole of the Room replacement's plumbing: Room was an annotation processor over exactly these
 * calls, so the runtime behaviour does not change by leaving it - only who writes the SQL, and now that is us
 * and it is visible in the store next door.
 *
 * The database is separate from buddy's own storage on purpose: buddy keeps chats as files and settings in
 * `SharedPreferences`, and nothing here reads or writes either. It holds the gateway's own tables (accounts,
 * keys, budgets, the usage ledger) and nothing else.
 *
 * **Schema v1, no migrations.** The ledger and the request log are the first two tables; the rest of the
 * provider tables arrive as the rewrite reaches them. There is no user with an older database, so there is
 * nothing to migrate - the 22-version chain in `OmniDatabase` exists for an app that shipped.
 */
class LedgerDatabase(context: Context) : SQLiteOpenHelper(context, NAME, null, VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(LedgerStore.CREATE_TABLE)
        LedgerStore.CREATE_INDICES.forEach { db.execSQL(it) }
        // The other half of a budget that must not under-count: what each request cost.
        db.execSQL(RequestLogStore.CREATE_TABLE)
        RequestLogStore.CREATE_INDICES.forEach { db.execSQL(it) }
        // What happened, coalesced: the screen a person opens when something went wrong.
        db.execSQL(ActivityLogStore.CREATE_TABLE)
        ActivityLogStore.CREATE_INDICES.forEach { db.execSQL(it) }
        // The provider tables the request path reads: accounts and the nodes a person adds themselves.
        db.execSQL(ProviderAccountStore.CREATE_TABLE)
        ProviderAccountStore.CREATE_INDICES.forEach { db.execSQL(it) }
        db.execSQL(ProviderNodeStore.CREATE_TABLE)
        ProviderNodeStore.CREATE_INDICES.forEach { db.execSQL(it) }
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Nothing to upgrade from: v1 is the first version that exists. A future version adds its migration
        // here, and the file's own history is the only record needed - there is no chain to replay.
    }

    /**
     * Runs [block] with the executor. The handle stays open - the helper owns it and closes it on
     * [close], the way every SQLiteOpenHelper user does it, because reopening a database per call is a
     * file open and a schema check for nothing.
     */
    fun <T> with(block: (AndroidSqlExecutor) -> T): T =
        block(AndroidSqlExecutor(writableDatabase))

    companion object {
        /** The gateway's own database. Not buddy's: chats and settings do not live here. */
        const val NAME = "omniroute-gateway.db"
        const val VERSION = 1
    }
}

/**
 * `SQLiteDatabase` as [SqlExecutor].
 *
 * Two details are load-bearing rather than incidental:
 *
 * - **`inTransaction` is `beginTransaction()` / `setTransactionSuccessful()` / `endTransaction()` in a
 *   try/finally**, which is the same thing Room's `withTransaction` wraps. If `setTransactionSuccessful` is
 *   not called - because the block threw - `endTransaction` rolls the whole thing back. That is what keeps the
 *   spend ledger from ever holding half a request.
 * - **Arguments are bound, never spliced.** A provider id or a model name arrives from a network answer, and
 *   `rawQuery` with `?` placeholders is the only reason a name with an apostrophe cannot break a query.
 */
class AndroidSqlExecutor(private val db: SQLiteDatabase) : SqlExecutor {

    override fun exec(sql: String, args: List<Any?>) {
        db.execSQL(sql, args.toTypedArray())
    }

    override fun update(sql: String, args: List<Any?>): Int {
        val statement = db.compileStatement(sql)
        try {
            args.forEachIndexed { index, value -> bind(statement, index + 1, value) }
            return statement.executeUpdateDelete()
        } finally {
            statement.close()
        }
    }

    override fun row(sql: String, args: List<Any?>): List<Any?>? = rows(sql, args).firstOrNull()

    override fun rows(sql: String, args: List<Any?>): List<List<Any?>> {
        val cursor = db.rawQuery(sql, args.map { it?.toString() }.toTypedArray())
        return cursor.use { c ->
            val out = ArrayList<List<Any?>>(c.count)
            while (c.moveToNext()) {
                val row = ArrayList<Any?>(c.columnCount)
                for (column in 0 until c.columnCount) {
                    row.add(
                        when (c.getType(column)) {
                            android.database.Cursor.FIELD_TYPE_NULL -> null
                            android.database.Cursor.FIELD_TYPE_INTEGER -> c.getLong(column)
                            android.database.Cursor.FIELD_TYPE_FLOAT -> c.getDouble(column)
                            else -> c.getString(column)
                        }
                    )
                }
                out.add(row)
            }
            out
        }
    }

    override fun <T> inTransaction(block: () -> T): T {
        db.beginTransaction()
        return try {
            val result = block()
            db.setTransactionSuccessful()
            result
        } finally {
            db.endTransaction()
        }
    }

    private fun bind(statement: android.database.sqlite.SQLiteStatement, index: Int, value: Any?) {
        when (value) {
            null -> statement.bindNull(index)
            is Long -> statement.bindLong(index, value)
            is Int -> statement.bindLong(index, value.toLong())
            is Double -> statement.bindDouble(index, value)
            is Boolean -> statement.bindLong(index, if (value) 1L else 0L)
            else -> statement.bindString(index, value.toString())
        }
    }
}
