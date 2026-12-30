package com.omniroute.android.loop

/**
 * How big a request is, and whether the model can take it - before it is sent rather than after it is refused.
 *
 * Nothing counted tokens in this app. A chat grew, the request grew with it, and the first sign of trouble was the
 * provider refusing at the far end of a conversation, which is exactly when the person has the most to lose.
 *
 * **[TokenEstimate] is an estimate and says so.** It is not a tokenizer: a tokenizer is a vocabulary file per model and a
 * table we would have to keep true, and it would still be wrong for the next model. So the count is characters, weighted:
 *
 * - a Latin-script character is about a quarter of a token, so four of them make one;
 * - **any character outside ASCII counts as more**, because Arabic, Hebrew, Greek, Cyrillic, Devanagari and the CJK
 *   scripts all spend more tokens per character than English does - Arabic is roughly one token per two characters.
 *
 * It is wrong in the **safe direction on purpose**: it over-counts rather than under-counts. A false "this is too big" is
 * an annoyance the person can see and work around; a false "this fits" is the request that fails after they have waited.
 * The estimate is corrected by the provider's own count after every round, which is why it only has to be safe and not
 * exact.
 */
object TokenEstimate {

    /** One character outside ASCII is counted as this many, so a script that spends more tokens per character is not
     * under-counted. Two is deliberately generous: see the class note on which way the error may lean. */
    const val NON_ASCII_WEIGHT = 2.0

    /** Roughly how many characters make a token in Latin script. */
    const val CHARS_PER_TOKEN = 4.0

    /** The estimate for [text], never negative. Empty text is 0 tokens, not 1: an empty message is not a message. */
    fun of(text: String): Int {
        if (text.isEmpty()) return 0
        var ascii = 0
        var other = 0
        var i = 0
        while (i < text.length) {
            val code = text.codePointAt(i)
            if (code < 0x80) ascii++ else other++
            i += Character.charCount(code)
        }
        val tokens = ascii / CHARS_PER_TOKEN + other * NON_ASCII_WEIGHT
        return Math.ceil(tokens).toInt().coerceAtLeast(1)
    }
}

/**
 * Whether a prompt fits the model's window, and if it does not, which of the two ways it does not.
 *
 * The two ways are different problems with different answers, so they are two questions rather than one:
 *
 * - **[newestFits] false**: the message the person just sent does not fit on its own. A handover cannot help - the thing
 *   that is too big is the thing they are trying to send - so the answer is to say how big it is and offer a model with a
 *   bigger window. Nothing is truncated: half a pasted file is worse than a refusal, because the person cannot tell which
 *   half the model read.
 * - **[fits] false**: the chat has outgrown the window. The newest message is fine; what surrounds it is not. buddy's
 *   handover carries the conversation into a new chat with a summary, so nothing is lost and nothing is silently trimmed.
 *
 * [reserve] is the room kept for the answer: a request that exactly fills the window leaves the model nothing to reply
 * with, and a truncated answer is a failure the person sees as a bad model. It is **at most** that number and at most a
 * quarter of the window: a flat reserve is wrong at both ends of the range - 4,096 out of an 8K model's window is half its
 * room to think, and refusing to send there while there is still space is the app being useless for no reason.
 */
class PromptGate(val window: Int, val reserve: Int = DEFAULT_RESERVE) {

    /** True when [promptTokens] plus the reservation fits. */
    fun fits(promptTokens: Int): Boolean = promptTokens <= usable()

    /** True when the newest message on its own fits, with the reservation. */
    fun newestFits(newestTokens: Int): Boolean = newestTokens <= usable()

    /** The tokens a prompt may use: the window less what the answer needs. Never negative. */
    fun usable(): Int = (window - reserved()).coerceAtLeast(0)

    /** What the answer keeps: the reserve, or a quarter of the window when that is smaller. */
    fun reserved(): Int = minOf(reserve, window / 4)

    companion object {
        /** Room kept for the answer when the model's own output limit is not known. */
        const val DEFAULT_RESERVE = 4096
    }
}
