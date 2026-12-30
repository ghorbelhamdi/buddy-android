package com.omniroute.android.agent

/**
 * Turns a stream of text chunks into whole lines.
 *
 * A socket hands over whatever arrived: half a line, three lines, a line split in the middle of the word `data`. A
 * reader that treated each chunk as a line would drop most of a stream and mis-parse the rest, and it would do it only
 * on a slow connection, which is the worst way for a bug to appear.
 *
 * [feed] is text rather than bytes on purpose: decoding belongs to the caller, which must use a charset-aware reader so
 * a multi-byte character split across two reads is joined before it gets here. Doing it at this layer would mean
 * carrying an incomplete character between calls, which is the same bug one layer down.
 *
 * Both line endings are handled, because a source that sends `\r\n` would otherwise leave a stray `\r` on the end of
 * every JSON document - and a JSON reader that is strict about trailing characters would reject every line of it.
 */
class LineSplitter {

    private val pending = StringBuilder()

    /** Every line completed by [chunk], in order. A trailing partial line is held until the next call. */
    fun feed(chunk: String): List<String> {
        if (chunk.isEmpty()) return emptyList()
        pending.append(chunk)
        val lines = ArrayList<String>()
        var start = 0
        for (index in 0 until pending.length) {
            if (pending[index] != '\n') continue
            var end = index
            if (end > start && pending[end - 1] == '\r') end--
            lines += pending.substring(start, end)
            start = index + 1
        }
        if (start > 0) pending.delete(0, start)
        return lines
    }

    /**
     * The last line, when the stream ended without a newline after it.
     *
     * A source that closes cleanly usually does end with one; a source that was cut off does not, and the line it was
     * in the middle of is still worth reading - it may be the error that explains why the connection went.
     */
    fun flush(): String? {
        if (pending.isEmpty()) return null
        val rest = pending.toString().let { if (it.endsWith("\r")) it.dropLast(1) else it }
        pending.setLength(0)
        return rest.ifEmpty { null }
    }
}
