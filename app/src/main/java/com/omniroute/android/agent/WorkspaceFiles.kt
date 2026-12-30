package com.omniroute.android.agent

import com.omniroute.android.loop.ToolOutcome
import java.io.File

/**
 * The five file tools a provider chat gets: read, write, edit, list, search - inside one directory and nowhere else.
 *
 * A chat that cannot touch a file is a chat window, and the provider path is the one that works with no CLI installed.
 * But a file tool is the first thing in this app that can damage something, so every method here answers in the same
 * shape: a [ToolOutcome] that either carries the result or says, in a sentence the model can act on, why it refused.
 *
 * **The refusals are the feature.** Each one exists because the opposite is a way a person loses work:
 *
 * - **A path outside the workspace is refused, after normalising.** `../`, an absolute path, a symlink out - all resolve
 *   to the same question, and the answer is no. The workspace is the chat's own directory: the model may rearrange what
 *   the person put there for it, and nothing else on the phone.
 * - **A write over an existing file needs a person to agree.** `write` creates; replacing a file, and every edit, asks
 *   the caller's [approve] first, and in the app that caller is buddy's own `Guard.takeApproval` behind a `confirm` the
 *   user answered. A model asking is not a person agreeing, and replacing a file the person did not name is the
 *   quietest way to lose their work.
 * - **An edit whose `find` is absent, empty or ambiguous is refused.** An empty search matches everywhere and a repeated
 *   one has no single right answer, so neither is guessed at.
 * - **A search stops at a cap and says so.** A search that returns megabytes is a context the model cannot use and a
 *   request the provider may refuse.
 * - **A binary file is not text.** A NUL byte in the first 8 KB means the model asked for something it cannot read:
 *   refused with that sentence rather than handed a page of replacement characters or an exception it cannot act on.
 *
 * Everything is a plain [File] operation on purpose: it is testable on a computer, and it does not depend on buddy's
 * shell, its proot or the phone being awake.
 *
 * **Two limits to know before they bite, neither worth changing to ship.** A read is bounded by *lines*
 * ([DEFAULT_READ_LINES]) and not by bytes, so a file that is one enormous line - minified JavaScript, a one-line JSON
 * dump - arrives as one enormous line however many bytes it is. And [list] has no cap while [search] has three: a
 * directory with a hundred thousand entries is answered in full. Both are the kind of thing to fix when someone hits
 * them, not before.
 *
 * @param approve asked before a file is replaced or edited. Defaults to refusing, so a caller that forgets cannot write
 *   over anything.
 */
