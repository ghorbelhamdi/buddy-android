package com.omniroute.android.core

import java.text.Bidi

/**
 * Which way a run of text reads, from the text itself rather than from the app's language.
 *
 * The first Kotlin in this app, and deliberately the most boring kind: no Android, no Compose, no library
 * beyond the JDK's own `java.text.Bidi` - the UAX #9 implementation Android's `BidiFormatter` and
 * `StaticLayout` use as well. It is here because it is a real piece of OmniRoute that this app does not have
 * at all, so the seam it proves is a seam that will carry something.
 */
enum class TextDir { LTR, RTL }

object BidiText {

    /** The paragraph's base direction, from its first strong character. Numbers alone are LTR. */
    @JvmStatic
    fun directionOf(text: String): TextDir {
        if (text.isEmpty()) return TextDir.LTR
        val bidi = Bidi(text, Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT)
        return if (bidi.baseLevel % 2 == 1) TextDir.RTL else TextDir.LTR
    }

    /** True for content that stays left to right inside an Arabic paragraph: a path, a URL, a model id. */
    @JvmStatic
    fun isLeftToRightLocked(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty()) return false
        if (t.startsWith("```") || t.startsWith("http://") || t.startsWith("https://")) return true
        if (t.startsWith("/") || t.startsWith("~/") || t.startsWith("./")) return true
        if (t.length >= 2 && t[1] == ':' && t[0].isLetter()) return true
        if (t.contains("://")) return true
        if (t.none { it.isWhitespace() } && (t.contains('/') || t.contains('.'))) {
            return t.none { isStrongRtl(it) }
        }
        return false
    }

    /** What a block should render in: a locked run is left to right, everything else follows itself. */
    @JvmStatic
    fun renderDirection(text: String): TextDir =
        if (isLeftToRightLocked(text)) TextDir.LTR else directionOf(text)

    private fun isStrongRtl(c: Char): Boolean {
        val dir = Character.getDirectionality(c)
        return dir == Character.DIRECTIONALITY_RIGHT_TO_LEFT ||
            dir == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC
    }
}
