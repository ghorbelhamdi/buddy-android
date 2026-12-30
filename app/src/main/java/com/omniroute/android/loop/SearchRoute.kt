package com.omniroute.android.loop

import java.net.URLDecoder

/**
 * Where a research turn gets its results, and what a results page said when it did not give any.
 *
 * One interface, one implementation today (DuckDuckGo through buddy's own browser). The seam exists because a scraped
 * results page is the most breakable part of this feature: the day it changes shape, a route is swapped rather than a
 * pipeline rewritten. There is no registry and no settings screen - a person cannot pick a route they have no key for.
 */
fun interface SearchRoute {
    fun search(query: String): SearchOutcome
}

/** Why a search gave nothing: three different situations with three different things the person can do about them. */
enum class SearchProblem {
    /** The engine answered, and nothing in the answer was a page to read. */
    NOTHING_FOUND,

    /** A consent wall: the engine wants a cookie answer before it will search. */
    CONSENT,

    /** A bot check: the engine thinks this is not a person. Waiting or a different network is the answer. */
    CAPTCHA,

    /** The page came back as something this reader does not recognise. Not the same as "nothing found". */
    NOT_A_RESULTS_PAGE
}

/** What one search gave: candidates in the order the engine returned them, or the reason there are none. */
data class SearchOutcome(val candidates: List<ResearchState.Candidate>, val problem: SearchProblem? = null) {

    val ok: Boolean get() = problem == null && candidates.isNotEmpty()

    companion object {
        fun found(candidates: List<ResearchState.Candidate>) = SearchOutcome(candidates)
        fun nothing() = SearchOutcome(emptyList(), SearchProblem.NOTHING_FOUND)
        fun consent() = SearchOutcome(emptyList(), SearchProblem.CONSENT)
        fun captcha() = SearchOutcome(emptyList(), SearchProblem.CAPTCHA)
        fun unreadable() = SearchOutcome(emptyList(), SearchProblem.NOT_A_RESULTS_PAGE)
    }
}

/**
 * A results page, as buddy's browser renders it, read into candidates.
 *
 * `browser_read` gives the page as lines, with each thing you can use numbered: `[12] link "The title" -> /some/href`.
 * That is the only shape this reads. It is deliberately not a heuristic over prose - a line either has that shape or it
 * does not, and a page that has none of them is reported as unrecognised rather than as "no results".
 *
 * **A link that points back at the search engine is not a source.** DuckDuckGo wraps every result in
 * `//duckduckgo.com/l/?uddg=<the real address>&rut=…`, so the address is unwrapped here before it can become a candidate:
 * a citation pointing at a redirect breaks the moment the engine changes and tells the person nothing about who said it.
 * Advertisements (`/y.js?ad_domain=…`) are dropped for the same reason - they are paid placement, not a source.
 */
object ResultsPage {

    private val LINK = Regex("""^\s*\[(\d+)]\s+link\s+"(.*)"\s*->\s*(\S+)\s*$""")

    private val CONSENT = listOf(
        "before you continue", "accept all", "we value your privacy", "cookie settings", "consent"
    )

    private val CAPTCHA = listOf(
        "bots use duckduckgo", "unusual traffic", "are you a robot", "captcha", "anomaly", "verify you are human"
    )

    /** The engine's own host: a link here is a redirect to unwrap, never a candidate. */
    private const val ENGINE_HOST = "duckduckgo.com"

    /** Reads one rendered results page. [pageText] is exactly what `browser_read` returned. */
    fun read(pageText: String): SearchOutcome {
        val lower = pageText.lowercase()
        // (the walls first: a consent page has links, and reading them would produce candidates that are all the engine)
        if (CONSENT.any { lower.contains(it) }) return SearchOutcome.consent()
        if (CAPTCHA.any { lower.contains(it) }) return SearchOutcome.captcha()

        val candidates = ArrayList<ResearchState.Candidate>()
        val seen = HashSet<String>()
        var sawAnyLink = false
        for (line in pageText.lineSequence()) {
            val match = LINK.matchEntire(line) ?: continue
            sawAnyLink = true
            val label = match.groupValues[2].trim()
            val real = realAddress(match.groupValues[3]) ?: continue
            if (seen.add(real)) {
                candidates += ResearchState.Candidate(real, label.ifEmpty { hostOf(real) }, hostOf(real))
            }
        }
        if (candidates.isNotEmpty()) return SearchOutcome.found(candidates)
        return if (sawAnyLink) SearchOutcome.nothing() else SearchOutcome.unreadable()
    }

    /**
     * The address a link really goes to, or null when it is not a page to read: an advertisement, a link inside the
     * engine, or something that is not an address at all.
     */
    fun realAddress(href: String): String? {
        val raw = href.trim()
        if (raw.isEmpty()) return null
        val absolute = when {
            raw.startsWith("//") -> "https:$raw"
            raw.startsWith("/") -> "https://$ENGINE_HOST$raw"
            raw.startsWith("http://") || raw.startsWith("https://") -> raw
            else -> return null // (a relative link on a results page is the engine's own navigation)
        }
        val host = hostOf(absolute)
        if (host != ENGINE_HOST && !host.endsWith(".$ENGINE_HOST")) return absolute
        // the engine's own link: unwrap a redirect, drop an advertisement
        if (absolute.contains("/y.js")) return null
        val target = queryParam(absolute, "uddg") ?: return null
        val decoded = runCatching { URLDecoder.decode(target, "UTF-8") }.getOrNull() ?: return null
        if (!decoded.startsWith("http://") && !decoded.startsWith("https://")) return null
        val targetHost = hostOf(decoded)
        if (targetHost.isEmpty() || targetHost == ENGINE_HOST) return null
        return decoded
    }

    /** The host of an address, without a leading "www.", or "" when it is not one. */
    fun hostOf(address: String): String {
        val withoutScheme = address.substringAfter("://", address)
        if (withoutScheme.isEmpty() || withoutScheme.any { it.isWhitespace() }) return ""
        val host = withoutScheme.substringBefore('/').substringBefore('?').substringBefore('#').substringAfter('@')
        val bare = if (host.contains(':')) host.substringBefore(':') else host
        return bare.removePrefix("www.").lowercase()
    }

    private fun queryParam(address: String, name: String): String? {
        val query = address.substringAfter('?', "").substringBefore('#')
        if (query.isEmpty()) return null
        for (part in query.split('&')) {
            val key = part.substringBefore('=')
            if (key == name) return part.substringAfter('=', "")
        }
        return null
    }
}
