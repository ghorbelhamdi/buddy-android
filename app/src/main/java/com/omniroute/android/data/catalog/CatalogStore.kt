package com.omniroute.android.data.catalog

import java.io.File

/**
 * The catalog on disk, and when it is worth fetching again.
 *
 * Three rules, and each one exists because the alternative is felt by the person holding the phone:
 *
 * - **A screen never waits on the network.** [models] answers from the cache, or with an empty list, in the time it takes
 *   to read a file. The fetch happens in [refreshIfStale] and whatever it brings is for the next screen.
 * - **No cache and no network is not an error.** The picker shows what the provider offers and its second line stays
 *   empty, which is the behaviour it had before the catalog existed. A catalog is a convenience.
 * - **A day is enough.** Prices and windows do not move hour to hour, and a document of several megabytes is not
 *   something to ask for every time a screen opens.
 *
 * The file is two lines and not one object: the millisecond timestamp of the fetch, then the compact catalog. Writing a
 * wrapper object would mean the app has a serializer for its own cache format, which is a small thing that grows.
 *
 * [fetch] returns the document as the provider sends it, or null when there is no network: the store does not know how
 * the bytes arrive, so the whole class is testable without a phone, a socket or a clock.
 */
class CatalogStore @JvmOverloads constructor(
    private val file: File,
    private val now: () -> Long = { System.currentTimeMillis() },
    private val fetch: Fetcher = Fetcher { null },
    private val maxAgeMillis: Long = DAY_MILLIS
) {

    /**
     * How the document arrives. An interface rather than a function type for the same reason as [WorkspaceFiles.Approver]:
     * the caller is Java, and a plain lambda there reads as a lambda instead of `kotlin.jvm.functions.Function0`.
     */
    fun interface Fetcher {
        fun fetch(): String?
    }

    private var loaded: List<CatalogModel>? = null
    private var fetchedAt = 0L

    /** What the catalog says, from the cache. Empty when there is no cache and nothing has been fetched yet. */
    fun models(): List<CatalogModel> {
        load()
        return loaded.orEmpty()
    }

    /** True when the cache is old enough to be worth fetching again: no cache counts as stale. */
    fun isStale(): Boolean {
        load()
        return fetchedAt == 0L || now() - fetchedAt >= maxAgeMillis
    }

    /**
     * Fetches when the cache is stale, and keeps what came back.
     *
     * Returns true when it fetched and the document was readable. A fetch that fails, or a document that is not the
     * shape we know, leaves the cache exactly as it was: a bad fetch must never cost the person the copy they had.
     */
    fun refreshIfStale(): Boolean {
        if (!isStale()) return false
        val document = runCatching { fetch.fetch() }.getOrNull() ?: return false
        val models = ModelsDev.parse(document)
        if (models.isEmpty()) return false
        val at = now()
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(at.toString() + "\n" + ModelsDev.compact(models))
        }.onFailure { return false }
        loaded = models
        fetchedAt = at
        return true
    }

    private fun load() {
        if (loaded != null) return
        val text = runCatching { if (file.isFile) file.readText() else null }.getOrNull()
        if (text.isNullOrEmpty()) {
            loaded = emptyList()
            return
        }
        val split = text.indexOf('\n')
        if (split <= 0) { // (not our file, or half written: start over rather than guess)
            loaded = emptyList()
            fetchedAt = 0L
            return
        }
        fetchedAt = split.let { text.substring(0, it).trim().toLongOrNull() } ?: 0L
        loaded = ModelsDev.fromCompact(text.substring(split + 1))
    }

    companion object {
        const val DAY_MILLIS = 24L * 60 * 60 * 1000

        /** Where the cache lives: buddy's own files, so a backup of the app carries it. */
        const val FILE_NAME = "models-catalog.txt"
    }
}
