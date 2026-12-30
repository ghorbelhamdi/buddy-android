package com.omniroute.android.loop

/**
 * One research turn's memory: what was looked up, what was read, and what each page actually said.
 *
 * Research is not a longer answer; it is an answer whose every sentence can be traced to a page somebody could open. That
 * is the whole difference between this and asking the model directly, so the rule is enforced here rather than hoped for
 * at the end: a claim is written down **with the page it came from**, and [claimsForAnswer] returns only the claims whose
 * page was really read. A sentence the pipeline cannot attribute does not reach the person.
 *
 * Three more rules, each of them a way this goes wrong:
 *
 * - **A page that failed to load contributes nothing**, and is not counted as read. An answer built partly from a page
 *   that never arrived is a guess wearing a citation.
 * - **Two results from one host are one result.** A search returns five pages of the same site and nothing else if you let
 *   it, and a person reading the answer then believes five sources agreed.
 * - **Progress counts what was read, not what was attempted**, so a step list that says "3 of 5" is telling the truth
 *   while two pages are still failing.
 *
 * Pure: no browser, no network, no clock. The turn drives it and buddy's browser does the reading.
 */
class ResearchState(val question: String) {

    /** One search result, before anything is read. */
    data class Candidate(val url: String, val title: String, val host: String)

    /** One sentence of the answer, and the page that supports it. */
    data class Claim(val text: String, val source: String)

    private val queries = ArrayList<String>()
    private val found = LinkedHashMap<String, Candidate>() // url -> candidate, in the order they were found
    private val chosen = ArrayList<String>()
    private val pages = LinkedHashMap<String, Page>()
    private val failed = LinkedHashMap<String, String>()

    /** A page that was read: its title and what it contributed. */
    class Page(val url: String, val title: String) {
        val claims = ArrayList<Claim>()
    }

    /** The queries this turn means to run. Said once, at the start, so the plan is visible while it runs. */
    fun plan(queries: List<String>) {
        this.queries.clear()
        this.queries.addAll(queries.map { it.trim() }.filter { it.isNotEmpty() }.distinct())
    }

    fun queries(): List<String> = queries.toList()

    /**
     * Results for one query, in the order the search returned them.
     *
     * A result already found under another query is not counted twice, and a result from a host already taken is not
     * taken again - see the class note on why.
     */
    fun found(results: List<Candidate>) {
        for (result in results) {
            if (result.url.isBlank()) continue
            if (found.containsKey(result.url)) continue
            if (hostTaken(result.host)) continue
            found[result.url] = result
        }
    }

    /** True when a host already has a result in hand: five pages of one site are one source, not five. */
    private fun hostTaken(host: String): Boolean = found.values.any { it.host == host }

    /** The next [limit] pages to read: the ones found first, skipping any host already chosen. */
    fun choose(limit: Int): List<Candidate> {
        val out = ArrayList<Candidate>()
        for (candidate in found.values) {
            if (out.size >= limit) break
            if (chosen.contains(candidate.url)) continue
            if (out.any { it.host == candidate.host }) continue
            out += candidate
        }
        chosen.addAll(out.map { it.url })
        return out
    }

    /** A page that was read, and what it said that answers the question. */
    fun read(url: String, title: String, claims: List<String>) {
        if (url.isBlank()) return
        failed.remove(url)
        val page = pages.getOrPut(url) { Page(url, title) }
        for (text in claims) {
            val clean = text.trim()
            if (clean.isEmpty()) continue
            if (page.claims.any { it.text == clean }) continue
            page.claims += Claim(clean, url)
        }
    }

    /** A page that could not be read, and why, in the words the step will show. */
    fun couldNotRead(url: String, why: String) {
        if (url.isBlank()) return
        pages.remove(url)
        failed[url] = why
    }

    /** Every claim whose page was really read, in the order the pages were read. */
    fun claimsForAnswer(): List<Claim> = pages.values.flatMap { it.claims }

    /** The pages the answer stands on, in the order they were read. */
    fun sources(): List<Page> = pages.values.toList()

    /** How many pages were read, out of how many were chosen to read. */
    fun readCount(): Int = pages.size

    fun attemptedCount(): Int = chosen.size

    /**
     * The one line the chat shows when the turn did not get everything it went for, or null when it did.
     *
     * Plain and specific: how many pages were read out of how many, and that the answer is written from those. No
     * apology and no promise to keep trying.
     */
    fun shortfallLine(): String? {
        val attempted = attemptedCount()
        val read = readCount()
        if (attempted == 0 || read >= attempted) return null
        return "Read $read of $attempted pages; the answer is written from those."
    }
}
