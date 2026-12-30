package app.buddy.assistant

import com.omniroute.android.core.BidiText

/**
 * Kotlin, inside this app's own package, calling this app's own package-private Java.
 *
 * That is the direction that needed proving: Kotlin can see `BuildInfo` - a package-private class with no
 * public surface - only because this file is in `app.buddy.assistant` like every Java file here. Put the
 * same Kotlin in a package of its own and it cannot, and making half of this app public to allow it would be
 * a much larger change than moving the file.
 *
 * Nothing here is invented: it reads the version the build already writes, and asks the merged code a real
 * question whose answer can be checked by eye.
 */
object OmniSeam {

    /** A line a check screen can show: this app's version, and the merged code answering a real question. */
    @JvmStatic
    fun selfCheckLine(): String {
        val version = BuildInfo.VERSION
        val arabic = BidiText.directionOf("مرحبا بالعالم")
        val english = BidiText.directionOf("Hello world")
        val path = BidiText.renderDirection("/sdcard/Download/report.pdf")
        val ok = arabic == com.omniroute.android.core.TextDir.RTL &&
            english == com.omniroute.android.core.TextDir.LTR &&
            path == com.omniroute.android.core.TextDir.LTR
        return "Buddy $version · Kotlin and Java cross both ways · " +
            "Arabic $arabic, English $english, path $path" +
            if (ok) "" else " (WRONG)"
    }
}