class WorkspaceFiles @JvmOverloads constructor(
    private val root: File,
    private val approve: Approver = Approver { _, _ -> false },
) {

    /**
     * The user's answer to "may this replace that file".
     *
     * An interface and not a function type, so Java implements it with a plain lambda: a Kotlin function type arrives
     * there as `kotlin.jvm.functions.Function2`, which works and reads like plumbing. The adapter passes Buddy's
     * `Guard.takeApproval` behind this.
     */
    fun interface Approver {
        fun approve(what: String, path: String): Boolean
    }

    /** The workspace as it is resolved for comparisons: absolute and canonical where the platform allows it. */
    private val base: File = root.absoluteFile

    /**
     * The file [path] names, or null when it is outside the workspace.
     *
     * The check is on the **canonical** path, so `a/../..`, a trailing slash and a symlink pointing out all fail the
     * same way. A file that does not exist yet cannot be canonicalised, so its parent is: the file is being created
     * inside a directory that must itself be inside.
     */
    fun resolve(path: String): File? {
        val cleaned = path.trim().ifEmpty { "." }
        val candidate = File(cleaned).let { if (it.isAbsolute) it else File(base, cleaned) }
        val anchor = if (candidate.exists()) candidate else candidate.parentFile ?: return null
        val canonicalRoot = runCatching { base.canonicalFile }.getOrElse { base }
        val canonicalAnchor = runCatching { anchor.canonicalFile }.getOrNull() ?: return null
        if (canonicalAnchor != canonicalRoot && !canonicalAnchor.path.startsWith(canonicalRoot.path + File.separator)) {
            return null
        }
        return candidate
    }

    /** The file's text, with a line range so a large file can be read in parts. */
    fun read(path: String, fromLine: Int = 1, maxLines: Int = DEFAULT_READ_LINES): ToolOutcome {
        val file = resolve(path) ?: return outside(path)
        if (!file.exists()) return ToolOutcome(false, "there is no file at $path")
        if (file.isDirectory) return ToolOutcome(false, "$path is a directory; use list")
        if (notText(file)) return notTextRefusal(path)
        val lines = runCatching { file.readLines() }.getOrElse {
            return ToolOutcome(false, "could not read $path: ${it.message ?: "unknown error"}")
        }
        val from = fromLine.coerceAtLeast(1)
        if (from > lines.size) return ToolOutcome(true, "$path has ${lines.size} lines; nothing from line $from on.")
        val slice = lines.drop(from - 1).take(maxLines.coerceAtLeast(1))
        val numbered = slice.mapIndexed { index, line -> "${from + index}\t$line" }.joinToString("\n")
        val more = if (from - 1 + slice.size < lines.size) {
            "\n[${lines.size - (from - 1 + slice.size)} more lines; ask from line ${from + slice.size}]"
        } else {
            ""
        }
        return ToolOutcome(true, numbered + more)
    }

    /**
     * Writes a file.
     *
     * Creates when it is new. **Replacing an existing file asks [approve] first**, because replacing one the person did
     * not name is the quietest way to lose their work, and no flag the model can set is a person agreeing. Missing
     * parent directories are created: a model that knows where a file belongs should not have to make the folder first.
     */
    fun write(path: String, text: String): ToolOutcome {
        val file = resolve(path) ?: return outside(path)
        if (file.isDirectory) return ToolOutcome(false, "$path is a directory")
        if (file.exists() && !approve.approve("replace", path)) {
            return ToolOutcome(
                false,
                "replacing $path needs the user's agreement: ask them first with confirm, then write again."
            )
        }
        return runCatching {
            file.parentFile?.mkdirs()
            file.writeText(text)
            ToolOutcome(true, "wrote ${text.length} characters to $path")
        }.getOrElse { ToolOutcome(false, "could not write $path: ${it.message ?: "unknown error"}") }
    }

    /**
     * Replaces one exact piece of a file.
     *
     * Refused when the text is not there, appears more than once, or is empty: an ambiguous edit has no single right
     * answer, and guessing at one is how a file ends up with the wrong line changed.
     */
    fun edit(path: String, find: String, replace: String): ToolOutcome {
        val file = resolve(path) ?: return outside(path)
        if (!file.exists()) return ToolOutcome(false, "there is no file at $path")
        if (notText(file)) return notTextRefusal(path)
        if (!approve.approve("edit", path)) {
            return ToolOutcome(false, "editing $path needs the user's agreement: ask them first with confirm, then edit again.")
        }
        if (find.isEmpty()) return ToolOutcome(false, "the text to find is empty; an empty search matches everywhere")
        val text = runCatching { file.readText() }.getOrElse {
            return ToolOutcome(false, "could not read $path: ${it.message ?: "unknown error"}")
        }
        val first = text.indexOf(find)
        if (first < 0) return ToolOutcome(false, "that text is not in $path")
        if (text.indexOf(find, first + find.length) >= 0) {
            return ToolOutcome(
                false,
                "that text appears more than once in $path; include more of the surrounding lines so the edit is unambiguous"
            )
        }
        return runCatching {
            file.writeText(text.replaceRange(first, first + find.length, replace))
            ToolOutcome(true, "edited $path")
        }.getOrElse { ToolOutcome(false, "could not write $path: ${it.message ?: "unknown error"}") }
    }

    /** What is in a directory: one line per entry, directories first, with sizes for files. */
    fun list(path: String = "."): ToolOutcome {
        val dir = resolve(path) ?: return outside(path)
        if (!dir.exists()) return ToolOutcome(false, "there is nothing at $path")
        if (!dir.isDirectory) return ToolOutcome(false, "$path is a file; use read")
        val entries = runCatching { dir.listFiles()?.toList().orEmpty() }.getOrElse {
            return ToolOutcome(false, "could not list $path: ${it.message ?: "unknown error"}")
        }
        if (entries.isEmpty()) return ToolOutcome(true, "$path is empty")
        val lines = entries.sortedWith(compareBy({ !it.isDirectory }, { it.name })).map { entry ->
            if (entry.isDirectory) "${entry.name}/" else "${entry.name} (${entry.length()} bytes)"
        }
        return ToolOutcome(true, lines.joinToString("\n"))
    }

    /**
     * Files whose contents contain [query], with the line that matched.
     *
     * Bounded on purpose: at most [MAX_SEARCH_HITS] hits and [MAX_SEARCH_FILE_BYTES] per file, and the answer says when it
     * stopped early. A search that returns a megabyte is a context the model cannot use.
     */
    fun search(query: String, path: String = "."): ToolOutcome {
        if (query.isBlank()) return ToolOutcome(false, "the search text is empty")
        val start = resolve(path) ?: return outside(path)
        if (!start.exists()) return ToolOutcome(false, "there is nothing at $path")
        val files = if (start.isFile) listOf(start) else start.walkTopDown()
            .onEnter { it.name != ".git" }
            .filter { it.isFile && it.length() <= MAX_SEARCH_FILE_BYTES }
            .take(MAX_SEARCH_FILES)
            .toList()
        val hits = ArrayList<String>()
        for (file in files) {
            if (notText(file)) continue // (a search over a folder of binaries is not a question about them)
            val lines = runCatching { file.readLines() }.getOrNull() ?: continue
            lines.forEachIndexed { index, line ->
                if (hits.size < MAX_SEARCH_HITS && line.contains(query, ignoreCase = true)) {
                    hits += "${file.relativeTo(base).path}:${index + 1}: ${line.trim().take(MAX_SEARCH_LINE_CHARS)}"
                }
            }
            if (hits.size >= MAX_SEARCH_HITS) break
        }
        if (hits.isEmpty()) return ToolOutcome(true, "no file contains $query")
        val capped = if (hits.size >= MAX_SEARCH_HITS) "\n[stopped at $MAX_SEARCH_HITS matches; narrow the search]" else ""
        return ToolOutcome(true, hits.joinToString("\n") + capped)
    }

    /** True when the file's first [SNIFF_BYTES] hold a NUL: a text file does not. */
    private fun notText(file: File): Boolean = runCatching {
        file.inputStream().use { input ->
            val head = ByteArray(SNIFF_BYTES)
            val read = input.read(head)
            read > 0 && head.copyOf(read).any { it == 0.toByte() }
        }
    }.getOrDefault(false)

    private fun notTextRefusal(path: String): ToolOutcome =
        ToolOutcome(false, "$path is not a text file: it holds binary data, so there is nothing here to read.")

    private fun outside(path: String): ToolOutcome =
        ToolOutcome(false, "$path is outside this chat's workspace, so it was not touched.")

    companion object {
        const val DEFAULT_READ_LINES = 2000
        const val SNIFF_BYTES = 8192
        const val MAX_SEARCH_HITS = 100
        const val MAX_SEARCH_FILES = 500
        const val MAX_SEARCH_FILE_BYTES = 1_000_000L
        const val MAX_SEARCH_LINE_CHARS = 200
    }
}
